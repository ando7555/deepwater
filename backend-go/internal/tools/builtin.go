package tools

import (
	"context"

	"github.com/ando7555/deepwater/backend-go/internal/amber"
	"github.com/ando7555/deepwater/backend-go/internal/echo"
	"github.com/ando7555/deepwater/backend-go/internal/exam"
	"github.com/ando7555/deepwater/backend-go/internal/harbor"
	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
)

const (
	maxJobs          = 20
	descriptionChars = 400
)

// Modules are the services the built-in tools read from.
type Modules struct {
	Echo         *echo.Service
	Cards        *echo.Cards
	Jobs         *harbor.Search
	Applications *harbor.Applications
	Exams        *exam.Service
	Amber        *amber.Service
}

// BuiltIn lists the member tools in their fixed order (Echo, Harbor, exams, Amber).
func BuiltIn(m Modules) []*Tool {
	empty := Schema(map[string]any{})
	attempts := func(examID string) Handler {
		return func(ctx context.Context, account string, _ map[string]any) (any, error) {
			list, err := m.Exams.History(ctx, account, examID)
			if err != nil {
				return nil, err
			}
			return map[string]any{"attempts": list}, nil
		}
	}
	return []*Tool{
		{Name: "echo_overview", Title: "Echo learning overview", ReadOnly: true, InputSchema: empty,
			Description: "The person's Echo language-learning state: chosen language, goal, the suggested next step, " +
				"answer totals, and each lesson with its mastery (0 to 1) and whether it is due for review.",
			Handler: func(ctx context.Context, account string, _ map[string]any) (any, error) {
				home, err := m.Echo.Home(ctx, account)
				if err != nil {
					return nil, err
				}
				return overview(home), nil
			}},
		{Name: "echo_cards", Title: "Echo phrase cards", ReadOnly: true,
			Description: "The person's phrase cards for their current Echo language, with Leitner box and next review time. " +
				"By default only the cards due now.",
			InputSchema: Schema(map[string]any{"dueOnly": Prop("boolean", "Only cards due for review now. Default true.")}),
			Handler: func(ctx context.Context, account string, args map[string]any) (any, error) {
				dueOnly := true
				if b := Bool(args, "dueOnly"); b != nil && !*b {
					dueOnly = false
				}
				all, err := m.Cards.List(ctx, account)
				if err != nil {
					return nil, err
				}
				list := []echo.EchoCard{}
				for _, c := range all {
					if !dueOnly || c.Due {
						list = append(list, c)
					}
				}
				return map[string]any{"count": len(list), "cards": list}, nil
			}},
		{Name: "echo_add_card", Title: "Add an Echo phrase card",
			Description: "Adds one phrase card to the person's deck for their current Echo language. Use it only when the " +
				"person asked for the card. front is the phrase in the language being learned; back is its meaning.",
			InputSchema: Schema(map[string]any{
				"front": Prop("string", "The phrase in the language being learned, for example \"en kop kaffe\"."),
				"back":  Prop("string", "What it means, for example \"a cup of coffee\"."),
			}, "front", "back"),
			Handler: func(ctx context.Context, account string, args map[string]any) (any, error) {
				front, err := Text(args, "front")
				if err != nil {
					return nil, err
				}
				back, err := Text(args, "back")
				if err != nil {
					return nil, err
				}
				return m.Cards.Save(ctx, account, front, back, nil)
			}},
		{Name: "harbor_find_jobs", Title: "Find matching jobs in Harbor", ReadOnly: true,
			Description: "Jobs ranked by a 0-100 match score against the person's Harbor talent profile (built from their CV), " +
				"with the matched and missing skills and the work-permit situation for each.",
			InputSchema: Schema(map[string]any{
				"query":   Prop("string", "Words to look for in the title, company or description."),
				"country": Prop("string", "Two-letter country code, for example DK, SE, NO, CH, DE."),
				"visa": map[string]any{"type": "string", "enum": []string{"ANY", "SPONSORED", "NO_PERMIT_NEEDED", "OPEN_TO_ME", "NOT_RULED_OUT"},
					"description": "Work-permit filter. OPEN_TO_ME = no permit needed or the posting offers sponsorship."},
				"remote":                   map[string]any{"type": "string", "enum": []string{"ANY", "REMOTE", "ONSITE"}},
				"localLanguageNotRequired": Prop("boolean", "Hide postings that require the local language."),
				"minScore":                 map[string]any{"type": "integer", "minimum": 0, "maximum": 100},
				"max": map[string]any{"type": "integer", "minimum": 1, "maximum": maxJobs,
					"description": "How many jobs to return. Default 10."},
			}),
			Handler: func(ctx context.Context, account string, args map[string]any) (any, error) {
				return findJobs(ctx, m.Jobs, account, args)
			}},
		{Name: "harbor_applications", Title: "Harbor application tracker", ReadOnly: true, InputSchema: empty,
			Description: "The jobs the person is tracking in Harbor and where each application stands.",
			Handler: func(ctx context.Context, account string, _ map[string]any) (any, error) {
				list, err := m.Applications.List(ctx, account)
				if err != nil {
					return nil, err
				}
				return map[string]any{"applications": list}, nil
			}},
		{Name: "polish_b1_results", Title: "Polish B1 practice results", ReadOnly: true, InputSchema: empty,
			Description: "The person's Polish B1 practice exam attempts, newest first: average percent, level estimate and " +
				"whether the examiner judged them ready for B1.",
			Handler: attempts("polish-b1")},
		{Name: "danish_pd3_results", Title: "Danish PD3 practice results", ReadOnly: true, InputSchema: empty,
			Description: "The person's Danish practice exam attempts (in the shape of Prøve i Dansk 3, level B2), newest first: " +
				"average percent, level estimate and whether the examiner judged them ready for PD3.",
			Handler: attempts("danish-pd3")},
		{Name: "german_b1_results", Title: "German B1 practice results", ReadOnly: true, InputSchema: empty,
			Description: "The person's German B1 practice exam attempts (in the shape of the Goethe-Zertifikat B1), newest first: " +
				"average percent, level estimate and whether the examiner judged them ready for B1.",
			Handler: attempts("german-b1")},
		{Name: "amber_my_profile", Title: "My Amber profile", ReadOnly: true, InputSchema: empty,
			Description: "The person's own Amber profile, or joined=false if they have not joined Amber. " +
				"Never returns anything about other members.",
			Handler: func(ctx context.Context, account string, _ map[string]any) (any, error) {
				return m.Amber.Profile(ctx, account)
			}},
	}
}

// overview is the home screen without the exercise lists, which an assistant does not need.
func overview(h *echo.EchoHome) *store.Ordered {
	lessons := []*store.Ordered{}
	for _, l := range h.Lessons {
		lessons = append(lessons, (&store.Ordered{}).Set("id", l.ID).Set("title", l.Title).Set("level", l.Level).
			Set("topic", l.Topic).Set("mastery", l.Mastery).Set("attempts", l.Attempts).Set("due", l.Due).
			Set("nextReviewAt", l.NextReviewAt))
	}
	return (&store.Ordered{}).Set("onboarded", h.Onboarded).Set("profile", h.Profile).Set("nextAction", h.NextAction).
		Set("totalAttempts", h.TotalAttempts).Set("correctAttempts", h.CorrectAttempts).Set("lessons", lessons)
}

func findJobs(ctx context.Context, search *harbor.Search, account string, args map[string]any) (any, error) {
	limit := 10
	if n := Integer(args, "max"); n != nil {
		limit = max(1, min(maxJobs, *n))
	}
	f := harbor.Filters{Q: Optional(args, "query"), Country: Optional(args, "country"), Remote: Optional(args, "remote"),
		Visa: Optional(args, "visa"), MinScore: Integer(args, "minScore"), Max: &limit}
	if b := Bool(args, "localLanguageNotRequired"); b != nil && *b {
		f.Language = "NO_LOCAL_REQUIRED"
	}
	result, err := search.Search(ctx, account, f, 0)
	if err != nil {
		return nil, err
	}
	jobs := []*store.Ordered{}
	for _, m := range result.Jobs {
		j := m.Job
		summary := j.Description
		if text.Len(summary) > descriptionChars {
			summary = text.Truncate(summary, descriptionChars) + "…"
		}
		o := (&store.Ordered{}).Set("id", j.ID).Set("title", j.Title).Set("company", j.Company).Set("country", j.CountryName).
			Set("location", j.Location).Set("remote", j.Remote).Set("url", j.URL)
		if j.HiringProcess != nil {
			o.Set("hiringProcess", j.HiringProcess)
		}
		jobs = append(jobs, o.Set("summary", summary).Set("score", m.Match.Score).Set("matchedSkills", m.Match.MatchedSkills).
			Set("missingSkills", m.Match.MissingSkills).Set("reasons", m.Match.Reasons).Set("workPermit", m.Match.WorkPermit).
			Set("applicationStatus", m.ApplicationStatus))
	}
	return (&store.Ordered{}).Set("profileHasNoSkills", result.ProfileIsEmpty).Set("totalJobs", result.TotalJobs).
		Set("matchedJobs", result.MatchedJobs).Set("jobs", jobs), nil
}
