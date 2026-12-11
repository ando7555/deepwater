package exam

import (
	"fmt"
	"math"
	"regexp"
	"strings"
	"unicode"
)

// Rules is the fixed rubric. It cannot judge grammar like a teacher, so it measures what it can count (length,
// linking words, word variety, the language's own letters, topic) and says its mark is a rough estimate.
type Rules struct{}

var word = regexp.MustCompile(`\p{L}+`)
var sentenceEnd = regexp.MustCompile(`[.!?]+`)
var sentenceEndSpace = regexp.MustCompile(`[.!?]+\s*`)

func (Rules) Review(t Target, answers []OpenAnswer) (*Review, error) {
	lang, err := LanguageOf(t.Language)
	if err != nil {
		return nil, err
	}
	items := map[string]ItemAssessment{}
	for _, a := range answers {
		items[a.ItemID] = assess(lang, a)
	}
	return &Review{Items: items, MarkedBy: markedByRules}, nil
}

func ptr(s string) *string { return &s }

func assess(lang *Language, a OpenAnswer) ItemAssessment {
	txt := strings.TrimSpace(a.Text)
	words := word.FindAllString(strings.ToLower(txt), -1)
	if len(words) == 0 {
		return ItemAssessment{Level: "A1", Summary: ptr("No answer was given."), Strengths: []string{}, Corrections: []Correction{},
			Tips: []string{"Write or say something for every task: an empty answer scores 0."}, MarkedBy: markedByRules}
	}
	if !looksLike(lang, words) {
		return ItemAssessment{Level: "A1", Summary: ptr("This does not look like " + lang.Name + ", so it was not marked."),
			Strengths: []string{}, Corrections: []Correction{}, Tips: []string{"Answer in " + lang.Name + "."}, MarkedBy: markedByRules}
	}
	strengths, tips := []string{}, []string{}
	task := taskScore(a, words, &strengths, &tips)
	coherence := coherenceScore(lang, txt, words, &strengths, &tips)
	vocabulary := vocabularyScore(words, &strengths, &tips)
	grammar := grammarGuess(lang, txt, words)
	tips = append(tips, "This mark comes from fixed rules (length, linking words, word variety), not from a teacher or the AI examiner, "+
		"so grammar is only roughly estimated (at most 15 of 25).")
	score := task + coherence + vocabulary + grammar
	return ItemAssessment{Score: score, Criteria: Criteria{task, coherence, vocabulary, grammar}, Level: levelFor(score),
		Summary: ptr(fmt.Sprintf("Rough estimate from fixed rules: %d words.", len(words))), Strengths: strengths,
		Corrections: []Correction{}, Tips: tips, MarkedBy: markedByRules}
}

func round(x float64) int { return int(math.Floor(x + 0.5)) } // Java Math.round

func taskScore(a OpenAnswer, words []string, strengths, tips *[]string) int {
	count := len(words)
	var length int
	switch {
	case count < a.MinWords:
		length = round(15.0 * float64(count) / float64(max(1, a.MinWords)))
		*tips = append(*tips, fmt.Sprintf("Write at least %d words; you wrote %d.", a.MinWords, count))
	case float64(count) > float64(a.MaxWords)*1.3:
		length = 11
		*tips = append(*tips, fmt.Sprintf("Keep to about %d words; you wrote %d.", a.MaxWords, count))
	default:
		length = 15
		*strengths = append(*strengths, "The length fits the task.")
	}
	joined := strings.Join(words, " ")
	onTopic := 0
	for _, t := range a.TopicWords {
		if strings.Contains(joined, strings.ToLower(t)) {
			onTopic++
		}
	}
	topic := 10
	if len(a.TopicWords) > 0 {
		topic = min(10, round(10.0*float64(onTopic)/float64(min(2, len(a.TopicWords)))))
	}
	if topic < 5 {
		*tips = append(*tips, "Answer every point of the task; the answer seems to miss its topic.")
	}
	return length + topic
}

func coherenceScore(lang *Language, txt string, words []string, strengths, tips *[]string) int {
	seen := map[string]bool{}
	for _, w := range words {
		if lang.LinkingWords[w] {
			seen[w] = true
		}
	}
	linking := len(seen)
	sentences := 0
	for _, s := range sentenceEnd.Split(txt, -1) {
		if strings.TrimSpace(s) != "" {
			sentences++
		}
	}
	score := min(15, linking*3) + min(10, sentences*2)
	if linking >= 3 {
		*strengths = append(*strengths, fmt.Sprintf("You join ideas with linking words (%d different ones).", linking))
	} else {
		*tips = append(*tips, "Join sentences with words like: "+lang.LinkingExamples+".")
	}
	return min(25, score)
}

func vocabularyScore(words []string, strengths, tips *[]string) int {
	distinct := map[string]bool{}
	for _, w := range words {
		distinct[w] = true
	}
	variety := float64(len(distinct)) / float64(len(words))
	score := round(math.Max(0, math.Min(1, (variety-0.35)/0.4)) * 25)
	if score >= 18 {
		*strengths = append(*strengths, "You use a good range of different words.")
	} else {
		*tips = append(*tips, "Try not to repeat the same words; use synonyms.")
	}
	return score
}

func grammarGuess(lang *Language, txt string, words []string) int {
	own := 0
	for _, w := range words {
		if lang.Letters.MatchString(w) {
			own++
		}
	}
	share := float64(own) / float64(len(words))
	letters := 10
	if share < lang.LetterShare {
		letters = round(share / lang.LetterShare * 10)
	}
	capitalised := true
	for _, s := range sentenceEndSpace.Split(txt, -1) {
		if strings.TrimSpace(s) == "" {
			continue
		}
		first := []rune(strings.TrimSpace(s))[0]
		if !unicode.IsUpper(first) {
			capitalised = false
		}
	}
	if capitalised {
		return letters + 5
	}
	return letters + 2
}

func looksLike(lang *Language, words []string) bool {
	own := 0
	for _, w := range words {
		if lang.FunctionWords[w] || lang.Letters.MatchString(w) {
			own++
		}
	}
	return own*6 >= len(words)
}

func levelFor(score int) string {
	switch {
	case score >= 85:
		return "B2"
	case score >= 60:
		return "B1"
	case score >= 35:
		return "A2"
	}
	return "A1"
}
