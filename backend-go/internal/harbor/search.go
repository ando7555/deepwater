package harbor

import (
	"context"
	"slices"
	"strings"
)

// Search is JobSearchService: ranks and filters postings for one person.
type Search struct {
	Catalog      *Catalog
	Profiles     *Profiles
	Applications *Applications
	facts        factsCache
}

// Filters: visa ANY | SPONSORED | NO_PERMIT_NEEDED | OPEN_TO_ME | NOT_RULED_OUT; remote ANY | REMOTE | ONSITE;
// source ALL | SAMPLE | LIVE; category ANY or a family code; language ANY | NO_LOCAL_REQUIRED.
type Filters struct {
	Q, Country, Remote, Visa, Source, Category, Language, Company string
	MinScore, Max                                                 *int
}

type JobMatch struct {
	Job               JobView `json:"job"`
	Match             Match   `json:"match"`
	ApplicationStatus *string `json:"applicationStatus"`
}

type SearchResult struct {
	Jobs           []JobMatch     `json:"jobs"`
	TotalJobs      int            `json:"totalJobs"`
	JobsByCountry  map[string]int `json:"jobsByCountry"` // a Go map marshals with sorted keys, like Java's TreeMap
	JobsByCategory map[string]int `json:"jobsByCategory"`
	CategoryLabels orderedMap     `json:"categoryLabels"`
	ProfileIsEmpty bool           `json:"profileIsEmpty"`
	JobsByCompany  map[string]int `json:"jobsByCompany"`
	MatchedJobs    int            `json:"matchedJobs"`
	Offset         int            `json:"offset"`
}

func (s *Search) Search(ctx context.Context, accountID string, f Filters, offset int) (*SearchResult, error) {
	profile, err := s.Profiles.Profile(ctx, accountID)
	if err != nil {
		return nil, err
	}
	statuses, err := s.Applications.statusesByJob(ctx, accountID)
	if err != nil {
		return nil, err
	}
	jobs, err := s.Catalog.Recent(ctx)
	if err != nil {
		return nil, err
	}
	facts := s.facts.factsFor(jobs)
	mine := skillsOf(profile)
	all := make([]JobMatch, 0, len(jobs))
	realJobs := false
	byID := map[string]*Job{}
	for _, j := range jobs {
		f := facts[j.ID]
		m := JobMatch{Job: viewWith(j, f.category, f.language), Match: matchWith(profile, mine, j, f)}
		if st, ok := statuses[j.ID]; ok {
			m.ApplicationStatus = &st
		}
		all = append(all, m)
		byID[j.ID] = j
		realJobs = realJobs || j.Source != "SAMPLE"
	}
	// Once real postings are in, the invented samples step aside unless someone asks for them.
	if realJobs && f.Source != "SAMPLE" {
		all = slices.DeleteFunc(all, func(m JobMatch) bool { return m.Job.Source == "SAMPLE" })
	}
	var matching []JobMatch
	for _, m := range all {
		if f.accepts(&m) {
			matching = append(matching, m)
		}
	}
	slices.SortStableFunc(matching, func(a, b JobMatch) int {
		if a.Match.Score != b.Match.Score {
			return b.Match.Score - a.Match.Score
		}
		return strings.Compare(a.Job.Title, b.Job.Title)
	})
	from := max(0, min(offset, len(matching)))
	shown := []JobMatch{}
	for _, m := range matching[from:] {
		if len(shown) == f.limit() {
			break
		}
		m.Job.HiringProcess = facts[m.Job.ID].hiring
		shown = append(shown, m)
	}
	countries := map[string]int{}
	for _, m := range all {
		if m.Job.CountryCode != nil {
			countries[*m.Job.CountryCode] = 0
		}
	}
	f2 := f
	f2.Country = ""
	for k, v := range countBy(all, f2, func(m *JobMatch) *string { return m.Job.CountryCode }) {
		countries[k] = v
	}
	f3 := f
	f3.Category = ""
	f4 := f
	f4.Company = ""
	return &SearchResult{Jobs: shown, TotalJobs: len(all), JobsByCountry: countries,
		JobsByCategory: countBy(all, f3, func(m *JobMatch) *string { return &m.Job.Category }),
		CategoryLabels: categoryLabels(), ProfileIsEmpty: len(profile.Skills) == 0,
		JobsByCompany: countBy(all, f4, func(m *JobMatch) *string { return m.Job.CompanyID }),
		MatchedJobs:   len(matching), Offset: from}, nil
}

func countBy(all []JobMatch, f Filters, key func(*JobMatch) *string) map[string]int {
	out := map[string]int{}
	for i := range all {
		if k := key(&all[i]); k != nil && f.accepts(&all[i]) {
			out[*k]++
		}
	}
	return out
}

func (f Filters) accepts(m *JobMatch) bool {
	j := &m.Job
	return f.keyword(j) && f.country(j) && f.remote(j) && f.visa(j, m.Match.WorkPermit) &&
		(f.MinScore == nil || m.Match.Score >= *f.MinScore) && f.source(j) &&
		(f.Category == "" || f.Category == "ANY" || f.Category == j.Category) &&
		(f.Language != "NO_LOCAL_REQUIRED" || j.LanguageNeed != needRequired) &&
		(f.Company == "" || f.Company == "ANY" || (j.CompanyID != nil && f.Company == *j.CompanyID))
}

func (f Filters) keyword(j *JobView) bool {
	if strings.TrimSpace(f.Q) == "" {
		return true
	}
	text := strings.ToLower(j.Title + " " + j.Company + " " + strings.Join(j.Tags, " ") + " " + j.Description)
	for _, w := range strings.Fields(strings.ToLower(f.Q)) {
		if !strings.Contains(text, w) {
			return false
		}
	}
	return true
}

func (f Filters) country(j *JobView) bool {
	if strings.TrimSpace(f.Country) == "" || f.Country == "ANY" {
		return true
	}
	return j.CountryCode != nil && slices.Contains(strings.Split(strings.ToUpper(f.Country), ","), *j.CountryCode)
}

func (f Filters) remote(j *JobView) bool {
	switch f.Remote {
	case "REMOTE":
		return j.Remote
	case "ONSITE":
		return !j.Remote
	}
	return true
}

func (f Filters) visa(j *JobView, permit string) bool {
	noPermit, sponsored := permit == "NOT_NEEDED", j.VisaSignal == "OFFERED"
	switch f.Visa {
	case "SPONSORED":
		return sponsored
	case "NO_PERMIT_NEEDED":
		return noPermit
	case "OPEN_TO_ME":
		return noPermit || sponsored
	case "NOT_RULED_OUT":
		return noPermit || j.VisaSignal != "NOT_OFFERED"
	}
	return true
}

func (f Filters) source(j *JobView) bool {
	sample := j.Source == "SAMPLE"
	switch f.Source {
	case "SAMPLE":
		return sample
	case "LIVE":
		return !sample
	}
	return true
}

func (f Filters) limit() int {
	if f.Max == nil {
		return 100
	}
	return max(1, min(200, *f.Max))
}
