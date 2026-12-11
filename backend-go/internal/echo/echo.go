package echo

import (
	"context"
	"math"
	"net/url"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// CourseLanguages are the languages with a course: Danish, German and Polish.
var CourseLanguages = []string{"da", "de", "pl"}

var reviewIntervals = []int{1, 3, 7, 14}

const (
	transfer      = "TRANSFER"
	bandBeginner  = "A0_A1"
	bandMiddle    = "B1_B2"
	comfortable   = "comfortable"
	publicLearner = "__public__"
)

// Service is EchoService: the deterministic Echo learning flow.
type Service struct{ DB *store.DB }

// Home is the learner's start screen. accountID may be "" for anonymous browsing of public lessons.
func (s *Service) Home(ctx context.Context, accountID string) (*EchoHome, error) {
	return s.home(ctx, s.DB, accountID)
}

func (s *Service) home(ctx context.Context, q store.Q, accountID string) (*EchoHome, error) {
	learner := accountID
	if learner == "" {
		learner = publicLearner
	}
	var profile *LearnerProfile
	p := LearnerProfile{}
	err := q.QueryRow(ctx, "select goal,self_reported_level,diagnostic_score,starting_route,language_code from echo_learner_profiles where account_id=$1", learner).
		Scan(&p.Goal, &p.SelfReportedLevel, &p.DiagnosticScore, &p.StartingRoute, &p.LanguageCode)
	if err == nil {
		profile = &p
	} else if err != pgx.ErrNoRows {
		return nil, err
	}
	language := "da"
	if profile != nil {
		language = profile.LanguageCode
	}
	lessons, err := s.lessons(ctx, q, learner, language)
	if err != nil {
		return nil, err
	}
	var attempts, correct, audio int
	if err := q.QueryRow(ctx, `select (select count(*) from echo_attempts where account_id=$1),
		(select count(*) from echo_attempts where account_id=$1 and is_correct=true),
		(select count(*) from echo_audio_attempts where account_id=$1)`, learner).Scan(&attempts, &correct, &audio); err != nil {
		return nil, err
	}
	recID, reason := audioRecommendation(lessons, profile)
	return &EchoHome{Onboarded: profile != nil, Profile: profile, NextAction: nextAction(profile, lessons, attempts, language),
		Lessons: lessons, TotalAttempts: attempts, CorrectAttempts: correct, AudioAttempts: audio,
		RecommendedAudioLessonID: recID, RecommendedAudioReason: reason}, nil
}

func (s *Service) lessons(ctx context.Context, q store.Q, learner, language string) ([]LessonCard, error) {
	rows, err := q.Query(ctx, `select l.id,l.title,l.level,l.topic,l.objective,l.explanation,l.source_reference,l.content_status,
		s.mastery::float8,s.next_review_at,coalesce(s.attempts,0) from echo_lessons l left join echo_skill_states s
		on s.account_id=$1 and s.skill_key=l.skill_key where l.language_code=$2 and l.review_status='PUBLISHED'
		and (not exists(select 1 from echo_audio_lessons a where a.lesson_id=l.id) or exists(
		select 1 from echo_audio_lessons a where a.lesson_id=l.id and (a.rights_expires_at is null or a.rights_expires_at>=current_date)))
		order by l.sort_order`, learner, language)
	if err != nil {
		return nil, err
	}
	out := []LessonCard{}
	for rows.Next() {
		var l LessonCard
		var mastery *float64
		var due *time.Time
		if err := rows.Scan(&l.ID, &l.Title, &l.Level, &l.Topic, &l.Objective, &l.Explanation, &l.SourceReference, &l.ContentStatus,
			&mastery, &due, &l.Attempts); err != nil {
			rows.Close()
			return nil, err
		}
		if mastery != nil {
			l.Mastery = *mastery
		}
		l.NextReviewAt = text.InstantPtr(due)
		l.Due = due != nil && !due.After(time.Now())
		out = append(out, l)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, err
	}
	for i := range out {
		if out[i].Exercises, err = s.exercises(ctx, q, learner, out[i].ID); err != nil {
			return nil, err
		}
		if out[i].Audio, err = s.audioLesson(ctx, q, out[i].ID, false); err != nil {
			return nil, err
		}
	}
	return out, nil
}

func (s *Service) exercises(ctx context.Context, q store.Q, learner, lessonID string) ([]Exercise, error) {
	rows, err := q.Query(ctx, `select e.id,e.position,e.task_type,e.prompt,
		(select a.is_correct from echo_attempts a where a.account_id=$1 and a.exercise_id=e.id order by a.created_at desc limit 1)
		from echo_exercises e where e.lesson_id=$2 order by e.position`, learner, lessonID)
	if err != nil {
		return nil, err
	}
	out, err := pgx.CollectRows(rows, func(r pgx.CollectableRow) (Exercise, error) {
		var e Exercise
		err := r.Scan(&e.ID, &e.Position, &e.TaskType, &e.Prompt, &e.LastCorrect)
		return e, err
	})
	if err != nil {
		return nil, err
	}
	for i := range out {
		if out[i].Options, err = options(ctx, q, out[i].ID); err != nil {
			return nil, err
		}
	}
	return out, nil
}

func options(ctx context.Context, q store.Q, exerciseID string) ([]ExerciseOption, error) {
	rows, err := q.Query(ctx, "select option_key,option_text from echo_exercise_options where exercise_id=$1 order by sort_order", exerciseID)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, func(r pgx.CollectableRow) (ExerciseOption, error) {
		var o ExerciseOption
		err := r.Scan(&o.Key, &o.Text)
		return o, err
	})
}

func nextAction(p *LearnerProfile, lessons []LessonCard, attempts int, language string) string {
	switch {
	case p == nil:
		return "Choose a language and set your learning goal."
	case slices.ContainsFunc(lessons, func(l LessonCard) bool { return l.Due }):
		return "A review is due. Revisit the pattern before adding a new one."
	case len(lessons) == 0:
		return "No " + languageName(language) + " lessons are published yet. Your teacher can add and approve the first lesson."
	case attempts == 0:
		return "Start the first " + languageName(language) + " pattern lesson."
	}
	return "Try the transfer prompt, then return when your review is due."
}

var nonWord = regexp.MustCompile(`[^\p{L}\p{N}]+`)

func audioRecommendation(lessons []LessonCard, p *LearnerProfile) (*string, string) {
	if p == nil {
		return nil, "Set a learning goal to get a level-aware audio suggestion."
	}
	var audio []LessonCard
	for _, l := range lessons {
		if l.Audio != nil {
			audio = append(audio, l)
		}
	}
	if len(audio) == 0 {
		return nil, "Your teacher has not published rights-cleared audio for this language yet."
	}
	target := bandBeginner
	switch p.SelfReportedLevel {
	case "some":
		target = "A2"
	case comfortable:
		target = bandMiddle
	}
	terms := map[string]bool{}
	for _, t := range nonWord.Split(strings.ToLower(p.Goal), -1) {
		if len([]rune(t)) > 2 {
			terms[t] = true
		}
	}
	var selected *LessonCard
	best := math.MinInt
	for i := range audio {
		l := &audio[i]
		searchable := strings.ToLower(l.Title + " " + l.Topic + " " + l.Audio.TopicTags)
		score := 0
		if target == l.Audio.EditorialBand {
			score = 100
		}
		for t := range terms {
			if strings.Contains(searchable, t) {
				score++
			}
		}
		if score > best {
			selected, best = l, score
		}
	}
	bandName := "C1–C2 advanced"
	switch selected.Audio.EditorialBand {
	case bandBeginner:
		bandName = "A0–A1 beginner"
	case "A2":
		bandName = "A2 elementary"
	case bandMiddle:
		bandName = "B1–B2 intermediate"
	}
	reason := "This is the closest available audio level to your self-described starting route. "
	if target == selected.Audio.EditorialBand {
		reason = "Suggested for your self-described starting route. "
	}
	reason += "It is tagged " + selected.Audio.TopicTags + " and is in the " + bandName +
		" band. Change the filters or choose another lesson whenever you prefer."
	id := selected.ID
	return &id, reason
}

// Start creates or updates the learner profile.
func (s *Service) Start(ctx context.Context, accountID, goal, language, level string) (*EchoHome, error) {
	if !slices.Contains(CourseLanguages, language) {
		return nil, web.BadRequest("Choose Danish, German or Polish.")
	}
	if strings.TrimSpace(goal) == "" || text.Len(goal) > 300 {
		return nil, web.BadRequest("Describe your language learning goal in 1–300 characters.")
	}
	route := map[string]string{"new": "GUIDED", "some": "STANDARD", comfortable: "CHALLENGE"}[level]
	if route == "" {
		return nil, web.BadRequest("Choose new, some experience, or comfortable.")
	}
	var home *EchoHome
	err := s.DB.Tx(ctx, func(q store.Q) error {
		_, err := q.Exec(ctx, `insert into echo_learner_profiles(account_id,goal,self_reported_level,diagnostic_score,starting_route,language_code)
			values($1,$2,$3,0,$4,$5) on conflict (account_id) do update set goal=excluded.goal,self_reported_level=excluded.self_reported_level,
			diagnostic_score=0,starting_route=excluded.starting_route,language_code=excluded.language_code,updated_at=current_timestamp`,
			accountID, strings.TrimSpace(goal), level, route, language)
		if err != nil {
			return err
		}
		home, err = s.home(ctx, q, accountID)
		return err
	})
	return home, err
}

// ChooseLanguage switches the learner's course language.
func (s *Service) ChooseLanguage(ctx context.Context, accountID, language string) (*EchoHome, error) {
	if !slices.Contains(CourseLanguages, language) {
		return nil, web.BadRequest("Choose Danish, German or Polish.")
	}
	tag, err := s.DB.Exec(ctx, "update echo_learner_profiles set language_code=$1,updated_at=current_timestamp where account_id=$2", language, accountID)
	if err != nil {
		return nil, err
	}
	if tag.RowsAffected() != 1 {
		return nil, web.Conflict("Set up your Echo profile before changing language.")
	}
	return s.Home(ctx, accountID)
}

func languageName(code string) string {
	switch code {
	case "de":
		return "German"
	case "pl":
		return "Polish"
	}
	return "Danish"
}

// TeacherLessons lists every lesson in every state, for the course owner.
func (s *Service) TeacherLessons(ctx context.Context) ([]TeacherLesson, error) {
	return s.teacherLessons(ctx, s.DB, "")
}

func (s *Service) teacherLessons(ctx context.Context, q store.Q, onlyID string) ([]TeacherLesson, error) {
	sql := "select id,language_code,title,level,topic,objective,explanation,source_reference,skill_key,review_status,version,revision_of from echo_lessons"
	args := []any{}
	if onlyID != "" {
		sql += " where id=$1"
		args = append(args, onlyID)
	}
	rows, err := q.Query(ctx, sql+" order by language_code,sort_order,version desc", args...)
	if err != nil {
		return nil, err
	}
	out, err := pgx.CollectRows(rows, func(r pgx.CollectableRow) (TeacherLesson, error) {
		var l TeacherLesson
		err := r.Scan(&l.ID, &l.LanguageCode, &l.Title, &l.Level, &l.Topic, &l.Objective, &l.Explanation, &l.SourceReference,
			&l.SkillKey, &l.ReviewStatus, &l.Version, &l.RevisionOf)
		return l, err
	})
	if err != nil {
		return nil, err
	}
	for i := range out {
		if out[i].Exercises, err = teacherExercises(ctx, q, out[i].ID); err != nil {
			return nil, err
		}
		if out[i].Audio, err = s.audioLesson(ctx, q, out[i].ID, true); err != nil {
			return nil, err
		}
	}
	return out, nil
}

func (s *Service) teacherLesson(ctx context.Context, q store.Q, id string) (*TeacherLesson, error) {
	list, err := s.teacherLessons(ctx, q, id)
	if err != nil {
		return nil, err
	}
	if len(list) == 0 {
		return nil, web.NotFound("Lesson not found.")
	}
	return &list[0], nil
}

func teacherExercises(ctx context.Context, q store.Q, lessonID string) ([]TeacherExercise, error) {
	rows, err := q.Query(ctx, "select id,position,task_type,prompt,expected_answer,feedback_correct,feedback_incorrect from echo_exercises where lesson_id=$1 order by position", lessonID)
	if err != nil {
		return nil, err
	}
	type withID struct {
		id string
		e  TeacherExercise
	}
	list, err := pgx.CollectRows(rows, func(r pgx.CollectableRow) (withID, error) {
		var w withID
		err := r.Scan(&w.id, &w.e.Position, &w.e.TaskType, &w.e.Prompt, &w.e.ExpectedAnswer, &w.e.FeedbackCorrect, &w.e.FeedbackIncorrect)
		return w, err
	})
	if err != nil {
		return nil, err
	}
	out := make([]TeacherExercise, len(list))
	for i, w := range list {
		if w.e.Options, err = options(ctx, q, w.id); err != nil {
			return nil, err
		}
		if w.e.AcceptedAnswers, err = acceptedAnswers(ctx, q, w.id); err != nil {
			return nil, err
		}
		out[i] = w.e
	}
	return out, nil
}

func (s *Service) audioLesson(ctx context.Context, q store.Q, lessonID string, teacherView bool) (*AudioLessonContent, error) {
	sql := `select media_type,source_title,creator,source_url,playback_url,editorial_band,topic_tags,speech_rate,vocabulary_density,
		idiom_density,pronunciation_load,topic_familiarity,before_listening_prompt,gist_prompt,focus_prompt,transcript_text,rights_basis,
		link_allowed,playback_allowed,transcript_allowed,rights_reference,rights_expires_at from echo_audio_lessons where lesson_id=$1`
	if !teacherView {
		sql += " and link_allowed=true"
	}
	var a AudioLessonContent
	var basis, ref string
	var link, play bool
	var expires *time.Time
	err := q.QueryRow(ctx, sql, lessonID).Scan(&a.MediaType, &a.SourceTitle, &a.Creator, &a.SourceURL, &a.PlaybackURL, &a.EditorialBand,
		&a.TopicTags, &a.SpeechRate, &a.VocabularyDensity, &a.IdiomDensity, &a.PronunciationLoad, &a.TopicFamiliarity,
		&a.BeforeListeningPrompt, &a.GistPrompt, &a.FocusPrompt, &a.TranscriptText, &basis, &link, &play, &a.TranscriptAllowed, &ref, &expires)
	if err == pgx.ErrNoRows {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	if teacherView {
		a.RightsBasis, a.LinkAllowed, a.PlaybackAllowed, a.RightsReference = &basis, &link, &play, &ref
		if expires != nil {
			a.RightsExpiresAt = text.Ptr(expires.Format("2006-01-02"))
		}
		return &a, nil
	}
	// The learner sees media only where the rights allow it, and never the rights details.
	if !play {
		a.PlaybackURL = nil
	}
	if !a.TranscriptAllowed {
		a.TranscriptText = nil
	}
	return &a, nil
}

// SaveDraft stores a teacher's lesson as a DRAFT (a revision keeps its parent's place and takes the next version).
func (s *Service) SaveDraft(ctx context.Context, teacherID string, d LessonDraft) (*TeacherLesson, error) {
	var out *TeacherLesson
	err := s.DB.Tx(ctx, func(q store.Q) error {
		var err error
		out, err = s.saveDraft(ctx, q, teacherID, d)
		return err
	})
	return out, err
}

func (s *Service) saveDraft(ctx context.Context, q store.Q, teacherID string, d LessonDraft) (*TeacherLesson, error) {
	if err := validateDraft(d); err != nil {
		return nil, err
	}
	id := web.NewUUID()
	version, sortOrder := 1, 0
	if d.RevisionOf != nil && strings.TrimSpace(*d.RevisionOf) != "" {
		var pv, ps int
		err := q.QueryRow(ctx, "select version,sort_order from echo_lessons where id=$1 and review_status in ('PUBLISHED','UNPUBLISHED') and language_code=$2",
			*d.RevisionOf, d.LanguageCode).Scan(&pv, &ps)
		if err == pgx.ErrNoRows {
			return nil, web.NotFound("The lesson being revised was not found.")
		}
		if err != nil {
			return nil, err
		}
		version, sortOrder = pv+1, ps
	} else if d.SortOrder != nil {
		sortOrder = *d.SortOrder
	} else {
		if err := q.QueryRow(ctx, "select coalesce(max(sort_order),0)+1 from echo_lessons where language_code=$1", d.LanguageCode).Scan(&sortOrder); err != nil {
			return nil, err
		}
	}
	if sortOrder < 1 {
		return nil, web.BadRequest("Lesson order must be a positive number.")
	}
	_, err := q.Exec(ctx, `insert into echo_lessons(id,language_code,title,level,topic,objective,explanation,source_reference,content_status,
		skill_key,sort_order,review_status,version,revision_of,created_by) values($1,$2,$3,$4,$5,$6,$7,$8,'Teacher draft',$9,$10,'DRAFT',$11,$12,$13)`,
		id, d.LanguageCode, strings.TrimSpace(d.Title), strings.TrimSpace(d.Level), strings.TrimSpace(d.Topic), strings.TrimSpace(d.Objective),
		strings.TrimSpace(d.Explanation), strings.TrimSpace(d.SourceReference), strings.TrimSpace(d.SkillKey), sortOrder, version, d.RevisionOf, teacherID)
	if err == nil && d.Audio != nil {
		err = saveAudioDraft(ctx, q, id, *d.Audio)
	}
	for i, e := range d.Exercises {
		if err != nil {
			break
		}
		err = saveExerciseDraft(ctx, q, id, i+1, e)
	}
	if store.IsUniqueViolation(err) {
		return nil, web.Conflict("This lesson draft conflicts with existing content.")
	}
	if err != nil {
		return nil, err
	}
	return s.teacherLesson(ctx, q, id)
}

func saveExerciseDraft(ctx context.Context, q store.Q, lessonID string, position int, e ExerciseDraft) error {
	exerciseID := lessonID + "-" + strconv.Itoa(position)
	expected := e.ExpectedAnswer
	if e.TaskType == transfer {
		expected = nil
	}
	if _, err := q.Exec(ctx, `insert into echo_exercises(id,lesson_id,position,task_type,prompt,expected_answer,feedback_correct,feedback_incorrect)
		values($1,$2,$3,$4,$5,$6,$7,$8)`, exerciseID, lessonID, position, e.TaskType, strings.TrimSpace(e.Prompt), expected,
		safe(e.FeedbackCorrect), safe(e.FeedbackIncorrect)); err != nil {
		return err
	}
	if err := SaveAcceptedAnswers(ctx, q, exerciseID, e.AcceptedAnswers); err != nil {
		return err
	}
	for i, o := range e.Options {
		if o == nil || text.BlankS(o.Key, 16) || text.BlankS(o.Text, 500) {
			return web.BadRequest("Exercise options need a short key and text.")
		}
		if _, err := q.Exec(ctx, "insert into echo_exercise_options(exercise_id,option_key,option_text,sort_order) values($1,$2,$3,$4)",
			exerciseID, o.Key, strings.TrimSpace(o.Text), i+1); err != nil {
			return err
		}
	}
	return nil
}

// Publish makes a draft (or a withdrawn lesson) visible to learners. A revision archives its parent.
func (s *Service) Publish(ctx context.Context, teacherID, lessonID string) (*TeacherLesson, error) {
	var out *TeacherLesson
	err := s.DB.Tx(ctx, func(q store.Q) error {
		var err error
		out, err = s.publish(ctx, q, teacherID, lessonID)
		return err
	})
	return out, err
}

func (s *Service) publish(ctx context.Context, q store.Q, teacherID, lessonID string) (*TeacherLesson, error) {
	var parent *string
	var status string
	err := q.QueryRow(ctx, "select revision_of,review_status from echo_lessons where id=$1 and review_status in ('DRAFT','UNPUBLISHED')", lessonID).Scan(&parent, &status)
	if err == pgx.ErrNoRows {
		newer, err := store.Count(ctx, q, "select count(*) from echo_lessons where revision_of=$1 and review_status='PUBLISHED'", lessonID)
		if err != nil {
			return nil, err
		}
		if newer > 0 {
			return nil, web.Conflict("A newer revision of this lesson is published.")
		}
		return nil, web.NotFound("Draft lesson not found.")
	}
	if err != nil {
		return nil, err
	}
	if err := validateAudioForPublication(ctx, q, lessonID); err != nil {
		return nil, err
	}
	// Only a new revision replaces its parent; republishing a withdrawn lesson leaves its lineage alone.
	if status == "DRAFT" && parent != nil {
		tag, err := q.Exec(ctx, "update echo_lessons set review_status='ARCHIVED' where id=$1 and review_status in ('PUBLISHED','UNPUBLISHED')", *parent)
		if err != nil {
			return nil, err
		}
		if tag.RowsAffected() != 1 {
			return nil, web.Conflict("This revision is no longer based on the current published lesson.")
		}
	}
	tag, err := q.Exec(ctx, `update echo_lessons set review_status='PUBLISHED',content_status='Teacher-approved and published',approved_by=$1,
		approved_at=current_timestamp where id=$2 and review_status=$3`, teacherID, lessonID, status)
	if err != nil {
		return nil, err
	}
	if tag.RowsAffected() != 1 {
		return nil, web.NotFound("Draft lesson not found.")
	}
	if status == "UNPUBLISHED" {
		if err := audit(ctx, q, "ECHO_LESSON_REPUBLISHED", lessonID); err != nil {
			return nil, err
		}
	}
	return s.teacherLesson(ctx, q, lessonID)
}

// Unpublish withdraws a published lesson; attempts, mastery and review dates stay.
func (s *Service) Unpublish(ctx context.Context, lessonID string) (*TeacherLesson, error) {
	if text.BlankS(lessonID, 120) {
		return nil, web.BadRequest("Choose a lesson to unpublish.")
	}
	var out *TeacherLesson
	err := s.DB.Tx(ctx, func(q store.Q) error {
		tag, err := q.Exec(ctx, "update echo_lessons set review_status='UNPUBLISHED',content_status='Unpublished by teacher' where id=$1 and review_status='PUBLISHED'", lessonID)
		if err != nil {
			return err
		}
		if tag.RowsAffected() != 1 {
			n, err := store.Count(ctx, q, "select count(*) from echo_lessons where id=$1", lessonID)
			if err != nil {
				return err
			}
			if n == 0 {
				return web.NotFound("Published lesson not found.")
			}
			return web.Conflict("Only a published lesson can be unpublished.")
		}
		if err := audit(ctx, q, "ECHO_LESSON_UNPUBLISHED", lessonID); err != nil {
			return err
		}
		out, err = s.teacherLesson(ctx, q, lessonID)
		return err
	})
	return out, err
}

func audit(ctx context.Context, q store.Q, event, aggregate string) error {
	_, err := q.Exec(ctx, "insert into audit_events(id,event_type,aggregate_id) values($1,$2,$3)", web.NewUUID(), event, aggregate)
	return err
}

func validateDraft(d LessonDraft) error {
	if !slices.Contains(CourseLanguages, d.LanguageCode) || text.BlankS(d.Title, 240) || text.BlankS(d.Level, 32) ||
		text.BlankS(d.Topic, 120) || text.BlankS(d.Objective, 500) || text.BlankS(d.Explanation, 3000) ||
		text.BlankS(d.SourceReference, 500) || text.BlankS(d.SkillKey, 120) || len(d.Exercises) == 0 || len(d.Exercises) > 20 {
		return web.BadRequest("Complete lesson details, source reference, and 1–20 exercises.")
	}
	for _, e := range d.Exercises {
		if err := validateExercise(e); err != nil {
			return err
		}
	}
	if d.Audio != nil {
		return validateAudioDraft(*d.Audio)
	}
	return nil
}

func validateExercise(e ExerciseDraft) error {
	if !slices.Contains([]string{"SELECT", "TEXT", transfer}, e.TaskType) || text.BlankS(e.Prompt, 1000) {
		return web.BadRequest("Each exercise needs a supported type and prompt.")
	}
	isTransfer := e.TaskType == transfer
	if isTransfer && e.ExpectedAnswer != nil {
		return web.BadRequest("Transfer exercises must not define an automated expected answer.")
	}
	if !isTransfer && text.Blank(e.ExpectedAnswer, 500) {
		return web.BadRequest("Graded exercises need an expected answer.")
	}
	if e.AcceptedAnswers != nil && (e.TaskType != "TEXT" || len(e.AcceptedAnswers) > 10 ||
		slices.ContainsFunc(e.AcceptedAnswers, func(a string) bool { return text.BlankS(a, 500) })) {
		return web.BadRequest("Only typed exercises take extra accepted answers: up to 10, each at most 500 characters.")
	}
	if e.TaskType == "SELECT" && (len(e.Options) < 2 || len(e.Options) > 10 ||
		slices.ContainsFunc(e.Options, func(o *ExerciseOption) bool { return o == nil || text.BlankS(o.Key, 16) || text.BlankS(o.Text, 500) }) ||
		!slices.ContainsFunc(e.Options, func(o *ExerciseOption) bool { return o.Key == *e.ExpectedAnswer })) {
		return web.BadRequest("Choice exercises need 2–10 valid options including the expected-answer key.")
	}
	return nil
}

func validateAudioDraft(a AudioLessonDraft) error {
	demand := func(v int) bool { return v >= 1 && v <= 5 }
	if !slices.Contains([]string{"MUSIC", "PODCAST"}, a.MediaType) || text.BlankS(a.SourceTitle, 240) || text.BlankS(a.Creator, 240) ||
		!validHTTPS(&a.SourceURL) || !slices.Contains([]string{bandBeginner, "A2", bandMiddle, "C1_C2"}, a.EditorialBand) ||
		text.BlankS(a.TopicTags, 500) || !demand(a.SpeechRate) || !demand(a.VocabularyDensity) || !demand(a.IdiomDensity) ||
		!demand(a.PronunciationLoad) || !demand(a.TopicFamiliarity) || text.BlankS(a.BeforeListeningPrompt, 1000) ||
		text.BlankS(a.GistPrompt, 1000) || text.BlankS(a.FocusPrompt, 1000) ||
		!slices.Contains([]string{"ORIGINAL", "LICENSED", "PROVIDER_TERMS", "UNVERIFIED"}, a.RightsBasis) ||
		text.BlankS(a.RightsReference, 500) ||
		(a.PlaybackAllowed && !validHTTPS(a.PlaybackURL)) ||
		(!a.PlaybackAllowed && a.PlaybackURL != nil && strings.TrimSpace(*a.PlaybackURL) != "") ||
		(a.TranscriptAllowed && a.TranscriptText != nil && text.Len(*a.TranscriptText) > 5000) ||
		(!a.TranscriptAllowed && a.TranscriptText != nil && strings.TrimSpace(*a.TranscriptText) != "") {
		return web.BadRequest("Complete audio source, level, prompts, 1–5 demand ratings, and consistent rights permissions.")
	}
	if a.RightsExpiresAt != nil && strings.TrimSpace(*a.RightsExpiresAt) != "" {
		if _, err := time.Parse("2006-01-02", *a.RightsExpiresAt); err != nil {
			return web.BadRequest("Rights expiry must use YYYY-MM-DD.")
		}
	}
	return nil
}

func validHTTPS(v *string) bool {
	if text.Blank(v, 1500) {
		return false
	}
	u, err := url.Parse(strings.TrimSpace(*v))
	return err == nil && strings.EqualFold(u.Scheme, "https") && u.Host != "" && u.User == nil
}

func saveAudioDraft(ctx context.Context, q store.Q, lessonID string, a AudioLessonDraft) error {
	var playback, transcript, expires any
	if a.PlaybackURL != nil && strings.TrimSpace(*a.PlaybackURL) != "" {
		playback = strings.TrimSpace(*a.PlaybackURL)
	}
	if a.TranscriptAllowed {
		transcript = safe(a.TranscriptText)
	}
	if a.RightsExpiresAt != nil && strings.TrimSpace(*a.RightsExpiresAt) != "" {
		expires = *a.RightsExpiresAt
	}
	_, err := q.Exec(ctx, `insert into echo_audio_lessons(lesson_id,media_type,source_title,creator,source_url,playback_url,editorial_band,
		topic_tags,speech_rate,vocabulary_density,idiom_density,pronunciation_load,topic_familiarity,before_listening_prompt,gist_prompt,
		focus_prompt,transcript_text,rights_basis,link_allowed,playback_allowed,transcript_allowed,rights_reference,rights_expires_at)
		values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16,$17,$18,$19,$20,$21,$22,$23::date)`,
		lessonID, a.MediaType, strings.TrimSpace(a.SourceTitle), strings.TrimSpace(a.Creator), strings.TrimSpace(a.SourceURL), playback,
		a.EditorialBand, strings.TrimSpace(a.TopicTags), a.SpeechRate, a.VocabularyDensity, a.IdiomDensity, a.PronunciationLoad,
		a.TopicFamiliarity, strings.TrimSpace(a.BeforeListeningPrompt), strings.TrimSpace(a.GistPrompt), strings.TrimSpace(a.FocusPrompt),
		transcript, a.RightsBasis, a.LinkAllowed, a.PlaybackAllowed, a.TranscriptAllowed, strings.TrimSpace(a.RightsReference), expires)
	return err
}

func validateAudioForPublication(ctx context.Context, q store.Q, lessonID string) error {
	var basis string
	var link, play, transcriptAllowed bool
	var playback, transcript *string
	var ref string
	var expires *time.Time
	err := q.QueryRow(ctx, `select rights_basis,link_allowed,playback_url,playback_allowed,transcript_text,transcript_allowed,
		rights_reference,rights_expires_at from echo_audio_lessons where lesson_id=$1`, lessonID).
		Scan(&basis, &link, &playback, &play, &transcript, &transcriptAllowed, &ref, &expires)
	if err == pgx.ErrNoRows {
		return nil
	}
	if err != nil {
		return err
	}
	y, m, d := time.Now().Date()
	today := time.Date(y, m, d, 0, 0, 0, 0, time.UTC)
	if basis == "UNVERIFIED" || !link || text.BlankS(ref, 500) || (play && text.Blank(playback, 1500)) || (!play && playback != nil) ||
		(!transcriptAllowed && transcript != nil) || (expires != nil && expires.Before(today)) {
		return web.Conflict("Audio lesson cannot publish: verify source-link rights, remove unauthorized media/transcript, and check rights expiry.")
	}
	return nil
}

func safe(v *string) string {
	if v == nil {
		return ""
	}
	return strings.TrimSpace(*v)
}

// Practice grades one answer (or saves a transfer answer) and moves the skill's mastery and next review.
func (s *Service) Practice(ctx context.Context, accountID, exerciseID, answer string, selfCheck *bool) (*PracticeResult, error) {
	if strings.TrimSpace(answer) == "" || text.Len(answer) > 2000 {
		return nil, web.BadRequest("Enter an answer of at most 2000 characters.")
	}
	var out *PracticeResult
	err := s.DB.Tx(ctx, func(q store.Q) error {
		var taskType, skill, fbOK, fbBad string
		var expected *string
		err := q.QueryRow(ctx, `select e.task_type,e.expected_answer,l.skill_key,e.feedback_correct,e.feedback_incorrect
			from echo_exercises e join echo_lessons l on l.id=e.lesson_id where e.id=$1 and l.review_status='PUBLISHED'`, exerciseID).
			Scan(&taskType, &expected, &skill, &fbOK, &fbBad)
		if err == pgx.ErrNoRows {
			return web.NotFound("Learning exercise not found.")
		}
		if err != nil {
			return err
		}
		isTransfer := taskType == transfer
		if isTransfer && selfCheck == nil {
			return web.BadRequest("Complete the self-check for your transfer answer.")
		}
		graded := !isTransfer
		var accepted []string
		if graded {
			accepted = append(accepted, text.Deref(expected))
			if taskType == "TEXT" {
				more, err := acceptedAnswers(ctx, q, exerciseID)
				if err != nil {
					return err
				}
				accepted = append(accepted, more...)
			}
		}
		correct := graded && slices.ContainsFunc(accepted, func(e string) bool { return Normalize(answer) == Normalize(e) })
		var hint *string
		if graded && !correct && taskType == "TEXT" {
			hint = NearMiss(answer, accepted)
		}
		stored := strings.TrimSpace(answer)
		var isCorrect *bool
		if graded {
			isCorrect = &correct
		}
		if _, err := q.Exec(ctx, "insert into echo_attempts(id,account_id,exercise_id,answer,is_correct,is_transfer) values($1,$2,$3,$4,$5,$6)",
			web.NewUUID(), accountID, exerciseID, stored, isCorrect, isTransfer); err != nil {
			return err
		}
		var mastery float64
		var next *time.Time
		if graded {
			mastery, next, err = updateSkill(ctx, q, accountID, skill, correct)
		} else {
			err = q.QueryRow(ctx, "select mastery::float8, next_review_at from echo_skill_states where account_id=$1 and skill_key=$2", accountID, skill).Scan(&mastery, &next)
			if err == pgx.ErrNoRows {
				err = nil
			}
		}
		if err != nil {
			return err
		}
		if err := audit(ctx, q, "ECHO_PRACTICE_SUBMITTED", accountID); err != nil {
			return err
		}
		feedback := fbBad
		switch {
		case isTransfer:
			feedback = "Saved as your own transfer example. Echo does not automatically score free writing; compare your sentence with the pattern and your self-check."
		case correct:
			feedback = fbOK
		}
		out = &PracticeResult{ExerciseID: exerciseID, Answer: stored, Graded: graded, Correct: isCorrect, Feedback: feedback, Hint: hint,
			Mastery: mastery, NextReviewAt: text.InstantPtr(next), Transfer: isTransfer}
		return nil
	})
	return out, err
}

// updateSkill moves mastery by a fixed step and schedules the next review from the run of correct answers.
func updateSkill(ctx context.Context, q store.Q, accountID, skill string, correct bool) (float64, *time.Time, error) {
	var prev float64
	var streak int
	err := q.QueryRow(ctx, "select mastery::float8,correct_streak from echo_skill_states where account_id=$1 and skill_key=$2", accountID, skill).Scan(&prev, &streak)
	exists := err == nil
	if err != nil && err != pgx.ErrNoRows {
		return 0, nil, err
	}
	step := -0.2
	if correct {
		step = 0.2
	}
	mastery := math.Round(math.Max(0, math.Min(1, prev+step))*10000) / 10000
	interval := 1
	if correct {
		streak++
		interval = reviewIntervals[min(streak-1, len(reviewIntervals)-1)]
	} else {
		streak = 0
	}
	next := time.Now().Add(time.Duration(interval) * 24 * time.Hour)
	if !exists {
		_, err = q.Exec(ctx, `insert into echo_skill_states(account_id,skill_key,mastery,correct_streak,interval_days,next_review_at,attempts)
			values($1,$2,$3,$4,$5,$6,1)`, accountID, skill, mastery, streak, interval, next)
	} else {
		_, err = q.Exec(ctx, `update echo_skill_states set mastery=$1,correct_streak=$2,interval_days=$3,next_review_at=$4,attempts=attempts+1,
			updated_at=current_timestamp where account_id=$5 and skill_key=$6`, mastery, streak, interval, next, accountID, skill)
	}
	return mastery, &next, err
}

var audioSteps = []string{"GIST", "PHRASE", "STRUCTURE", "SOUND", transfer}

// AudioEvidence records a listening reflection (never scored automatically).
func (s *Service) AudioEvidence(ctx context.Context, accountID, lessonID, taskType, answer string, transcriptUsed bool, confidence int) (*AudioPracticeResult, error) {
	if strings.TrimSpace(answer) == "" || text.Len(answer) > 2000 {
		return nil, web.BadRequest("Enter a short reflection of at most 2000 characters.")
	}
	if !slices.Contains(audioSteps, taskType) {
		return nil, web.BadRequest("Choose a supported audio learning step.")
	}
	if confidence < 1 || confidence > 5 {
		return nil, web.BadRequest("Confidence must be between 1 and 5.")
	}
	err := s.DB.Tx(ctx, func(q store.Q) error {
		var transcriptAllowed bool
		err := q.QueryRow(ctx, `select a.transcript_allowed from echo_audio_lessons a join echo_lessons l on l.id=a.lesson_id
			where a.lesson_id=$1 and l.review_status='PUBLISHED' and a.link_allowed=true and (a.rights_expires_at is null or a.rights_expires_at>=current_date)`,
			lessonID).Scan(&transcriptAllowed)
		if err == pgx.ErrNoRows {
			return web.NotFound("Published audio lesson not found.")
		}
		if err != nil {
			return err
		}
		if transcriptUsed && !transcriptAllowed {
			return web.BadRequest("This lesson does not have permission to display a transcript.")
		}
		if _, err := q.Exec(ctx, `insert into echo_audio_attempts(id,account_id,lesson_id,task_type,response_chars,transcript_used,confidence)
			values($1,$2,$3,$4,$5,$6,$7)`, web.NewUUID(), accountID, lessonID, taskType, text.Len(strings.TrimSpace(answer)), transcriptUsed, confidence); err != nil {
			return err
		}
		return audit(ctx, q, "ECHO_AUDIO_EVIDENCE_SAVED", accountID)
	})
	if err != nil {
		return nil, err
	}
	repeat := taskType == "GIST" && confidence <= 2
	r := &AudioPracticeResult{Saved: true, TaskType: taskType, TranscriptUsed: transcriptUsed, Confidence: confidence,
		Feedback:     "Saved as listening evidence. Echo records this reflection without automatically scoring your listening or grammar.",
		NextTaskType: nextAudioTask(taskType), RepeatSuggested: repeat}
	if repeat {
		r.Feedback = "Saved. Your confidence was low, so try the first listen once more; use the context prompt as a clue before moving on."
		r.NextTaskType = "GIST"
	}
	return r, nil
}

func nextAudioTask(t string) string {
	switch t {
	case "GIST":
		return "PHRASE"
	case "PHRASE":
		return "STRUCTURE"
	case "STRUCTURE":
		return transfer
	}
	return "DONE"
}

func acceptedAnswers(ctx context.Context, q store.Q, exerciseID string) ([]string, error) {
	list, err := store.Strings(ctx, q, "select answer_text from echo_exercise_answers where exercise_id=$1 order by sort_order", exerciseID)
	if list == nil {
		list = []string{}
	}
	return list, err
}

// SaveAcceptedAnswers stores alternative correct answers for a typed exercise.
func SaveAcceptedAnswers(ctx context.Context, q store.Q, exerciseID string, answers []string) error {
	for i, a := range answers {
		if _, err := q.Exec(ctx, "insert into echo_exercise_answers(exercise_id,answer_text,sort_order) values($1,$2,$3)", exerciseID, strings.TrimSpace(a), i+1); err != nil {
			return err
		}
	}
	return nil
}
