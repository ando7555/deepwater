package harbor

import (
	"math"
	"regexp"
	"strconv"
	"strings"
	"unicode"
)

// CVCheck is the CV formatting check: one line per rule, and a 0-100 score.
type CVCheck struct {
	Score int      `json:"score"`
	Items []CVItem `json:"items"`
}

type CVItem struct {
	ID     string `json:"id"`
	Status string `json:"status"`
	Title  string `json:"title"`
	Detail string `json:"detail"`
}

const (
	pass = "PASS"
	warn = "WARN"
	fail = "FAIL"
)

var (
	phoneRE       = regexp.MustCompile(`\+?\d[\d ()-]{7,}`)
	profileLinkRE = regexp.MustCompile(`(?i)linkedin\.com/|github\.com/|https?://|www\.`)
	bulletRE      = regexp.MustCompile(`^[•▪●◦‣∙○■□➢➤►✓\x{F0B7}\x{F0A7}*–-]\s?\S`)
	resultsRE     = []*regexp.Regexp{regexp.MustCompile(`\d\s?%`), regexp.MustCompile(`[€$£]\s?\d`),
		regexp.MustCompile(`(?i)\b\d+(?:[.,]\d+)?\s?[kmx]\b`)}
	countedRE     = regexp.MustCompile(`(?i)\b\d+\+?\s([a-z]+)`)
	countedThings = map[string]bool{"users": true, "customers": true, "clients": true, "people": true, "engineers": true,
		"developers": true, "services": true, "teams": true, "countries": true, "projects": true, "requests": true,
		"transactions": true, "ms": true, "hours": true, "days": true}
	firstPersonRE = regexp.MustCompile(`\b(?:I|me|my)\b`)
	statedYearsRE = regexp.MustCompile(`(?i)\d{1,2}\+?\s?(?:years|yrs)`)
	cvSections    = [][2]string{{"Experience", "experience|work history|employment|career"},
		{"Education", "education|degree|university|studies"}, {"Skills", "skills|technologies|tech stack|competencies"}}
)

func checkCV(text string, layout *cvLayout) CVCheck {
	lines := splitLines(text)
	words := len(strings.Fields(text))
	var items []CVItem
	add := func(id, status, title, detail string) { items = append(items, CVItem{id, status, title, detail}) }
	either := func(ok bool, id, title, yes, noStatus, no string) {
		if ok {
			add(id, pass, title, yes)
		} else {
			add(id, noStatus, title, no)
		}
	}
	if layout != nil {
		add("readable", pass, "Text can be read by machines", "Applicant tracking systems can read the words in this PDF.")
		items = append(items, pagesItem(layout.pages))
	}
	items = append(items, lengthItem(words))
	either(hasEmail(text), "email", "Email address", "Found an email address.", fail,
		"Add an email address at the top so recruiters can reach you.")
	either(phoneRE.MatchString(text), "phone", "Phone number", "Found a phone number.", warn,
		"Add a phone number with the country code, for example +45 12 34 56 78.")
	either(profileLinkRE.MatchString(text), "links", "Profile link", "Found a LinkedIn, GitHub or portfolio link.", warn,
		"Add a LinkedIn or portfolio link; recruiters often check it.")
	items = append(items, sectionsItem(lines))
	either(headline(text) != nil, "headline", "Role headline", "The top of the CV says what role you do.", warn,
		"Put your role under your name, for example \"Senior Backend Engineer\".")
	either(years(statedYearsRE.ReplaceAllString(text, "")) != nil, "dates", "Dated roles", "Roles have start and end years.", warn,
		"Give every role a start and end, for example \"2019 – present\".")
	items = append(items, bulletsItem(lines), paragraphsItem(lines), resultsItem(text), voiceItem(text, words))
	if layout != nil {
		items = append(items, fontsItem(layout.fonts))
		if layout.smallest != nil {
			items = append(items, fontSizeItem(*layout.smallest))
		}
	}
	return CVCheck{score(items), items}
}

func pagesItem(pages int) CVItem {
	switch {
	case pages <= 2:
		unit := " pages."
		if pages == 1 {
			unit = " page."
		}
		return CVItem{"pages", pass, "Length in pages", strconv.Itoa(pages) + unit}
	case pages == 3:
		return CVItem{"pages", warn, "Length in pages", "3 pages. Most recruiters expect 1–2; cut older roles to one line each."}
	}
	return CVItem{"pages", fail, "Length in pages", strconv.Itoa(pages) + " pages. Shorten to 2 pages: keep the last 10 years in detail."}
}

func lengthItem(words int) CVItem {
	status, advice := pass, ""
	switch {
	case words < 150:
		status, advice = fail, " Too little to judge your experience; describe each role."
	case words < 250:
		status, advice = warn, " Add what you achieved in each role."
	case words > 1300:
		status, advice = warn, " Long CVs get skimmed; aim for 400–900."
	}
	return CVItem{"words", status, "Amount of content", strconv.Itoa(words) + " words." + advice}
}

func sectionsItem(lines []string) CVItem {
	var missing []string
	for _, s := range cvSections {
		keyword := regexp.MustCompile(`(?i)\b(?:` + s[1] + `)\b`)
		found := false
		for _, l := range lines {
			if h := headingText(l); h != "" && keyword.MatchString(h) {
				found = true
				break
			}
		}
		if !found {
			missing = append(missing, s[0])
		}
	}
	if len(missing) == 0 {
		return CVItem{"sections", pass, "Standard sections", "Has Experience, Education and Skills headings."}
	}
	status := warn
	if len(missing) > 1 {
		status = fail
	}
	return CVItem{"sections", status, "Standard sections", "Add clear headings for: " + strings.Join(missing, ", ") + ". Tracking systems look for them."}
}

func bulletsItem(lines []string) CVItem {
	n := 0
	for _, l := range lines {
		if bulletRE.MatchString(strings.TrimSpace(l)) {
			n++
		}
	}
	if n >= 4 {
		return CVItem{"bullets", pass, "Bullet points", strconv.Itoa(n) + " bullet points make your roles easy to scan."}
	}
	return CVItem{"bullets", warn, "Bullet points", "Describe each role in 3–5 short bullet points instead of paragraphs."}
}

func paragraphsItem(lines []string) CVItem {
	long, run := 0, 0
	for _, raw := range lines {
		line := strings.TrimSpace(raw)
		if line == "" || bulletRE.MatchString(line) {
			if run > 70 {
				long++
			}
			run = 0
		} else {
			run += len(strings.Fields(line))
		}
	}
	if run > 70 {
		long++
	}
	switch long {
	case 0:
		return CVItem{"paragraphs", pass, "Short blocks of text", "No paragraph is longer than 70 words."}
	case 1:
		return CVItem{"paragraphs", warn, "Short blocks of text", "1 paragraph is over 70 words. Split it into bullet points."}
	}
	return CVItem{"paragraphs", warn, "Short blocks of text", strconv.Itoa(long) + " paragraphs are over 70 words. Split them into bullet points."}
}

func resultsItem(text string) CVItem {
	n := 0
	for _, p := range resultsRE {
		n += len(p.FindAllStringIndex(text, -1))
	}
	for _, m := range countedRE.FindAllStringSubmatch(text, -1) {
		if countedThings[strings.ToLower(m[1])] {
			n++
		}
	}
	if n >= 2 {
		return CVItem{"results", pass, "Measurable results", strconv.Itoa(n) + " numbers show the size of your impact."}
	}
	return CVItem{"results", warn, "Measurable results",
		"Add numbers to your achievements, for example \"cut response time by 40%\" or \"served 2 million users\"."}
}

func voiceItem(text string, words int) CVItem {
	n := len(firstPersonRE.FindAllStringIndex(text, -1))
	if n <= max(5, words/100) {
		return CVItem{"voice", pass, "Concise wording", "Written in short phrases."}
	}
	return CVItem{"voice", warn, "Concise wording", "\"I\", \"me\" or \"my\" appears " + strconv.Itoa(n) +
		" times. Start lines with a verb instead: \"Built…\", \"Led…\"."}
}

func fontsItem(families []string) CVItem {
	n := len(families)
	names := strings.Join(families[:min(5, n)], ", ")
	switch {
	case n <= 2:
		listed := "."
		if n > 0 {
			listed = ": " + names + "."
		}
		unit := " font families"
		if n == 1 {
			unit = " font family"
		}
		return CVItem{"fonts", pass, "Fonts", strconv.Itoa(n) + unit + listed}
	case n == 3:
		return CVItem{"fonts", warn, "Fonts", "3 font families (" + names + "). Use one or two for a calmer look."}
	}
	return CVItem{"fonts", fail, "Fonts", strconv.Itoa(n) + " font families (" + names + "). Use one or two fonts throughout."}
}

func fontSizeItem(size float64) CVItem {
	shown := strconv.FormatFloat(size, 'f', -1, 64) + " pt"
	if size >= 9.5 {
		return CVItem{"fontsize", pass, "Text size", "Body text is at least " + shown + "."}
	}
	return CVItem{"fontsize", warn, "Text size", "Some body text is " + shown + ". Use 10–12 pt so it reads well on screen and paper."}
}

// score: PASS counts fully, WARN half, FAIL nothing.
func score(items []CVItem) int {
	if len(items) == 0 {
		return 0
	}
	points := 0.0
	for _, i := range items {
		switch i.Status {
		case pass:
			points++
		case warn:
			points += 0.5
		}
	}
	return int(math.Floor(100*points/float64(len(items)) + 0.5))
}

var emailSplit = regexp.MustCompile(`[\s|,;<>()\[\]]+`)

// hasEmail looks for text before one "@" and a dot inside the part after it, without a regex for the address.
func hasEmail(text string) bool {
	for _, token := range emailSplit.Split(text, -1) {
		word := strings.TrimSuffix(token, ".")
		at, dot := strings.Index(word, "@"), strings.LastIndex(word, ".")
		if at >= 1 && at == strings.LastIndex(word, "@") && dot > at+1 && dot < len(word)-1 {
			return true
		}
	}
	return false
}

// headingText is a short line that looks like a heading, lower-cased, or "".
func headingText(line string) string {
	clean := strings.TrimSpace(line)
	if strings.HasSuffix(clean, ":") {
		clean = strings.TrimSpace(clean[:len(clean)-1])
	}
	short := clean != "" && jlen(clean) <= 40 && len(strings.Fields(clean)) <= 4
	if !short || strings.IndexFunc(clean, unicode.IsDigit) >= 0 {
		return ""
	}
	return strings.ToLower(clean)
}
