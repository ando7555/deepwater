package exam

import (
	"context"
	"encoding/json"
	"log/slog"
	"math"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Service marks practice exam attempts (Java: ExamService). Closed parts are marked against the key; writing and
// speaking go to the Assessor. Every part must reach the pass mark. A practice estimate, never an official grade.
type Service struct {
	Content     *Content
	Assessor    Assessor
	DB          *store.DB
	PassPercent int
}

var levels = []string{"A1", "A2", "B1", "B2", "C1"}

const maxAnswer = 4000

// AIExaminer reports whether an AI marks writing and speaking.
func (s *Service) AIExaminer() bool {
	_, rules := s.Assessor.(Rules)
	return !rules
}

func (s *Service) Pass() int { return max(1, min(100, s.PassPercent)) }

type Result struct {
	ID              string       `json:"id"`
	ExamID          string       `json:"examId"`
	CreatedAt       string       `json:"createdAt"`
	Parts           []PartResult `json:"parts"`
	AveragePercent  int          `json:"averagePercent"`
	PassPercent     int          `json:"passPercent"`
	Ready           bool         `json:"ready"`
	TargetLevel     string       `json:"targetLevel"`
	LevelEstimate   string       `json:"levelEstimate"`
	ExaminerLevel   *string      `json:"examinerLevel"`
	ExaminerSummary *string      `json:"examinerSummary"`
	Verdict         string       `json:"verdict"`
	MarkedBy        string       `json:"markedBy"`
}

// UnmarshalJSON also reads attempts saved before Danish was added, which called "ready" "readyForB1".
func (r *Result) UnmarshalJSON(b []byte) error {
	type plain Result
	var aux struct {
		plain
		ReadyForB1 *bool `json:"readyForB1"`
	}
	if err := json.Unmarshal(b, &aux); err != nil {
		return err
	}
	*r = Result(aux.plain)
	if aux.ReadyForB1 != nil {
		r.Ready = *aux.ReadyForB1
	}
	return nil
}

type PartResult struct {
	ID      string       `json:"id"`
	Name    string       `json:"name"`
	English string       `json:"english"`
	Percent int          `json:"percent"`
	Passed  bool         `json:"passed"`
	Items   []ItemResult `json:"items"`
}

type ItemResult struct {
	ID         string          `json:"id"`
	Score      int             `json:"score"`
	Chosen     *int            `json:"chosen"`
	Answer     *int            `json:"answer"`
	Assessment *ItemAssessment `json:"assessment"`
}

type AttemptSummary struct {
	ID             string `json:"id"`
	CreatedAt      string `json:"createdAt"`
	Ready          bool   `json:"ready"`
	LevelEstimate  string `json:"levelEstimate"`
	AveragePercent int    `json:"averagePercent"`
}

func (s *Service) Submit(ctx context.Context, accountID, examID string, given map[string]*string) (*Result, error) {
	for _, v := range given {
		if v != nil && text.Len(*v) > maxAnswer {
			return nil, web.BadRequest("Keep each answer under 4000 characters.")
		}
	}
	e, err := s.Content.Exam(examID)
	if err != nil {
		return nil, err
	}
	answer := func(id string) string {
		if v := given[id]; v != nil {
			return *v
		}
		return ""
	}
	var open []OpenAnswer
	for _, p := range e.Parts {
		if p.Closed() {
			continue
		}
		for _, it := range p.Items {
			open = append(open, OpenAnswer{ItemID: it.ID, Kind: p.Kind, Prompt: text.Deref(it.Prompt), MinWords: deref(it.MinWords),
				MaxWords: deref(it.MaxWords), TopicWords: it.TopicWords, Text: answer(it.ID)})
		}
	}
	review, err := s.review(ctx, e.Target(), open)
	if err != nil {
		return nil, err
	}
	pass := s.Pass()
	var parts []PartResult
	ready, sum := true, 0
	var weak []string
	for _, p := range e.Parts {
		var pr PartResult
		if p.Closed() {
			pr = closedPart(p, answer, pass)
		} else {
			pr = openPart(p, review, pass)
		}
		parts = append(parts, pr)
		sum += pr.Percent
		if !pr.Passed {
			ready = false
			weak = append(weak, pr.English)
		}
	}
	average := 0
	if len(parts) > 0 {
		average = int(math.Round(float64(sum) / float64(len(parts))))
	}
	level := levelEstimate(e.Level, ready, average, pass)
	verdict := "You look ready for " + e.ShortName + ": every part reached " + strconv.Itoa(pass) + "%. This is a practice estimate, not an official result."
	if !ready {
		verdict = "Not ready for " + e.ShortName + " yet. Work on: " + strings.Join(weak, ", ") + ". Each part needs " + strconv.Itoa(pass) + "% or more."
	}
	r := &Result{ID: web.NewUUID(), ExamID: e.ID, CreatedAt: text.Instant(time.Now()), Parts: parts, AveragePercent: average,
		PassPercent: pass, Ready: ready, TargetLevel: e.Level, LevelEstimate: level, ExaminerLevel: review.OverallLevel,
		ExaminerSummary: review.OverallSummary, Verdict: verdict, MarkedBy: review.MarkedBy}
	raw, _ := store.Marshal(r)
	_, err = s.DB.Exec(ctx, "insert into exam_attempts(id,account_id,exam_id,eligible,level_estimate,average_percent,result) values($1,$2,$3,$4,$5,$6,$7)",
		r.ID, accountID, e.ID, ready, level, average, string(raw))
	return r, err
}

// History is the learner's last 20 attempts at one exam, newest first.
func (s *Service) History(ctx context.Context, accountID, examID string) ([]AttemptSummary, error) {
	if _, err := s.Content.Exam(examID); err != nil {
		return nil, err
	}
	rows, err := s.DB.Query(ctx, `select id, created_at, eligible, level_estimate, average_percent from exam_attempts
		where account_id=$1 and exam_id=$2 order by created_at desc limit 20`, accountID, examID)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, func(r pgx.CollectableRow) (AttemptSummary, error) {
		var a AttemptSummary
		var at time.Time
		err := r.Scan(&a.ID, &at, &a.Ready, &a.LevelEstimate, &a.AveragePercent)
		a.CreatedAt = text.Instant(at)
		return a, err
	})
}

func (s *Service) Attempt(ctx context.Context, accountID, examID, id string) (*Result, error) {
	var raw string
	err := s.DB.QueryRow(ctx, "select result from exam_attempts where account_id=$1 and exam_id=$2 and id=$3", accountID, examID, id).Scan(&raw)
	if err == pgx.ErrNoRows {
		return nil, web.NotFound("Attempt not found.")
	}
	if err != nil {
		return nil, err
	}
	var r Result
	return &r, json.Unmarshal([]byte(raw), &r)
}

func (s *Service) review(ctx context.Context, t Target, open []OpenAnswer) (*Review, error) {
	primary, err := s.Assessor.Review(t, open)
	if err != nil {
		slog.WarnContext(ctx, "AI examiner unavailable, marking with the fixed rubric", "error", err)
		return Rules{}.Review(t, open)
	}
	// Anything the AI did not mark is marked by the rules, so every answer gets a mark.
	var missing []OpenAnswer
	for _, a := range open {
		if _, ok := primary.Items[a.ItemID]; !ok {
			missing = append(missing, a)
		}
	}
	if len(missing) == 0 {
		return primary, nil
	}
	extra, err := Rules{}.Review(t, missing)
	if err != nil {
		return nil, err
	}
	for k, v := range extra.Items {
		primary.Items[k] = v
	}
	return primary, nil
}

func closedPart(p Part, answer func(string) string, pass int) PartResult {
	items := []ItemResult{}
	correct := 0
	for _, it := range p.Items {
		chosen := choiceOf(answer(it.ID))
		right := chosen != nil && it.Answer != nil && *chosen == *it.Answer
		score := 0
		if right {
			correct++
			score = 100
		}
		items = append(items, ItemResult{ID: it.ID, Score: score, Chosen: chosen, Answer: it.Answer})
	}
	percent := int(math.Round(100.0 * float64(correct) / float64(len(p.Items))))
	return PartResult{p.ID, p.Name, p.English, percent, percent >= pass, items}
}

func openPart(p Part, r *Review, pass int) PartResult {
	items := []ItemResult{}
	sum := 0
	for _, it := range p.Items {
		ir := ItemResult{ID: it.ID}
		if a, ok := r.Items[it.ID]; ok {
			a := a
			ir.Score, ir.Assessment = a.Score, &a
		}
		sum += ir.Score
		items = append(items, ir)
	}
	percent := 0
	if len(items) > 0 {
		percent = int(math.Round(float64(sum) / float64(len(items))))
	}
	return PartResult{p.ID, p.Name, p.English, percent, percent >= pass, items}
}

// levelEstimate: for a B1 exam, B1+ (all passed, strong average), B1, A2 (close) or A1-A2.
func levelEstimate(target string, allPass bool, average, pass int) string {
	i := max(2, slices.Index(levels, target))
	switch {
	case allPass && average >= 85:
		return target + "+"
	case allPass:
		return target
	case average >= pass-20:
		return levels[i-1]
	}
	return levels[i-2] + "-" + levels[i-1]
}

func choiceOf(v string) *int {
	n, err := strconv.Atoi(strings.TrimSpace(v))
	if err != nil {
		return nil
	}
	return &n
}

func deref(p *int) int {
	if p == nil {
		return 0
	}
	return *p
}
