// Package harbor is Harbor, the job portal: CV to talent profile, matched jobs, visa filters, an application tracker
// and the "Move to Denmark" plan (Java: com.deepwater.harbor).
package harbor

import (
	"regexp"
	"slices"
	"strings"
)

type pair struct{ k, v string }

// countryList keeps the Java LinkedHashMap order: the order decides which name wins in fromLocation.
var countryList = []pair{{"DK", "Denmark"}, {"SE", "Sweden"}, {"NO", "Norway"}, {"CH", "Switzerland"}, {"FI", "Finland"},
	{"IS", "Iceland"}, {"DE", "Germany"}, {"NL", "Netherlands"}, {"BE", "Belgium"}, {"AT", "Austria"},
	{"FR", "France"}, {"IE", "Ireland"}, {"ES", "Spain"}, {"PT", "Portugal"}, {"IT", "Italy"}, {"PL", "Poland"},
	{"CZ", "Czechia"}, {"EE", "Estonia"}, {"LU", "Luxembourg"}, {"GB", "United Kingdom"}, {"US", "United States"},
	{"CA", "Canada"}, {"AU", "Australia"}, {"AE", "United Arab Emirates"}, {"SG", "Singapore"}, {"AM", "Armenia"}}

var cityList = []pair{{"copenhagen", "DK"}, {"københavn", "DK"}, {"aarhus", "DK"}, {"odense", "DK"}, {"aalborg", "DK"},
	{"stockholm", "SE"}, {"gothenburg", "SE"}, {"göteborg", "SE"}, {"malmö", "SE"}, {"malmo", "SE"},
	{"oslo", "NO"}, {"bergen", "NO"}, {"trondheim", "NO"}, {"zurich", "CH"}, {"zürich", "CH"}, {"geneva", "CH"},
	{"basel", "CH"}, {"bern", "CH"}, {"lausanne", "CH"}, {"helsinki", "FI"}, {"berlin", "DE"}, {"munich", "DE"},
	{"münchen", "DE"}, {"hamburg", "DE"}, {"frankfurt", "DE"}, {"cologne", "DE"}, {"köln", "DE"}, {"stuttgart", "DE"},
	{"düsseldorf", "DE"}, {"leipzig", "DE"}, {"amsterdam", "NL"}, {"rotterdam", "NL"}, {"vienna", "AT"}, {"wien", "AT"},
	{"paris", "FR"}, {"dublin", "IE"}, {"madrid", "ES"}, {"barcelona", "ES"}, {"lisbon", "PT"}, {"warsaw", "PL"},
	{"prague", "CZ"}, {"tallinn", "EE"}, {"london", "GB"}, {"yerevan", "AM"}}

var countryNames = func() map[string]string {
	m := map[string]string{}
	for _, p := range countryList {
		m[p.k] = p.v
	}
	return m
}()

// orderedMap is a JSON object that keeps its key order (Java LinkedHashMap / TreeMap).
type orderedMap []pair

func (o orderedMap) MarshalJSON() ([]byte, error) {
	var b strings.Builder
	b.WriteByte('{')
	for i, p := range o {
		if i > 0 {
			b.WriteByte(',')
		}
		b.WriteString(quote(p.k) + ":" + quote(p.v))
	}
	b.WriteByte('}')
	return []byte(b.String()), nil
}

// fromLocation is the country a free-text location names, or "" when it cannot be told.
func fromLocation(location string) string {
	if strings.TrimSpace(location) == "" {
		return ""
	}
	lower := strings.ToLower(location)
	for _, p := range countryList {
		if strings.Contains(lower, strings.ToLower(p.v)) {
			return p.k
		}
	}
	if strings.Contains(lower, "deutschland") {
		return "DE"
	}
	if strings.Contains(lower, "schweiz") || strings.Contains(lower, "suisse") {
		return "CH"
	}
	for _, p := range cityList {
		if strings.Contains(lower, p.k) {
			return p.v
		}
	}
	return ""
}

// countryName is the display name, the code itself when unknown, and nil for no code.
func countryName(code string) *string {
	if code == "" {
		return nil
	}
	if n, ok := countryNames[code]; ok {
		return &n
	}
	return &code
}

// ---------------------------------------------------------------- work permits

var euEEA = []string{"AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI", "FR", "DE", "GR", "HU", "IE",
	"IT", "LV", "LT", "LU", "MT", "NL", "PL", "PT", "RO", "SK", "SI", "ES", "SE", "IS", "LI", "NO"}

// CountryGuide is the work-permit summary for one country, with the official immigration site.
type CountryGuide struct {
	Code         string `json:"code"`
	Name         string `json:"name"`
	NonEURoute   string `json:"nonEuRoute"`
	OfficialSite string `json:"officialSite"`
	OfficialURL  string `json:"officialUrl"`
}

var permitGuides = []CountryGuide{
	{"DK", "Denmark", "Citizens outside the EU/EEA and Switzerland need a residence and work permit before they start work. " +
		"Common routes are tied to a job offer, such as the Pay Limit scheme and the Positive Lists.",
		"New to Denmark (SIRI)", "https://www.nyidanmark.dk/en-GB"},
	{"SE", "Sweden", "Citizens outside the EU/EEA and Switzerland need a work permit, usually applied for before travelling, " +
		"based on a job offer whose pay and terms meet Swedish requirements.",
		"Swedish Migration Agency", "https://www.migrationsverket.se/English/Private-individuals/Working-in-Sweden.html"},
	{"NO", "Norway", "Citizens outside the EU/EEA and Switzerland need a residence permit for work, most often as a skilled worker " +
		"with a job offer.",
		"Norwegian Directorate of Immigration (UDI)", "https://www.udi.no/en/want-to-apply/work-immigration/"},
	{"CH", "Switzerland", "Citizens outside the EU/EFTA can be hired only in limited numbers, mostly for highly qualified roles, and the " +
		"employer usually has to show no suitable Swiss or EU/EFTA candidate was found. The employer applies.",
		"State Secretariat for Migration (SEM)", "https://www.sem.admin.ch/sem/en/home/themen/arbeit.html"},
}

var citizenships = []string{"EU_EEA", "SWISS", "OTHER", "UNKNOWN"}

func citizenship(v string) string {
	if slices.Contains(citizenships, v) {
		return v
	}
	return "UNKNOWN"
}

// permitNeed is NOT_NEEDED, NEEDED or CHECK.
func permitNeed(citizen, country string) string {
	c := citizenship(citizen)
	if country == "" || c == "UNKNOWN" {
		return "CHECK"
	}
	if !slices.Contains(euEEA, country) && country != "CH" {
		return "CHECK"
	}
	if c == "OTHER" {
		return "NEEDED"
	}
	return "NOT_NEEDED"
}

// ---------------------------------------------------------------- visa signals

func patterns(exprs ...string) []*regexp.Regexp {
	out := make([]*regexp.Regexp, len(exprs))
	for i, e := range exprs {
		out[i] = regexp.MustCompile("(?i)" + e)
	}
	return out
}

var (
	visaNotOffered = patterns("no visa sponsorship",
		"not (?:able to |in a position to )?(?:offer |provide )?(?:visa )?sponsor",
		"(?:unable to|cannot|can't|can not) sponsor",
		"without (?:visa )?sponsorship",
		"must (?:already )?(?:have|hold) (?:a |the )?(?:valid )?(?:right|permit) to work",
		"eu work permit required",
		"(?:valid|existing) (?:eu )?work permit")
	visaOffered = patterns("visa sponsorship", "recogni[sz]ed sponsor", "sponsor (?:your |a |the )?(?:work )?visa", "we sponsor",
		"visa support", "relocation (?:and|&) visa", "help with (?:your )?(?:visa|work permit)", "work permit support",
		"support (?:with |for )?(?:your )?work permit")
)

// visaSignal reads NOT_OFFERED, OFFERED or UNKNOWN from a posting. A refusal wins over everything.
func visaSignal(text string, sourceFlag *bool) string {
	mentions := func(list []*regexp.Regexp) bool {
		return slices.ContainsFunc(list, func(p *regexp.Regexp) bool { return p.MatchString(text) })
	}
	if mentions(visaNotOffered) {
		return "NOT_OFFERED"
	}
	if (sourceFlag != nil && *sourceFlag) || mentions(visaOffered) {
		return "OFFERED"
	}
	return "UNKNOWN"
}
