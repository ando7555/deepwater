package harbor

import (
	"time"
	"unicode/utf16"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
)

func quote(s string) string {
	b, _ := store.Marshal(s)
	return string(b)
}

// truncate cuts to max UTF-16 units, like Java's substring(0, max).
func truncate(s string, max int) string { return text.Truncate(s, max) }

// cutPtr is JobCatalogService.cut for an optional value.
func cutPtr(s *string, max int) *string {
	if s == nil {
		return nil
	}
	v := truncate(*s, max)
	return &v
}

// javaSubstring takes UTF-16 units [from, to) like String.substring.
func javaSubstring(s string, from, to int) string {
	u := utf16.Encode([]rune(s))
	return string(utf16.Decode(u[from:to]))
}

func orEmpty[T any](s []T) []T {
	if s == nil {
		return []T{}
	}
	return s
}

// jlen is Java's String.length(): UTF-16 units.
func jlen(s string) int { return text.Len(s) }

func instantText(t time.Time) string { return text.Instant(t) }
