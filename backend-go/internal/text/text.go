// Package text holds small string helpers that keep Go behaviour identical to the Java backend's
// (Java strings count UTF-16 units; Instant.toString prints fractions in groups of three digits).
package text

import (
	"strings"
	"time"
	"unicode/utf16"
)

// Len is the length Java's String.length() reports: UTF-16 code units.
func Len(s string) int {
	n := 0
	for _, r := range s {
		n += utf16.RuneLen(r)
	}
	return n
}

// Blank reports a missing, empty, whitespace-only or longer-than-max value.
func Blank(s *string, max int) bool {
	return s == nil || strings.TrimSpace(*s) == "" || Len(*s) > max
}

// BlankS is Blank for a plain string.
func BlankS(s string, max int) bool { return strings.TrimSpace(s) == "" || Len(s) > max }

// Deref returns "" for nil.
func Deref(s *string) string {
	if s == nil {
		return ""
	}
	return *s
}

// Ptr returns a pointer to s.
func Ptr[T any](v T) *T { return &v }

// Instant formats like java.time.Instant.toString(): UTC, and the fraction in 0, 3, 6 or 9 digits.
func Instant(t time.Time) string {
	t = t.UTC()
	ns := t.Nanosecond()
	switch {
	case ns == 0:
		return t.Format("2006-01-02T15:04:05Z")
	case ns%1_000_000 == 0:
		return t.Format("2006-01-02T15:04:05.000Z")
	case ns%1_000 == 0:
		return t.Format("2006-01-02T15:04:05.000000Z")
	}
	return t.Format("2006-01-02T15:04:05.000000000Z")
}

// InstantPtr is Instant for an optional time.
func InstantPtr(t *time.Time) *string {
	if t == nil {
		return nil
	}
	s := Instant(*t)
	return &s
}

// Truncate cuts s to at most n UTF-16 units (never inside a character).
func Truncate(s string, n int) string {
	if Len(s) <= n {
		return s
	}
	count := 0
	for i, r := range s {
		count += utf16.RuneLen(r)
		if count > n {
			return s[:i]
		}
	}
	return s
}
