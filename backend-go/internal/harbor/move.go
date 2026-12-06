package harbor

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

const (
	trackEU    = "EU"
	trackNonEU = "NON_EU"
	noteLimit  = 500
)

var stepStatuses = []string{"TODO", "DOING", "DONE", "SKIPPED"}

// Guide is the "Move to Denmark" checklist from harbor/move-denmark.json.
type Guide struct {
	Country     string      `json:"country"`
	CountryName string      `json:"countryName"`
	CheckedOn   string      `json:"checkedOn"`
	Disclaimer  string      `json:"disclaimer"`
	Phases      []Phase     `json:"phases"`
	Steps       []GuideStep `json:"steps"`
}

type Phase struct {
	ID    string `json:"id"`
	Title string `json:"title"`
}

type Source struct {
	Name string `json:"name"`
	URL  string `json:"url"`
}

type GuideStep struct {
	ID     string   `json:"id"`
	Phase  string   `json:"phase"`
	Tracks []string `json:"tracks"`
	After  []string `json:"after"`
	Title  string   `json:"title"`
	Why    string   `json:"why"`
	How    []string `json:"how"`
	Source *Source  `json:"source"`
	App    *string  `json:"app"`
}

// LoadGuide reads and checks the guide: a broken file fails at start-up, not as a step nobody can reach.
func LoadGuide(path string) (*Guide, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var g Guide
	if err := json.Unmarshal(raw, &g); err != nil {
		return nil, err
	}
	seen, phases := map[string]bool{}, map[string]bool{}
	for _, p := range g.Phases {
		phases[p.ID] = true
	}
	for i := range g.Steps {
		s := &g.Steps[i]
		s.Tracks, s.After, s.How = orEmpty(s.Tracks), orEmpty(s.After), orEmpty(s.How)
		if seen[s.ID] {
			return nil, fmt.Errorf("duplicate move step %s", s.ID)
		}
		seen[s.ID] = true
		if !phases[s.Phase] {
			return nil, fmt.Errorf("unknown phase for %s", s.ID)
		}
		if len(s.Tracks) == 0 || slices.ContainsFunc(s.Tracks, func(t string) bool { return t != trackEU && t != trackNonEU }) {
			return nil, fmt.Errorf("bad tracks for %s", s.ID)
		}
		for _, before := range s.After {
			if !seen[before] || before == s.ID {
				return nil, fmt.Errorf("%s depends on a later or unknown step %s", s.ID, before)
			}
		}
	}
	return &g, nil
}

func (g *Guide) step(id string) *GuideStep {
	for i := range g.Steps {
		if g.Steps[i].ID == id {
			return &g.Steps[i]
		}
	}
	return nil
}

// StepView: state is READY, WAITING, DONE or SKIPPED; hint is a nudge from the person's own tracker.
type StepView struct {
	ID        string   `json:"id"`
	Phase     string   `json:"phase"`
	Title     string   `json:"title"`
	Why       string   `json:"why"`
	How       []string `json:"how"`
	Source    *Source  `json:"source"`
	App       *string  `json:"app"`
	Status    string   `json:"status"`
	State     string   `json:"state"`
	Note      *string  `json:"note"`
	WaitingOn []string `json:"waitingOn"`
	Hint      *string  `json:"hint"`
}

type Plan struct {
	Country        string     `json:"country"`
	CountryName    string     `json:"countryName"`
	CheckedOn      string     `json:"checkedOn"`
	Disclaimer     string     `json:"disclaimer"`
	Phases         []Phase    `json:"phases"`
	Citizenship    string     `json:"citizenship"`
	Track          *string    `json:"track"`
	TrackChosen    bool       `json:"trackChosen"`
	MoveDate       *string    `json:"moveDate"`
	DaysToMove     *int       `json:"daysToMove"`
	OpenBeforeMove int        `json:"openBeforeMove"`
	Total          int        `json:"total"`
	Done           int        `json:"done"`
	NextStepID     *string    `json:"nextStepId"`
	Steps          []StepView `json:"steps"`
}

// Move is MovePlanService. Days count in Danish time, because that is where the move happens.
type Move struct {
	DB           *store.DB
	Guide        *Guide
	Profiles     *Profiles
	Applications *Applications
}

var denmark = func() *time.Location {
	if l, err := time.LoadLocation("Europe/Copenhagen"); err == nil {
		return l
	}
	return time.UTC
}()

func today() time.Time {
	now := time.Now().In(denmark)
	return time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, time.UTC)
}

func closed(s string) bool { return s == "DONE" || s == "SKIPPED" }

type savedStep struct {
	status string
	note   *string
}

func (m *Move) Plan(ctx context.Context, accountID string) (*Plan, error) {
	var track *string
	var moveDate *time.Time
	err := m.DB.QueryRow(ctx, "select track, move_date from harbor_move_plans where account_id=$1", accountID).Scan(&track, &moveDate)
	if err != nil && !errors.Is(err, pgx.ErrNoRows) {
		return nil, err
	}
	profile, err := m.Profiles.Profile(ctx, accountID)
	if err != nil {
		return nil, err
	}
	chosen := track != nil
	if track == nil {
		track = trackFor(profile.Citizenship)
	}
	steps := []StepView{}
	if track != nil {
		if steps, err = m.steps(ctx, accountID, *track); err != nil {
			return nil, err
		}
	}
	g := m.Guide
	p := &Plan{Country: g.Country, CountryName: g.CountryName, CheckedOn: g.CheckedOn, Disclaimer: g.Disclaimer, Phases: g.Phases,
		Citizenship: profile.Citizenship, Track: track, TrackChosen: chosen, Total: len(steps), Steps: steps}
	if moveDate != nil {
		d := moveDate.Format("2006-01-02")
		days := int(moveDate.Sub(today()).Hours() / 24)
		p.MoveDate, p.DaysToMove = &d, &days
	}
	for _, s := range steps {
		if s.State == "READY" && p.NextStepID == nil {
			id := s.ID
			p.NextStepID = &id
		}
		if closed(s.State) {
			p.Done++
		} else if s.Phase == "before" {
			p.OpenBeforeMove++
		}
	}
	return p, nil
}

func (m *Move) steps(ctx context.Context, accountID, track string) ([]StepView, error) {
	saved := map[string]savedStep{}
	rows, err := m.DB.Query(ctx, "select step_id, status, note from harbor_move_steps where account_id=$1", accountID)
	if err != nil {
		return nil, err
	}
	for rows.Next() {
		var id string
		var s savedStep
		if err := rows.Scan(&id, &s.status, &s.note); err != nil {
			rows.Close()
			return nil, err
		}
		saved[id] = s
	}
	rows.Close()
	statuses, err := m.Applications.statusesByJob(ctx, accountID)
	if err != nil {
		return nil, err
	}
	offer := false
	for _, s := range statuses {
		offer = offer || s == "OFFER"
	}
	inTrack := map[string]bool{}
	var trackSteps []GuideStep
	for _, s := range m.Guide.Steps {
		if slices.Contains(s.Tracks, track) {
			trackSteps = append(trackSteps, s)
			inTrack[s.ID] = true
		}
	}
	out := []StepView{}
	for _, s := range trackSteps {
		waiting := []string{}
		for _, id := range s.After {
			if own, ok := saved[id]; inTrack[id] && (!ok || !closed(own.status)) {
				waiting = append(waiting, m.Guide.step(id).Title)
			}
		}
		own, has := saved[s.ID]
		status := "TODO"
		if has {
			status = own.status
		}
		state := status
		if !closed(status) {
			state = "READY"
			if len(waiting) > 0 {
				state = "WAITING"
			}
		}
		v := StepView{ID: s.ID, Phase: s.Phase, Title: s.Title, Why: s.Why, How: s.How, Source: s.Source, App: s.App,
			Status: status, State: state, WaitingOn: waiting}
		if has {
			v.Note = own.note
		}
		if s.ID == "job" && offer && status != "DONE" {
			h := "You marked a job as Offer in your tracker. Tick this step when you have accepted it."
			v.Hint = &h
		}
		out = append(out, v)
	}
	return out, nil
}

type PlanInput struct {
	Track    *string `json:"track"`
	MoveDate *string `json:"moveDate"`
}

func (m *Move) Update(ctx context.Context, accountID string, in PlanInput) (*Plan, error) {
	var track *string
	if in.Track != nil && strings.TrimSpace(*in.Track) != "" {
		track = in.Track
		if *track != trackEU && *track != trackNonEU {
			return nil, web.BadRequest("Choose the EU/EEA/Swiss track or the work-permit track.")
		}
	}
	var date *time.Time
	if in.MoveDate != nil && strings.TrimSpace(*in.MoveDate) != "" {
		d, err := time.Parse("2006-01-02", *in.MoveDate)
		if err != nil {
			return nil, web.BadRequest("Give the move date as YYYY-MM-DD.")
		}
		t := today()
		if d.Before(t.AddDate(-1, 0, 0)) || d.After(t.AddDate(5, 0, 0)) {
			return nil, web.BadRequest("Pick a move date within the next five years.")
		}
		date = &d
	}
	if _, err := m.DB.Exec(ctx, `insert into harbor_move_plans(account_id,country,track,move_date) values($1,$2,$3,$4)
		on conflict (account_id) do update set track=excluded.track, move_date=excluded.move_date, updated_at=current_timestamp`,
		accountID, m.Guide.Country, track, date); err != nil {
		return nil, err
	}
	return m.Plan(ctx, accountID)
}

type StepInput struct {
	Status *string `json:"status"`
	Note   *string `json:"note"`
}

// UpdateStep: a missing note keeps the saved one, an empty note clears it.
func (m *Move) UpdateStep(ctx context.Context, accountID, stepID string, in StepInput) (*Plan, error) {
	if m.Guide.step(stepID) == nil {
		return nil, web.NotFound("There is no such step.")
	}
	status := "TODO"
	if in.Status != nil {
		status = *in.Status
	}
	if !slices.Contains(stepStatuses, status) {
		return nil, web.BadRequest("Unknown step status.")
	}
	var note *string
	if in.Note != nil && strings.TrimSpace(*in.Note) != "" {
		v := strings.TrimSpace(*in.Note)
		if jlen(v) > noteLimit {
			return nil, web.BadRequest("Keep the note under " + strconv.Itoa(noteLimit) + " characters.")
		}
		note = &v
	}
	if _, err := m.DB.Exec(ctx, `insert into harbor_move_steps(account_id,step_id,status,note) values($1,$2,$3,$4)
		on conflict (account_id, step_id) do update set status=excluded.status,
		note=case when $5 then harbor_move_steps.note else excluded.note end, updated_at=current_timestamp`,
		accountID, stepID, status, note, in.Note == nil); err != nil {
		return nil, err
	}
	return m.Plan(ctx, accountID)
}

// trackFor: EU/EEA and Swiss citizens share the free-movement track; "other" needs a permit; unknown asks.
func trackFor(c string) *string {
	switch citizenship(c) {
	case "EU_EEA", "SWISS":
		t := trackEU
		return &t
	case "OTHER":
		t := trackNonEU
		return &t
	}
	return nil
}
