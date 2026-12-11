package harbor

import (
	"bytes"
	"fmt"
	"math"
	"regexp"
	"slices"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/ledongthuc/pdf"

	"github.com/ando7555/deepwater/backend-go/internal/web"
)

const maxCVText = 60_000

// cvLayout holds what the formatting check reads from a PDF: pages, font families and the smallest body text size.
type cvLayout struct {
	pages    int
	fonts    []string
	smallest *float64
}

type cvDocument struct {
	text   string
	layout *cvLayout
}

// readCV reads a PDF, plain-text or Markdown CV. Java uses Apache PDFBox; Go uses the pure-Go ledongthuc/pdf reader.
func readCV(fileName string, b []byte) (*cvDocument, error) {
	name := strings.ToLower(fileName)
	var text string
	var layout *cvLayout
	switch {
	case strings.HasSuffix(name, ".pdf") || (len(b) > 4 && string(b[:4]) == "%PDF"):
		t, l, err := readPDF(b)
		if err != nil {
			return nil, web.BadRequest("This PDF could not be read. Try saving it again as PDF, or paste the text.")
		}
		text, layout = t, l
	case strings.HasSuffix(name, ".txt") || strings.HasSuffix(name, ".md") || name == "":
		text = strings.ToValidUTF8(string(b), "�")
	default:
		return nil, web.BadRequest("Upload a PDF or .txt file, or paste the text of your CV.")
	}
	text = strings.TrimSpace(strings.ReplaceAll(text, "\x00", ""))
	if text == "" {
		return nil, web.BadRequest("No text was found in this file. A scanned image CV needs to be pasted as text.")
	}
	return &cvDocument{truncate(text, maxCVText), layout}, nil
}

// readPDF rebuilds lines from the positioned text pieces and collects font families and sizes on the way.
func readPDF(b []byte) (text string, layout *cvLayout, err error) {
	defer func() { // the PDF parser panics on some broken files; treat that as unreadable
		if r := recover(); r != nil {
			err = fmt.Errorf("pdf: %v", r)
		}
	}()
	r, err := pdf.NewReader(bytes.NewReader(b), int64(len(b)))
	if err != nil {
		return "", nil, err
	}
	fonts := map[string]bool{}
	charsBySize := map[float64]int{}
	var out strings.Builder
	for i := 1; i <= r.NumPage(); i++ {
		page := r.Page(i)
		if page.V.IsNull() {
			continue
		}
		pieces := page.Content().Text
		type row struct {
			y      float64
			pieces []pdf.Text
		}
		var rows []*row
		for _, t := range pieces {
			if t.Font != "" {
				fonts[fontFamily(t.Font)] = true
			}
			size := math.Round(t.FontSize*2) / 2
			charsBySize[size] += utf8.RuneCountInString(t.S)
			y := math.Round(t.Y)
			var found *row
			for _, rw := range rows {
				if math.Abs(rw.y-y) <= 2 {
					found = rw
					break
				}
			}
			if found == nil {
				found = &row{y: y}
				rows = append(rows, found)
			}
			found.pieces = append(found.pieces, t)
		}
		sort.SliceStable(rows, func(a, b int) bool { return rows[a].y > rows[b].y })
		for _, rw := range rows {
			sort.SliceStable(rw.pieces, func(a, b int) bool { return rw.pieces[a].X < rw.pieces[b].X })
			end := math.Inf(-1)
			for _, t := range rw.pieces {
				// The reader gives no glyph widths for many fonts (W is 0); then only the PDF's own space characters count.
				if t.W > 0 && end != math.Inf(-1) && t.X-end > t.FontSize*0.15 && !strings.HasPrefix(t.S, " ") {
					out.WriteByte(' ')
				}
				out.WriteString(t.S)
				end = t.X + t.W
			}
			out.WriteByte('\n')
		}
		out.WriteByte('\n')
	}
	names := make([]string, 0, len(fonts))
	for f := range fonts {
		names = append(names, f)
	}
	slices.Sort(names)
	var smallest *float64
	for size, n := range charsBySize { // the smallest size used for at least 200 characters
		if n >= 200 && size > 0 && (smallest == nil || size < *smallest) {
			s := size
			smallest = &s
		}
	}
	return out.String(), &cvLayout{r.NumPage(), names, smallest}, nil
}

// fontFamily turns "ABCDEF+Calibri-Bold" and "Calibri,Italic" into "Calibri".
func fontFamily(name string) string {
	if i := strings.Index(name, "+"); i >= 0 {
		name = name[i+1:]
	}
	cut := len(name)
	for _, c := range []string{"-", ","} {
		if at := strings.Index(name, c); at >= 1 {
			cut = min(cut, at)
		}
	}
	name = name[:cut]
	for _, suffix := range []string{"MT", "PS", "Bold", "Italic", "Regular"} {
		if strings.HasSuffix(name, suffix) && len(name) > len(suffix) {
			name = name[:len(name)-len(suffix)]
		}
	}
	return name
}

// ---------------------------------------------------------------- extraction

var (
	cvLanguages = []string{"English", "Danish", "Swedish", "Norwegian", "German", "French", "Spanish", "Italian", "Portuguese",
		"Dutch", "Finnish", "Icelandic", "Polish", "Russian", "Ukrainian", "Armenian", "Georgian", "Turkish", "Arabic", "Persian",
		"Hindi", "Urdu", "Chinese", "Mandarin", "Japanese", "Korean", "Greek", "Romanian", "Hungarian", "Czech"}
	roleWords = regexp.MustCompile(`(?i)\b(engineer|developer|architect|programmer|manager|designer|analyst|consultant|scientist|lead|specialist|` +
		`administrator|owner|director|officer|tester|devops|sre|accountant|nurse|teacher)\b`)
	yearsRE         = regexp.MustCompile(`(?i)(\d{1,2})\+?\s?(?:years|yrs)`)
	yearOrNow       = regexp.MustCompile(`(?i)\b(?:19|20)\d{2}\b|\b(?:present|now|today|current)\b`)
	rangeSeparators = []string{"-", "–", "—", "to"}
	summaryHeading  = regexp.MustCompile(`(?i)^(?:summary|profile|professional summary|about me|about|objective):?$`)
	contactRE       = regexp.MustCompile(`@|https?://|www\.|\d[\d ()-]{6,}`)
	anyLineBreak    = regexp.MustCompile(`\r\n|[\n\x0B\f\r\x{85}\x{2028}\x{2029}]`)
	spacesRE        = regexp.MustCompile(`\s+`)
	cvLanguageRE    = func() map[string]*regexp.Regexp {
		m := map[string]*regexp.Regexp{}
		for _, l := range cvLanguages {
			m[l] = regexp.MustCompile(`\b` + l + `\b`)
		}
		return m
	}()
)

// splitLines is Java's text.split("\\R"): trailing empty lines are dropped.
func splitLines(text string) []string {
	lines := anyLineBreak.Split(text, -1)
	for len(lines) > 1 && lines[len(lines)-1] == "" {
		lines = lines[:len(lines)-1]
	}
	return lines
}

type draft struct {
	headline, summary *string
	skills            []string
	years             *int
	languages         []string
}

func extract(text string) draft {
	return draft{headline(text), summary(text), findSkills(text), years(text), languages(text)}
}

// headline is the first short line near the top that names a role, such as "Senior Backend Engineer".
func headline(text string) *string {
	lines := splitLines(text)
	for i := 0; i < min(len(lines), 15); i++ {
		line := strings.TrimSpace(lines[i])
		if line == "" || jlen(line) > 90 || contactRE.MatchString(line) {
			continue
		}
		if roleWords.MatchString(line) {
			v := strings.TrimSpace(spacesRE.ReplaceAllString(regexp.MustCompile(`[|•·]+`).ReplaceAllString(line, " "), " "))
			return &v
		}
	}
	return nil
}

// summary is the paragraph under a "Summary" or "Profile" heading, cut to 400 characters.
func summary(text string) *string {
	lines := splitLines(text)
	for i, l := range lines {
		if summaryHeading.MatchString(strings.TrimSpace(l)) {
			if r := paragraphAfter(lines, i+1); r != "" {
				if jlen(r) > 400 {
					r = javaSubstring(r, 0, 397) + "…"
				}
				return &r
			}
		}
	}
	return nil
}

func paragraphAfter(lines []string, start int) string {
	var p strings.Builder
	for j := start; j < len(lines) && jlen(p.String()) < 400; j++ {
		line := strings.TrimSpace(lines[j])
		heading := jlen(line) < 40 && line == strings.ToUpper(line)
		if (line == "" || heading) && p.Len() > 0 {
			break
		}
		if line != "" {
			if p.Len() > 0 {
				p.WriteByte(' ')
			}
			p.WriteString(line)
		}
	}
	return strings.TrimSpace(p.String())
}

// years: the largest "N years" the CV states, otherwise the span from the earliest year in a date range to now.
func years(text string) *int {
	stated := 0
	for _, m := range yearsRE.FindAllStringSubmatch(text, -1) {
		if v, _ := strconv.Atoi(m[1]); v <= 50 {
			stated = max(stated, v)
		}
	}
	if stated > 0 {
		return &stated
	}
	now := time.Now().UTC().Year()
	earliest := math.MaxInt
	previous, previousEnd := "", 0
	for _, loc := range yearOrNow.FindAllStringIndex(text, -1) {
		if previous != "" && isDigits(previous) &&
			slices.Contains(rangeSeparators, strings.ToLower(strings.TrimSpace(text[previousEnd:loc[0]]))) {
			if start, _ := strconv.Atoi(previous); start >= 1970 && start <= now {
				earliest = min(earliest, start)
			}
		}
		previous, previousEnd = text[loc[0]:loc[1]], loc[1]
	}
	if earliest == math.MaxInt {
		return nil
	}
	v := now - earliest
	return &v
}

func isDigits(s string) bool {
	for _, r := range s {
		if !unicode.IsDigit(r) {
			return false
		}
	}
	return true
}

func languages(text string) []string {
	out := []string{}
	for _, l := range cvLanguages {
		if cvLanguageRE[l].MatchString(text) {
			out = append(out, l)
		}
	}
	return out
}
