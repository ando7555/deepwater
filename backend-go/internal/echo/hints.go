package echo

import (
	"regexp"
	"sort"
	"strings"
	"unicode"

	"golang.org/x/text/unicode/norm"
)

const (
	hintSpecialLetters = "Almost. Check the special letters, such as æ, ø, å or ä, ö, ü, ß."
	hintWordOrder      = "You have the right words. Check the word order."
	hintSpelling       = "Very close. Check the spelling of one word."
)

// punctOrSpace is Java's [\p{Punct}\s]+ : ASCII punctuation and ASCII whitespace.
var punctOrSpace = regexp.MustCompile("[!-/:-@\\[-`{-~ \t\n\x0B\f\r]+")

// Normalize lower-cases, applies NFKC and turns runs of punctuation and spaces into one space.
func Normalize(value string) string {
	lower := norm.NFKC.String(strings.ToLower(strings.TrimSpace(value)))
	return strings.TrimSpace(punctOrSpace.ReplaceAllString(lower, " "))
}

// NearMiss is a tentative, rule-based hint for a typed answer that is close to an accepted one. It never reveals
// the answer.
func NearMiss(answer string, accepted []string) *string {
	given := Normalize(answer)
	for _, e := range accepted {
		target := Normalize(e)
		if target != "" && given != target && foldLetters(given) == foldLetters(target) {
			return ptr(hintSpecialLetters)
		}
	}
	for _, e := range accepted {
		target := Normalize(e)
		if strings.Contains(target, " ") && sortedWords(given) == sortedWords(target) {
			return ptr(hintWordOrder)
		}
	}
	for _, e := range accepted {
		target := Normalize(e)
		if len(utf16Units(target)) >= 4 && editDistanceAtMostOne(utf16Units(given), utf16Units(target)) {
			return ptr(hintSpelling)
		}
	}
	return nil
}

func ptr(s string) *string { return &s }

func foldLetters(v string) string {
	v = strings.NewReplacer("æ", "ae", "ø", "o", "ß", "ss").Replace(v)
	var b strings.Builder
	for _, r := range norm.NFD.String(v) {
		if !unicode.Is(unicode.M, r) {
			b.WriteRune(r)
		}
	}
	return b.String()
}

func sortedWords(v string) string {
	words := strings.Split(v, " ")
	sort.Strings(words)
	return strings.Join(words, " ")
}

func utf16Units(s string) []rune { return []rune(s) }

func editDistanceAtMostOne(a, b []rune) bool {
	if abs(len(a)-len(b)) > 1 {
		return false
	}
	i, j, edits := 0, 0, 0
	for i < len(a) && j < len(b) {
		if a[i] == b[j] {
			i++
			j++
			continue
		}
		edits++
		if edits > 1 {
			return false
		}
		switch {
		case len(a) > len(b):
			i++
		case len(a) < len(b):
			j++
		default:
			i++
			j++
		}
	}
	return edits+(len(a)-i)+(len(b)-j) <= 1
}

func abs(n int) int {
	if n < 0 {
		return -n
	}
	return n
}
