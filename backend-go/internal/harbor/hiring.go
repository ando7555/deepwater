package harbor

import (
	"regexp"
	"slices"
	"strings"
	"unicode"
)

// HiringProcess is the list of hiring steps a posting describes, read with plain text rules.
type HiringProcess struct {
	Steps      []Step `json:"steps"`
	Interviews int    `json:"interviews"`
}

type Step struct {
	Name      string `json:"name"`
	Detail    string `json:"detail"`
	Interview bool   `json:"interview"`
}

var (
	processFirst   = []string{"interview", "recruitment", "recruiting", "hiring", "selection", "application"}
	processSecond  = []string{"process", "journey", "steps", "stages"}
	leadingWords   = []string{"the", "our", "about", "what", "is", "what's", "how", "does"}
	otherHeadings  = []string{"how we hire", "what to expect", "what happens next", "our process", "next steps in the process", "rekrutteringsproces", "ansættelsesproces", "rekryteringsprocess", "ansettelsesprosess", "rekrutteringsprosess", "bewerbungsprozess", "der bewerbungsprozess", "unser bewerbungsprozess", "auswahlprozess", "der auswahlprozess", "so geht's weiter", "so gehts weiter"}
	proseTriggers  = []string{"includes", "include", "consists of", "consist of", "involves", "involve", "looks like this", "is as follows"}
	stepWords      = []string{"interview", "call", "chat", "screen", "test", "assignment", "case", "challenge", "assessment", "presentation", "meeting", "conversation", "offer", "reference", "task", "onsite", "on-site", "panel", "final", "technical", "culture", "coffee", "fika", "deep dive", "deep-dive", "hiring manager", "recruiter", "talent", "home test", "take-home", "pair", "coding", "demo", "pitch", "working session", "samtale", "gespräch", "intervju", "kennenlernen", "vorstellung", "opgave", "aufgabe", "referenzen", "tilbud", "angebot", "erbjudande"}
	interviewWords = []string{"interview", "call", "chat", "screen", "meeting", "conversation", "panel", "onsite", "on-site", "coffee", "fika", "deep dive", "deep-dive", "pair", "samtale", "gespräch", "intervju", "kennenlernen", "vorstellung"}
	notInterview   = []string{"offer", "reference", "tilbud", "angebot", "erbjudande", "referenzen"}
	listWords      = []string{"step", "stage", "round"}
	fillerWords    = []string{"an", "a", "the", "one", "finally"}
)

const (
	bullets          = "-•●*·▪◦‣➤✓✔→"
	numberSeparators = ".):-–"
	arrow            = "→"
	maxSteps         = 8
	maxSkipped       = 3
)

var lineBreaks = regexp.MustCompile(`\r\n|\r|\n`)

// readHiringProcess returns the steps the posting lists, or nil when it names fewer than two.
func readHiringProcess(text string) *HiringProcess {
	if strings.TrimSpace(text) == "" {
		return nil
	}
	clean := strings.NewReplacer(" ", " ", " ", " ").Replace(text)
	var lines []string
	for _, l := range lineBreaks.Split(clean, -1) {
		if l = strings.TrimSpace(l); l != "" {
			lines = append(lines, l)
		}
	}
	for i := range lines {
		if found := underHeading(lines, i); found != nil {
			return found
		}
	}
	return fromProse(strings.ReplaceAll(clean, "\n", " "))
}

func underHeading(lines []string, i int) *HiringProcess {
	line := lines[i]
	if jlen(line) > 120 || !isHeading(line) {
		return nil
	}
	after := ""
	if c := strings.Index(line, ":"); c >= 0 {
		after = line[c+1:]
	}
	chain := arrows(after)
	if chain == nil && i+1 < len(lines) {
		chain = arrows(lines[i+1])
	}
	if chain != nil {
		return chain
	}
	return stepsAfter(lines, i+1)
}

func isHeading(line string) bool {
	lower := strings.ToLower(line)
	for _, h := range otherHeadings {
		if strings.HasPrefix(lower, h) {
			return true
		}
	}
	words := strings.Fields(normaliseText(lower))
	at := 0
	for at < len(words) && at < 3 && slices.Contains(leadingWords, words[at]) {
		at++
	}
	return at+1 < len(words) && slices.Contains(processFirst, words[at]) && slices.Contains(processSecond, words[at+1])
}

func fromProse(text string) *HiringProcess {
	lower := strings.ToLower(text)
	if len(lower) != len(text) { // lowercasing changed byte offsets; fall back to rune-safe search on the lowered copy
		text = lower
	}
	for _, first := range processFirst {
		phrase := first + " process"
		for at := strings.Index(lower, phrase); at >= 0; {
			if listed := proseAfter(text, lower, at+len(phrase)); listed != nil {
				return listed
			}
			next := strings.Index(lower[at+1:], phrase)
			if next < 0 {
				break
			}
			at += 1 + next
		}
	}
	return nil
}

func proseAfter(text, lower string, from int) *HiringProcess {
	end := strings.Index(lower[from:], ".")
	if end < 0 {
		end = len(lower)
	} else {
		end += from
	}
	sentence := lower[from:end]
	for _, t := range proseTriggers {
		if at := strings.Index(sentence, t); at >= 0 && at <= 40 {
			if listed := listAfter(text[from+at+len(t) : end]); listed != nil {
				return listed
			}
		}
	}
	return nil
}

func listAfter(clause string) *HiringProcess {
	rest := strings.TrimSpace(clause)
	rest = strings.TrimPrefix(rest, ":")
	if jlen(rest) < 10 {
		return nil
	}
	joined := strings.NewReplacer(" and then ", ",", " followed by ", ",").Replace(rest)
	joined = strings.ReplaceAll(joined, " and ", ",")
	joined = strings.ReplaceAll(joined, ";", ",")
	return fromParts(strings.Split(joined, ","))
}

func arrows(line string) *HiringProcess {
	joined := strings.NewReplacer("->", arrow, "⟶", arrow, "➔", arrow, "»", arrow).Replace(line)
	if !strings.Contains(joined, arrow) {
		return nil
	}
	return fromParts(strings.Split(joined, arrow))
}

func fromParts(parts []string) *HiringProcess {
	var steps []Step
	for _, p := range parts {
		name := dropFillers(strings.TrimSpace(p))
		if n := jlen(name); n >= 3 && n <= 90 && mentions(name, stepWords) && len(steps) < maxSteps {
			steps = append(steps, named(name, ""))
		}
	}
	return finish(steps)
}

func stepsAfter(lines []string, start int) *HiringProcess {
	var steps []Step
	skipped := 0
	for i := start; i < len(lines) && len(steps) < maxSteps && skipped <= maxSkipped; i++ {
		if s := stepOf(lines[i], true); s != nil {
			steps = append(steps, *s)
		} else if len(steps) == 0 {
			skipped++
		} else {
			skipped = maxSkipped + 1
		}
	}
	return finish(steps)
}

func finish(steps []Step) *HiringProcess {
	if len(steps) < 2 {
		return nil
	}
	n := 0
	for _, s := range steps {
		if s.Interview {
			n++
		}
	}
	return &HiringProcess{steps, n}
}

func stepOf(line string, underHeading bool) *Step {
	body, listed := afterNumber(line)
	if !listed {
		body, listed = afterBullet(line)
	}
	if !listed {
		body = line
	}
	body = strings.TrimSpace(body)
	if split := labelEnd(body); split > 0 && mentions(body[:split], stepWords) {
		name := strings.TrimSpace(strings.NewReplacer("*", "", "_", "").Replace(body[:split]))
		detail := strings.TrimSpace(labelMark.ReplaceAllString(body[split:], ""))
		if name == "" || wordCount(name) > 9 {
			return nil
		}
		s := named(name, detail)
		return &s
	}
	limit := 90
	if listed {
		limit = 110
	}
	plain := (listed || (underHeading && !strings.HasSuffix(body, "."))) && jlen(body) <= limit && mentions(body, stepWords)
	if !plain {
		return nil
	}
	name := strings.TrimSpace(strings.NewReplacer("*", "", "_", "").Replace(body))
	if name == "" || wordCount(name) > 9 {
		return nil
	}
	s := named(name, "")
	return &s
}

var labelMark = regexp.MustCompile(`^\s*[:–—-]`)

func afterNumber(line string) (string, bool) {
	rest := line
	lower := strings.ToLower(rest)
	for _, w := range listWords {
		if strings.HasPrefix(lower, w) {
			rest = strings.TrimLeftFunc(rest[len(w):], unicode.IsSpace)
			break
		}
	}
	worded := len(rest) != len(line)
	digits := 0
	for digits < len(rest) && digits < 2 && rest[digits] >= '0' && rest[digits] <= '9' {
		digits++
	}
	if digits == 0 {
		return "", false
	}
	rest = strings.TrimLeftFunc(rest[digits:], unicode.IsSpace)
	if r := []rune(rest); len(r) > 0 && strings.ContainsRune(numberSeparators, r[0]) {
		rest = string(r[1:])
	} else if !worded {
		return "", false
	}
	rest = strings.TrimSpace(rest)
	return rest, rest != ""
}

func afterBullet(line string) (string, bool) {
	r := []rune(line)
	if len(r) < 2 || !strings.ContainsRune(bullets, r[0]) {
		return "", false
	}
	rest := strings.TrimSpace(string(r[1:]))
	return rest, rest != ""
}

// labelEnd is where a "Name: detail" or "Name – detail" label ends, or -1 (positions counted in UTF-16 like Java).
func labelEnd(body string) int {
	best := -1
	for _, mark := range []string{":", " – ", " — ", " - "} {
		at := strings.Index(body, mark)
		if at < 0 {
			continue
		}
		units := jlen(body[:at])
		if units >= 3 && units <= 70 && (best < 0 || at < best) {
			best = at
		}
	}
	return best
}

func named(name, detail string) Step {
	clean := strings.TrimRight(name, ".;:")
	clean = strings.TrimSpace(clean)
	short := detail
	if jlen(detail) > 220 {
		short = strings.TrimSpace(javaSubstring(detail, 0, 217)) + "…"
	}
	interview := mentions(clean, interviewWords) && !mentions(clean, notInterview)
	if r := []rune(clean); len(r) > 0 {
		clean = strings.ToUpper(string(r[0])) + string(r[1:])
	}
	return Step{clean, short, interview}
}

func dropFillers(part string) string {
	for _, f := range fillerWords {
		if strings.HasPrefix(strings.ToLower(part), f+" ") && len(part) > len(f)+1 {
			return strings.TrimSpace(part[len(f)+1:])
		}
	}
	return part
}

// mentions is true when any keyword starts a word of the text ("call" matches "calls", not "recall").
func mentions(text string, keywords []string) bool {
	padded := " " + normaliseText(text) + " "
	for _, k := range keywords {
		if strings.Contains(padded, " "+k) {
			return true
		}
	}
	return false
}

func normaliseText(text string) string {
	return strings.Map(func(r rune) rune {
		if unicode.IsLetter(r) || unicode.IsDigit(r) || r == '-' || r == '\'' {
			return r
		}
		return ' '
	}, strings.ToLower(text))
}

func wordCount(s string) int { return len(strings.Fields(s)) }
