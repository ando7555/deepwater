package harbor

import (
	"math"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"
)

// Job is one posting as stored in harbor_jobs.
type Job struct {
	ID, Source, Title, Company string
	CountryCode, Location      *string
	Remote                     bool
	VisaSignal                 string
	Description                string
	Tags                       []string
	URL                        *string
	PostedAt                   *time.Time
	CompanyID                  *string
}

func deref(s *string) string {
	if s == nil {
		return ""
	}
	return *s
}

// TalentProfile is what Harbor knows about the person, mostly read from their CV and then corrected by them.
type TalentProfile struct {
	Headline         *string  `json:"headline"`
	Summary          *string  `json:"summary"`
	Skills           []string `json:"skills"`
	YearsExperience  *int     `json:"yearsExperience"`
	Languages        []string `json:"languages"`
	Citizenship      string   `json:"citizenship"`
	TargetCountries  []string `json:"targetCountries"`
	RemotePreference string   `json:"remotePreference"`
	CVFileName       *string  `json:"cvFileName"`
	HasCV            bool     `json:"hasCv"`
	UpdatedAt        *string  `json:"updatedAt"`
	CVCheck          *CVCheck `json:"cvCheck"`
}

func emptyProfile() *TalentProfile {
	return &TalentProfile{Skills: []string{}, Languages: []string{}, Citizenship: "UNKNOWN", TargetCountries: []string{},
		RemotePreference: "ANY"}
}

// Match explains a 0-100 score: up to 60 for skills, 25 for the title, 15 for the place.
type Match struct {
	Score         int      `json:"score"`
	MatchedSkills []string `json:"matchedSkills"`
	MissingSkills []string `json:"missingSkills"`
	Reasons       []string `json:"reasons"`
	WorkPermit    string   `json:"workPermit"`
}

var titleStopWords = map[string]bool{"and": true, "or": true, "the": true, "a": true, "an": true, "of": true, "for": true,
	"in": true, "at": true, "to": true, "with": true, "m": true, "w": true, "d": true, "f": true, "x": true, "senior": true,
	"junior": true, "mid": true, "level": true, "remote": true, "hybrid": true, "full": true, "time": true, "part": true}

func matchJob(p *TalentProfile, j *Job) Match {
	return matchWith(p, skillsOf(p), j, readFacts(j))
}

// matchWith is the same rule with the posting already read and the person's skills already looked up, so ranking
// many postings runs no regular expression for catalog skills.
func matchWith(p *TalentProfile, mine profileSkills, j *Job, f *jobFacts) Match {
	matched := []string{}
	for i, s := range p.Skills {
		hit := false
		if c := mine.canonical[i]; c != "" {
			hit = f.textSkills[c]
		} else {
			hit = mentionsSkill(j.Title+"\n"+strings.Join(j.Tags, " ")+"\n"+j.Description, s)
		}
		if hit {
			matched = append(matched, s)
		}
	}
	missing := []string{}
	for _, s := range f.titleSkills {
		if !mine.lower[strings.ToLower(s)] && len(missing) < 4 {
			missing = append(missing, s)
		}
	}
	target := max(1, min(5, len(p.Skills)))
	skillPoints := 0
	if len(p.Skills) > 0 {
		skillPoints = int(math.Floor(float64(float32(60)*float32(min(len(matched), target))/float32(target)) + 0.5))
	}
	shared := sharedWords(p.Headline, j.Title)
	titlePoints := 0
	if len(shared) > 0 {
		titlePoints = min(25, 13+6*(len(shared)-1))
	}
	country := deref(j.CountryCode)
	inTarget := country != "" && slices.Contains(p.TargetCountries, country)
	remoteOK := j.Remote && p.RemotePreference != "ONSITE"
	placePoints := 0
	if inTarget || remoteOK || len(p.TargetCountries) == 0 {
		placePoints = 15
	}
	reasons := []string{}
	if len(matched) > 0 {
		reasons = append(reasons, "Mentions "+strconv.Itoa(len(matched))+" of your skills: "+strings.Join(matched[:min(6, len(matched))], ", ")+".")
	} else if len(p.Skills) > 0 {
		reasons = append(reasons, "Mentions none of the skills in your profile.")
	}
	if len(shared) > 0 {
		reasons = append(reasons, "Title shares \""+strings.Join(shared, " ")+"\" with your headline.")
	}
	if inTarget {
		reasons = append(reasons, "In "+*countryName(country)+", one of your target countries.")
	} else if remoteOK {
		reasons = append(reasons, "Remote, which you said you accept.")
	}
	if len(missing) > 0 {
		reasons = append(reasons, "Asks for skills not in your profile: "+strings.Join(missing, ", ")+".")
	}
	return Match{min(100, skillPoints+titlePoints+placePoints), matched, missing, reasons, permitNeed(p.Citizenship, country)}
}

var titleSplit = regexp.MustCompile(`[^\p{L}\p{N}+#]+`)

func sharedWords(headline *string, title string) []string {
	out := []string{}
	if headline == nil || strings.TrimSpace(*headline) == "" {
		return out
	}
	titleWords := map[string]bool{}
	for _, w := range titleWordsOf(title) {
		titleWords[w] = true
	}
	for _, w := range titleWordsOf(*headline) {
		if titleWords[w] {
			out = append(out, w)
		}
	}
	return out
}

func titleWordsOf(s string) []string {
	var out []string
	seen := map[string]bool{}
	for _, w := range titleSplit.Split(strings.ToLower(s), -1) {
		if len([]rune(w)) > 1 && !titleStopWords[w] && !seen[w] {
			seen[w] = true
			out = append(out, w)
		}
	}
	return out
}
