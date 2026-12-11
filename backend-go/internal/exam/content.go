package exam

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"

	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// The practice exams, read once from exam/<id>.json (test 1) and exam/<id>-2.json … (tests 2+). A later test may
// leave out the description (title, notice, language …) and takes it from test 1; every test has test 1's parts.
const choice = "CHOICE"

var examIDs = []string{"polish-b1", "danish-pd3", "german-b1"}

type Exam struct {
	ID        string `json:"id"`
	Title     string `json:"title"`
	Notice    string `json:"notice"`
	Language  string `json:"language"`
	Level     string `json:"level"`
	ExamName  string `json:"examName"`
	ShortName string `json:"shortName"`
	Question  string `json:"question"`
	Parts     []Part `json:"parts"`
}

func (e *Exam) Target() Target { return Target{e.Language, e.Level, e.ExamName} }

type Part struct {
	ID           string    `json:"id"`
	Name         string    `json:"name"`
	English      string    `json:"english"`
	Kind         string    `json:"kind"`
	Instructions *string   `json:"instructions"`
	Passages     []Passage `json:"passages"`
	Items        []Item    `json:"items"`
}

func (p *Part) Closed() bool { return p.Kind == choice }

type Passage struct {
	ID    string  `json:"id"`
	Title *string `json:"title"`
	Text  string  `json:"text"`
}

type Item struct {
	ID         string   `json:"id"`
	Passage    *string  `json:"passage"`
	Audio      *string  `json:"audio"`
	Prompt     *string  `json:"prompt"`
	Options    []string `json:"options"`
	Answer     *int     `json:"answer"`
	MinWords   *int     `json:"minWords"`
	MaxWords   *int     `json:"maxWords"`
	TopicWords []string `json:"topicWords"`
}

// PublicExam is the exam as a learner sees it: no answer keys and no topic words.
type PublicExam struct {
	ID         string       `json:"id"`
	Title      string       `json:"title"`
	Notice     string       `json:"notice"`
	Language   string       `json:"language"`
	Level      string       `json:"level"`
	ExamName   string       `json:"examName"`
	ShortName  string       `json:"shortName"`
	Question   string       `json:"question"`
	TestNumber int          `json:"testNumber"`
	Tests      []string     `json:"tests"`
	Parts      []PublicPart `json:"parts"`
}

type PublicPart struct {
	ID           string       `json:"id"`
	Name         string       `json:"name"`
	English      string       `json:"english"`
	Kind         string       `json:"kind"`
	Instructions *string      `json:"instructions"`
	Passages     []Passage    `json:"passages"`
	Items        []PublicItem `json:"items"`
}

type PublicItem struct {
	ID       string   `json:"id"`
	Passage  *string  `json:"passage"`
	Audio    *string  `json:"audio"`
	Prompt   *string  `json:"prompt"`
	Options  []string `json:"options"`
	MinWords *int     `json:"minWords"`
	MaxWords *int     `json:"maxWords"`
}

// Content holds every exam, keyed by id, and each test's series.
type Content struct {
	exams  map[string]*Exam
	order  []string
	series map[string][]string
}

// LoadContent reads dir/<id>.json files.
func LoadContent(dir string) (*Content, error) {
	c := &Content{exams: map[string]*Exam{}, series: map[string][]string{}}
	for _, id := range examIDs {
		first, err := read(dir, id)
		if err != nil {
			return nil, err
		}
		if first == nil {
			return nil, fmt.Errorf("exam/%s.json is missing", id)
		}
		if _, err := LanguageOf(first.Language); err != nil {
			return nil, err
		}
		tests := []string{id}
		c.exams[id] = first
		c.order = append(c.order, id)
		for n := 2; n <= 9; n++ {
			t, err := read(dir, fmt.Sprintf("%s-%d", id, n))
			if err != nil {
				return nil, err
			}
			if t == nil {
				break
			}
			fill(t, first, n)
			if err := checkSameParts(first, t); err != nil {
				return nil, err
			}
			c.exams[t.ID] = t
			c.order = append(c.order, t.ID)
			tests = append(tests, t.ID)
		}
		for _, t := range tests {
			c.series[t] = tests
		}
	}
	return c, nil
}

func read(dir, id string) (*Exam, error) {
	raw, err := os.ReadFile(filepath.Join(dir, id+".json"))
	if errors.Is(err, os.ErrNotExist) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	var e Exam
	if err := json.Unmarshal(raw, &e); err != nil {
		return nil, fmt.Errorf("exam/%s.json: %w", id, err)
	}
	if e.ID != id {
		return nil, fmt.Errorf("exam/%s.json has id %s", id, e.ID)
	}
	return &e, nil
}

func fill(t, first *Exam, n int) {
	or := func(v *string, fallback string) {
		if strings.TrimSpace(*v) == "" {
			*v = fallback
		}
	}
	if t.Title == "" {
		t.Title = fmt.Sprintf("%s · test %d", first.Title, n)
	}
	or(&t.Notice, first.Notice)
	or(&t.Language, first.Language)
	or(&t.Level, first.Level)
	or(&t.ExamName, first.ExamName)
	or(&t.ShortName, first.ShortName)
	or(&t.Question, first.Question)
}

func checkSameParts(first, t *Exam) error {
	shape := func(e *Exam) []string {
		var s []string
		for _, p := range e.Parts {
			s = append(s, p.ID+":"+p.Kind)
		}
		return s
	}
	if !slices.Equal(shape(first), shape(t)) {
		return fmt.Errorf("%s has parts %v but %s has %v", t.ID, shape(t), first.ID, shape(first))
	}
	seen := map[string]bool{}
	for _, p := range t.Parts {
		for _, it := range p.Items {
			if seen[it.ID] {
				return fmt.Errorf("%s repeats item id %s", t.ID, it.ID)
			}
			seen[it.ID] = true
			if p.Closed() && (it.Answer == nil || *it.Answer < 0 || *it.Answer >= len(it.Options)) {
				return fmt.Errorf("%s item %s has no valid answer", t.ID, it.ID)
			}
		}
	}
	return nil
}

// Exam returns the exam with this id; unknown is a 404.
func (c *Content) Exam(id string) (*Exam, error) {
	e, ok := c.exams[id]
	if !ok {
		return nil, web.NotFound("There is no practice exam called " + id + ".")
	}
	return e, nil
}

// IDs lists every exam and test id.
func (c *Content) IDs() []string { return slices.Clone(c.order) }

// Tests lists the practice tests of the series id belongs to, test 1 first.
func (c *Content) Tests(id string) ([]string, error) {
	if _, err := c.Exam(id); err != nil {
		return nil, err
	}
	return c.series[id], nil
}

// Public returns the exam without answers.
func (c *Content) Public(id string) (*PublicExam, error) {
	e, err := c.Exam(id)
	if err != nil {
		return nil, err
	}
	tests := c.series[id]
	out := &PublicExam{ID: e.ID, Title: e.Title, Notice: e.Notice, Language: e.Language, Level: e.Level, ExamName: e.ExamName,
		ShortName: e.ShortName, Question: e.Question, TestNumber: slices.Index(tests, id) + 1, Tests: tests, Parts: []PublicPart{}}
	for _, p := range e.Parts {
		pp := PublicPart{ID: p.ID, Name: p.Name, English: p.English, Kind: p.Kind, Instructions: p.Instructions, Passages: p.Passages, Items: []PublicItem{}}
		if pp.Passages == nil {
			pp.Passages = []Passage{}
		}
		for _, it := range p.Items {
			opts := it.Options
			if opts == nil {
				opts = []string{}
			}
			pp.Items = append(pp.Items, PublicItem{ID: it.ID, Passage: it.Passage, Audio: it.Audio, Prompt: it.Prompt, Options: opts,
				MinWords: it.MinWords, MaxWords: it.MaxWords})
		}
		out.Parts = append(out.Parts, pp)
	}
	return out, nil
}
