package echo

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"

	"github.com/ando7555/deepwater/backend-go/internal/store"
)

type lessonSeed struct {
	ID, LanguageCode, Title, Level, Topic, Objective, Explanation, SourceReference, SkillKey string
	SortOrder                                                                                *int
	Exercises                                                                                []struct {
		TaskType          string
		Prompt            string
		ExpectedAnswer    *string
		AcceptedAnswers   []string
		FeedbackCorrect   *string
		FeedbackIncorrect *string
		Options           []ExerciseOption
	}
}

// ImportCatalog adds every lesson file in dir (echo/catalog/*.json) as a private DRAFT, unless a lesson with that id
// exists. Runs at start-up, one transaction per file (Java: EchoCatalogImport ApplicationRunner).
func ImportCatalog(ctx context.Context, db *store.DB, dir string) error {
	files, err := filepath.Glob(filepath.Join(dir, "*.json"))
	if err != nil {
		return err
	}
	for _, f := range files {
		raw, err := os.ReadFile(f)
		if err != nil {
			return err
		}
		var l lessonSeed
		if err := json.Unmarshal(raw, &l); err != nil {
			return fmt.Errorf("could not import catalog lesson %s: %w", filepath.Base(f), err)
		}
		if err := db.Tx(ctx, func(q store.Q) error { return importLesson(ctx, q, l) }); err != nil {
			return fmt.Errorf("could not import catalog lesson %s: %w", filepath.Base(f), err)
		}
	}
	return nil
}

func importLesson(ctx context.Context, q store.Q, l lessonSeed) error {
	if n, err := store.Count(ctx, q, "select count(*) from echo_lessons where id=$1", l.ID); err != nil || n > 0 {
		return err
	}
	var order int
	if l.SortOrder != nil {
		order = *l.SortOrder
	} else if err := q.QueryRow(ctx, "select coalesce(max(sort_order),0)+1 from echo_lessons where language_code=$1", l.LanguageCode).Scan(&order); err != nil {
		return err
	}
	if _, err := q.Exec(ctx, `insert into echo_lessons(id,language_code,title,level,topic,objective,explanation,source_reference,content_status,
		skill_key,sort_order,review_status,version) values($1,$2,$3,$4,$5,$6,$7,$8,'Starter catalog — teacher review required',$9,$10,'DRAFT',1)`,
		l.ID, l.LanguageCode, l.Title, l.Level, l.Topic, l.Objective, l.Explanation, l.SourceReference, l.SkillKey, order); err != nil {
		return err
	}
	for i, e := range l.Exercises {
		id := fmt.Sprintf("%s-%d", l.ID, i+1)
		if _, err := q.Exec(ctx, `insert into echo_exercises(id,lesson_id,position,task_type,prompt,expected_answer,feedback_correct,feedback_incorrect)
			values($1,$2,$3,$4,$5,$6,$7,$8)`, id, l.ID, i+1, e.TaskType, e.Prompt, e.ExpectedAnswer, deref(e.FeedbackCorrect), deref(e.FeedbackIncorrect)); err != nil {
			return err
		}
		if err := SaveAcceptedAnswers(ctx, q, id, e.AcceptedAnswers); err != nil {
			return err
		}
		for j, o := range e.Options {
			if _, err := q.Exec(ctx, "insert into echo_exercise_options(exercise_id,option_key,option_text,sort_order) values($1,$2,$3,$4)", id, o.Key, o.Text, j+1); err != nil {
				return err
			}
		}
	}
	return nil
}

func deref(s *string) string {
	if s == nil {
		return ""
	}
	return *s
}
