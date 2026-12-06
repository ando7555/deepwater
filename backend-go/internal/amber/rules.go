// Package amber is Amber, consent-first connections (Java: com.deepwater.amber).
package amber

import (
	"regexp"
	"slices"
	"strconv"
	"strings"

	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Intent is what a member is looking for. The Java enum becomes a string type plus a fixed order.
type Intent string

const (
	Dating   Intent = "DATING"
	Friends  Intent = "FRIENDS"
	Language Intent = "LANGUAGE"
)

// intents lists every intent in the Java enum's order (EnumSet iterates in that order).
var intents = []Intent{Dating, Friends, Language}

var intentWords = map[Intent]string{Dating: "dating", Friends: "new friends", Language: "a language partner"}

const (
	maxInterests      = 12
	maxInterestLength = 30
)

// Facts is what one person brings to matching (AmberRules.Facts). Empty strings stand for Java's null.
type Facts struct {
	Intents        []Intent
	Area           string
	Interests      []string
	Learning       []string
	LearningShared bool
	Speaks         []string
	MovingTo       string
}

// Match explains why two people are suggested to each other. No shared intent means no suggestion.
type Match struct {
	SharedIntents   []Intent
	SameArea        bool
	SharedInterests []string
	SameLearning    bool
	Exchange        []string
	Reasons         []string
	NewInTown       []string
}

func (m *Match) Eligible() bool { return len(m.SharedIntents) > 0 }

// MatchOf is AmberRules.match: every overlap becomes a sentence; there is no hidden score.
func MatchOf(me, them Facts) *Match {
	var shared []Intent
	for _, i := range intents {
		if slices.Contains(me.Intents, i) && slices.Contains(them.Intents, i) {
			shared = append(shared, i)
		}
	}
	sameArea := key(me.Area) != "" && key(me.Area) == key(them.Area)
	interests := sharedInterests(me.Interests, them.Interests)
	var bothLearning []string
	if me.LearningShared && them.LearningShared {
		bothLearning = overlap(me.Learning, them.Learning)
	}
	exchange := []string{}
	for _, l := range overlap(me.Learning, them.Speaks) {
		exchange = append(exchange, "Speaks "+l+", which you are learning")
	}
	if them.LearningShared {
		for _, l := range overlap(them.Learning, me.Speaks) {
			exchange = append(exchange, "Is learning "+l+", which you speak")
		}
	}
	moving := newInTown(me, them)
	reasons := []string{}
	if len(shared) > 0 {
		area := ""
		if sameArea {
			area = strings.TrimSpace(me.Area)
		}
		reasons = reasonsFor(shared, area, moving, interests, bothLearning, exchange)
	}
	return &Match{SharedIntents: shared, SameArea: sameArea, SharedInterests: interests, SameLearning: len(bothLearning) > 0,
		Exchange: exchange, Reasons: reasons, NewInTown: moving}
}

func newInTown(me, them Facts) []string {
	moving := []string{}
	myMove, theirMove := key(me.MovingTo), key(them.MovingTo)
	if myMove != "" && myMove == key(them.Area) {
		moving = append(moving, "Lives in "+strings.TrimSpace(me.MovingTo)+", where you are moving")
	}
	if theirMove != "" && theirMove == key(me.Area) {
		moving = append(moving, "Is moving to "+strings.TrimSpace(me.Area)+", where you live")
	}
	if myMove != "" && myMove == theirMove {
		moving = append(moving, "You are both moving to "+strings.TrimSpace(me.MovingTo))
	}
	return moving
}

// overlap returns the values of a that b also holds, compared without case and sorted so sentences are stable.
func overlap(a, b []string) []string {
	keys := map[string]bool{}
	for _, v := range b {
		keys[key(v)] = true
	}
	out := []string{}
	for _, v := range a {
		if keys[key(v)] {
			out = append(out, v)
		}
	}
	slices.Sort(out)
	return out
}

func sharedInterests(mine, theirs []string) []string {
	theirKeys := map[string]bool{}
	for _, v := range theirs {
		theirKeys[key(v)] = true
	}
	seen := map[string]bool{}
	out := []string{}
	for _, v := range mine {
		if k := key(v); theirKeys[k] && !seen[k] {
			seen[k] = true
			out = append(out, v)
		}
	}
	return out
}

func reasonsFor(shared []Intent, area string, moving, interests, learning, exchange []string) []string {
	words := make([]string, len(shared))
	for i, in := range shared {
		words[i] = intentWords[in]
	}
	reasons := []string{"You are both looking for " + strings.Join(words, " and ")}
	if area != "" {
		reasons = append(reasons, "You both chose "+area)
	}
	reasons = append(reasons, moving...)
	lower := make([]string, len(interests))
	for i, s := range interests {
		lower[i] = strings.ToLower(s)
	}
	switch {
	case len(lower) == 1:
		reasons = append(reasons, "1 shared interest: "+lower[0])
	case len(lower) > 1:
		reasons = append(reasons, strconv.Itoa(len(lower))+" shared interests: "+strings.Join(lower, ", "))
	}
	for _, l := range learning {
		reasons = append(reasons, "You are both learning "+l)
	}
	return append(reasons, exchange...)
}

// Compare is AmberRules.ORDER: same city (or a "new in town" link) first, then more shared interests, then a
// language exchange, then the same language being learned.
func Compare(a, b *Match) int {
	rank := func(m *Match) [4]int {
		near, learning := 1, 1
		if m.SameArea || len(m.NewInTown) > 0 {
			near = 0
		}
		if m.SameLearning {
			learning = 0
		}
		return [4]int{near, -len(m.SharedInterests), -len(m.Exchange), learning}
	}
	ra, rb := rank(a), rank(b)
	return slices.Compare(ra[:], rb[:])
}

var spaces = regexp.MustCompile(`\s+`)

// CleanInterests trims, drops blanks and case-insensitive duplicates, and rejects lists that are too long.
func CleanInterests(raw []string) ([]string, error) {
	seen := map[string]bool{}
	out := []string{}
	for _, v := range raw {
		if strings.TrimSpace(v) == "" {
			continue
		}
		clean := spaces.ReplaceAllString(strings.TrimSpace(v), " ")
		if text.Len(clean) > maxInterestLength {
			return nil, web.BadRequest("Keep each interest under " + strconv.Itoa(maxInterestLength) + " characters.")
		}
		if strings.Contains(clean, ",") {
			return nil, web.BadRequest("Add interests one at a time, without commas.")
		}
		if k := key(clean); !seen[k] {
			seen[k] = true
			out = append(out, clean)
		}
	}
	if len(out) > maxInterests {
		return nil, web.BadRequest("Choose up to " + strconv.Itoa(maxInterests) + " interests.")
	}
	return out, nil
}

func key(v string) string { return spaces.ReplaceAllString(strings.ToLower(strings.TrimSpace(v)), " ") }
