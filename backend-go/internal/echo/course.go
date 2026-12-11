package echo

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"
	"unicode"

	"golang.org/x/text/unicode/norm"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Course is EchoCourseService: the course as levels (A1, A2, B1, PD3 …). The owner publishes a whole level at once
// and adds lessons by dropping in a lesson file.
type Course struct {
	DB   *store.DB
	Echo *Service
}

const (
	maxFileChars      = 400_000
	maxLessonsPerFile = 40
)

// BandOf: "A2 · everyday life" → "A2"; a level without a band is "OTHER".
func BandOf(level string) string {
	if strings.TrimSpace(level) == "" {
		return "OTHER"
	}
	band := strings.ToUpper(strings.TrimSpace(strings.SplitN(level, "·", 2)[0]))
	if band == "" {
		return "OTHER"
	}
	return band
}

// PublishLevel publishes every draft (and withdrawn lesson) of one level of one language.
func (c *Course) PublishLevel(ctx context.Context, teacherID, language, band string) (*LevelPublished, error) {
	if !slices.Contains(CourseLanguages, language) {
		return nil, web.BadRequest("Choose Danish, German or Polish.")
	}
	if text.BlankS(band, 16) {
		return nil, web.BadRequest("Choose a level to publish.")
	}
	wanted := strings.ToUpper(strings.TrimSpace(band))
	var out *LevelPublished
	err := c.DB.Tx(ctx, func(q store.Q) error {
		rows, err := store.Maps(ctx, q, `select id,level from echo_lessons where language_code=$1 and review_status in ('DRAFT','UNPUBLISHED')
			and id not in (select a.lesson_id from echo_audio_lessons a) order by sort_order,version`, language)
		if err != nil {
			return err
		}
		titles := []string{}
		for _, r := range rows {
			if BandOf(r["level"].(string)) != wanted {
				continue
			}
			l, err := c.Echo.publish(ctx, q, teacherID, r["id"].(string))
			if err != nil {
				return err
			}
			titles = append(titles, l.Title)
		}
		if len(titles) == 0 {
			return web.Conflict("Nothing in " + wanted + " is waiting to be published.")
		}
		out = &LevelPublished{Band: wanted, Published: len(titles), Titles: titles}
		return nil
	})
	return out, err
}

// ImportLessonFile saves the lessons in a lesson file as drafts: one lesson, a list, or {"lessons": [...]}.
// Every problem is listed at once, and nothing is saved unless the whole file is fine.
func (c *Course) ImportLessonFile(ctx context.Context, teacherID, content string) (*LessonImport, error) {
	lessons, err := lessonsIn(content)
	if err != nil {
		return nil, err
	}
	var problems []string
	for i, l := range lessons {
		name := "Lesson " + strconv.Itoa(i+1)
		if t := field(asMap(l), "title"); t != nil {
			name += " (“" + *t + "”)"
		}
		for _, p := range ProblemsOf(l) {
			problems = append(problems, name+": "+p)
		}
	}
	if len(problems) > 0 {
		return nil, web.BadRequest("Nothing was saved. Fix these and try again:\n" + strings.Join(problems, "\n"))
	}
	titles := []string{}
	err = c.DB.Tx(ctx, func(q store.Q) error {
		for i, l := range lessons {
			saved, err := c.Echo.saveDraft(ctx, q, teacherID, draftOf(l.(map[string]any)))
			if err != nil {
				var e *web.Error
				if errors.As(err, &e) {
					return &web.Error{Status: e.Status, Detail: fmt.Sprintf("Nothing was saved. Lesson %d: %s", i+1, e.Detail)}
				}
				return err
			}
			titles = append(titles, saved.Title)
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	return &LessonImport{Saved: len(titles), Titles: titles}, nil
}

func lessonsIn(content string) ([]any, error) {
	if strings.TrimSpace(content) == "" {
		return nil, web.BadRequest("The file is empty.")
	}
	if text.Len(content) > maxFileChars {
		return nil, web.BadRequest("The file is too big. Split it into files of at most 40 lessons.")
	}
	dec := json.NewDecoder(strings.NewReader(content))
	dec.UseNumber()
	var root any
	if err := dec.Decode(&root); err != nil {
		return nil, web.BadRequest("This is not a lesson file. It must be JSON, like the files in backend/src/main/resources/echo/catalog/.")
	}
	list := root
	if obj, ok := root.(map[string]any); ok {
		if l, has := obj["lessons"]; has {
			list = l
		}
	}
	var lessons []any
	switch v := list.(type) {
	case []any:
		lessons = v
	case map[string]any:
		lessons = []any{v}
	}
	if len(lessons) == 0 {
		return nil, web.BadRequest("The file has no lessons in it.")
	}
	if len(lessons) > maxLessonsPerFile {
		return nil, web.BadRequest("One file can hold at most 40 lessons.")
	}
	return lessons, nil
}

var levelPattern = regexp.MustCompile(`(?i)^\s*(A0|A1|A2|B1|B2|C1|C2|PD1|PD2|PD3)\b.*$`)

// ProblemsOf lists plain-word problems with one lesson; empty means it can be saved.
func ProblemsOf(node any) []string {
	lesson, ok := node.(map[string]any)
	if !ok {
		return []string{`is not a lesson (expected { "title": …, "exercises": [ … ] }).`}
	}
	var problems []string
	language := field(lesson, "languageCode")
	if language == nil {
		problems = append(problems, `languageCode is missing ("da" Danish, "de" German, "pl" Polish).`)
	} else if !slices.Contains(CourseLanguages, *language) {
		problems = append(problems, `languageCode must be "da", "de" or "pl", not "`+*language+`".`)
	}
	need(lesson, "title", 240, &problems)
	need(lesson, "level", 32, &problems)
	if level := field(lesson, "level"); level != nil && !levelPattern.MatchString(*level) {
		problems = append(problems, `level should start with the level, for example "A2 · everyday life" or "PD3 · exam readiness".`)
	}
	need(lesson, "topic", 120, &problems)
	need(lesson, "objective", 500, &problems)
	need(lesson, "explanation", 3000, &problems)
	exercises, ok := lesson["exercises"].([]any)
	if !ok || len(exercises) == 0 {
		return append(problems, "needs at least one exercise.")
	}
	if len(exercises) > 20 {
		problems = append(problems, fmt.Sprintf("has %d exercises; the most is 20.", len(exercises)))
	}
	for i, e := range exercises {
		problems = append(problems, exerciseProblems(e, "exercise "+strconv.Itoa(i+1))...)
	}
	return problems
}

func exerciseProblems(node any, where string) []string {
	e, _ := node.(map[string]any)
	typ := field(e, "taskType")
	if typ == nil || !slices.Contains([]string{"SELECT", "TEXT", transfer}, *typ) {
		return []string{where + " needs a taskType: SELECT (choose one), TEXT (type the answer) or TRANSFER (own writing)."}
	}
	var problems []string
	if field(e, "prompt") == nil {
		problems = append(problems, where+" has no prompt (the question).")
	}
	if *typ == transfer {
		return problems
	}
	answer := field(e, "expectedAnswer")
	if answer == nil {
		problems = append(problems, where+" has no expectedAnswer (the correct answer).")
	}
	if *typ != "SELECT" {
		return problems
	}
	opts, ok := e["options"].([]any)
	if !ok || len(opts) < 2 {
		problems = append(problems, where+" is a choice, so it needs at least two options.")
	} else if answer != nil && !slices.ContainsFunc(opts, func(o any) bool {
		m, _ := o.(map[string]any)
		k := field(m, "key")
		return k != nil && *k == *answer
	}) {
		problems = append(problems, where+`: the expectedAnswer "`+*answer+`" is not one of the option keys.`)
	}
	return problems
}

func draftOf(l map[string]any) LessonDraft {
	language := text.Deref(field(l, "languageCode"))
	topic := field(l, "topic")
	skill := field(l, "skillKey")
	if skill == nil {
		prefix := map[string]string{"de": "german.", "pl": "polish."}[language]
		if prefix == "" {
			prefix = "danish."
		}
		skill = text.Ptr(prefix + slug(topic))
	}
	source := field(l, "sourceReference")
	if source == nil {
		cph, _ := time.LoadLocation("Europe/Copenhagen")
		source = text.Ptr("Lesson file uploaded by the owner on " + time.Now().In(cph).Format("2006-01-02") + ".")
	}
	var exercises []ExerciseDraft
	for _, n := range l["exercises"].([]any) {
		exercises = append(exercises, exerciseOf(n.(map[string]any)))
	}
	var sortOrder *int
	if n, ok := l["sortOrder"].(json.Number); ok {
		if v, err := n.Int64(); err == nil && v > 0 {
			sortOrder = text.Ptr(int(v))
		}
	}
	return LessonDraft{LanguageCode: language, Title: text.Deref(field(l, "title")), Level: text.Deref(field(l, "level")),
		Topic: text.Deref(topic), Objective: text.Deref(field(l, "objective")), Explanation: text.Deref(field(l, "explanation")),
		SourceReference: *source, SkillKey: *skill, SortOrder: sortOrder, Exercises: exercises}
}

func exerciseOf(e map[string]any) ExerciseDraft {
	typ := text.Deref(field(e, "taskType"))
	var opts []*ExerciseOption
	if list, ok := e["options"].([]any); ok {
		opts = []*ExerciseOption{}
		for _, o := range list {
			m, _ := o.(map[string]any)
			opts = append(opts, &ExerciseOption{Key: text.Deref(field(m, "key")), Text: text.Deref(field(m, "text"))})
		}
	}
	var accepted []string
	if list, ok := e["acceptedAnswers"].([]any); ok && typ == "TEXT" {
		for _, a := range list {
			if s := asString(a); strings.TrimSpace(s) != "" {
				accepted = append(accepted, strings.TrimSpace(s))
			}
		}
	}
	expected := field(e, "expectedAnswer")
	if typ == transfer {
		expected = nil
	}
	return ExerciseDraft{TaskType: typ, Prompt: text.Deref(field(e, "prompt")), ExpectedAnswer: expected, AcceptedAnswers: accepted,
		FeedbackCorrect: field(e, "feedbackCorrect"), FeedbackIncorrect: field(e, "feedbackIncorrect"), Options: opts}
}

func need(l map[string]any, name string, max int, problems *[]string) {
	v := field(l, name)
	if v == nil {
		*problems = append(*problems, name+" is missing.")
	} else if n := text.Len(*v); n > max {
		*problems = append(*problems, fmt.Sprintf("%s is too long (%d characters; the most is %d).", name, n, max))
	}
}

// field is a trimmed text value, or nil when missing, null or blank (Jackson's asString for scalars).
func field(m map[string]any, name string) *string {
	if m == nil {
		return nil
	}
	v, ok := m[name]
	if !ok || v == nil {
		return nil
	}
	s := strings.TrimSpace(asString(v))
	if s == "" {
		return nil
	}
	return &s
}

func asString(v any) string {
	switch x := v.(type) {
	case string:
		return x
	case json.Number:
		return x.String()
	case bool:
		return strconv.FormatBool(x)
	}
	return ""
}

var nonSlug = regexp.MustCompile(`[^a-z0-9]+`)

func slug(topic *string) string {
	if topic == nil {
		return "lesson"
	}
	var b strings.Builder
	for _, r := range norm.NFD.String(*topic) {
		if !unicode.Is(unicode.M, r) {
			b.WriteRune(r)
		}
	}
	s := nonSlug.ReplaceAllString(strings.ToLower(b.String()), "-")
	s = strings.TrimSuffix(strings.TrimPrefix(s, "-"), "-")
	if s == "" {
		return "lesson"
	}
	if len(s) > 80 {
		s = s[:80]
	}
	return s
}

func asMap(v any) map[string]any {
	m, _ := v.(map[string]any)
	return m
}
