package harbor

import (
	"regexp"
	"strings"
)

const (
	categoryOther = "OTHER"
	needRequired  = "REQUIRED"
	needPlus      = "PLUS"
	needEnglishOK = "ENGLISH_OK"
	needNotStated = "NOT_STATED"
)

type family struct {
	code, label string
	pattern     *regexp.Regexp
}

// families are checked in order: the first that matches wins.
var families = []family{
	{"PRODUCT_LEAD", "Product & leadership", regexp.MustCompile(`\b(product owner|product manager|engineering manager|head of|director|scrum master|team lead|tech lead)\b`)},
	{"DATA_AI", "Data & AI", regexp.MustCompile(`\b(data|machine learning|ml|ai|llm|analyst|scientist|analytics)\b`)},
	{"CLOUD_DEVOPS", "Cloud & DevOps", regexp.MustCompile(`\b(devops|platform|sre|site reliability|cloud|infrastructure|kubernetes)\b`)},
	{"FRONTEND", "Frontend & full-stack", regexp.MustCompile(`\b(frontend|front-end|full-stack|fullstack|react|ui|mobile)\b`)},
	{"BACKEND", "Backend", regexp.MustCompile(`\b(backend|back-end|java|kotlin|software engineer|developer|go|python)\b`)},
}

var (
	localLanguageRE = regexp.MustCompile(`\b(danish|swedish|norwegian|german|french|dutch|finnish|polish|italian|icelandic)\b`)
	notNeededRE     = regexp.MustCompile(`\b(not required|not needed|no need|not necessary|not a must)\b`)
	aPlusRE         = regexp.MustCompile(`\b(a plus|nice to have|an advantage|a bonus|helpful|lessons|preferred)\b`)
	requiredRE      = regexp.MustCompile(`\b(required|must|fluent|fluency|professional level|native|level|[abc][12])\b`)
	englishOnlyRE   = regexp.MustCompile(`english is (our|the) (working|company|office) language|working language is english|english-speaking|in english`)
	clauseSplitRE   = regexp.MustCompile(`[.;!?\n]`)
)

// category is the job family, read from the title first and the tags second.
func category(j *Job) string {
	title := strings.ToLower(j.Title)
	for _, f := range families {
		if f.pattern.MatchString(title) {
			return f.code
		}
	}
	tags := strings.ToLower(strings.Join(j.Tags, " "))
	for _, f := range families {
		if f.pattern.MatchString(tags) {
			return f.code
		}
	}
	return categoryOther
}

func categoryLabels() orderedMap {
	out := orderedMap{}
	for _, f := range families {
		out = append(out, pair{f.code, f.label})
	}
	return append(out, pair{categoryOther, "Other roles"})
}

type languageNeed struct {
	need     string
	language *string
}

func (l languageNeed) rank() int {
	switch l.need {
	case needRequired:
		return 3
	case needPlus:
		return 2
	case needEnglishOK:
		return 1
	}
	return 0
}

// languageNeedOf says what a posting asks of the local language: REQUIRED, PLUS, ENGLISH_OK or NOT_STATED.
func languageNeedOf(description string) languageNeed {
	text := strings.ToLower(description)
	best := languageNeed{needNotStated, nil}
	if englishOnlyRE.MatchString(text) {
		best = languageNeed{needEnglishOK, nil}
	}
	for _, clause := range clauseSplitRE.Split(text, -1) {
		m := localLanguageRE.FindStringSubmatch(clause)
		if m == nil {
			continue
		}
		name := strings.ToUpper(m[1][:1]) + m[1][1:]
		if found, ok := clauseNeed(clause, name); ok && found.rank() > best.rank() {
			best = found
		}
	}
	return best
}

func clauseNeed(clause, language string) (languageNeed, bool) {
	plus := aPlusRE.MatchString(clause)
	if notNeededRE.MatchString(clause) {
		if plus {
			return languageNeed{needPlus, &language}, true
		}
		return languageNeed{needEnglishOK, nil}, true
	}
	if plus {
		return languageNeed{needPlus, &language}, true
	}
	if requiredRE.MatchString(clause) {
		return languageNeed{needRequired, &language}, true
	}
	return languageNeed{}, false
}
