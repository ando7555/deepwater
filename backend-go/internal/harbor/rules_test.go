package harbor

import (
	"slices"
	"strings"
	"testing"
	"time"
)

// Ported from the Java HarborRulesTest and JobCategoriesTest, with the same inputs and expected answers.

const cvText = `Ana Example
ana@example.test | +45 12 34 56 78 | linkedin.com/in/ana
Senior Backend Engineer

SUMMARY
Backend engineer with 8 years of experience building payment systems in Java and Spring Boot.
I like event-driven design with Kafka and clean REST APIs.

EXPERIENCE
Nordic Pay, Copenhagen — Backend Engineer, 2019 – present
Built services with Java 21, Spring Boot, PostgreSQL, Docker and Kubernetes on Azure.
Shop Co, Yerevan — Java Developer, 2016 – 2019

SKILLS
Java, Spring, Kafka, PostgreSQL, Docker, Kubernetes, GraphQL, JUnit, Git, Agile

LANGUAGES
Armenian (native), English (fluent), Danish (A2)
`

func TestCVBecomesADraftProfile(t *testing.T) {
	d := extract(cvText)
	if deref(d.headline) != "Senior Backend Engineer" {
		t.Errorf("headline = %q", deref(d.headline))
	}
	if s := deref(d.summary); !strings.HasPrefix(s, "Backend engineer with 8 years") || !strings.Contains(s, "Kafka and clean REST APIs.") {
		t.Errorf("summary = %q", s)
	}
	if d.years == nil || *d.years != 8 {
		t.Errorf("years = %v", d.years)
	}
	for _, s := range []string{"Java", "Spring", "Kafka", "PostgreSQL", "Docker", "Kubernetes", "GraphQL", "JUnit", "Git", "Agile", "Azure", "REST"} {
		if !slices.Contains(d.skills, s) {
			t.Errorf("skills %q miss %s", d.skills, s)
		}
	}
	for _, s := range []string{"JavaScript", "Go"} {
		if slices.Contains(d.skills, s) {
			t.Errorf("skills %q should not contain %s", d.skills, s)
		}
	}
	if !slices.Equal(d.languages, []string{"English", "Danish", "Armenian"}) {
		t.Errorf("languages = %q", d.languages)
	}
}

func TestYearsComeFromDateRanges(t *testing.T) {
	now := time.Now().Year()
	if y := years("Developer, 2015 - 2018\nLead, 2018 – present"); y == nil || *y != now-2015 {
		t.Errorf("got %v", y)
	}
	if y := years("No dates here"); y != nil {
		t.Errorf("got %v", *y)
	}
	if y := years("Analyst 2012–2014, Lead 2014 to now"); y == nil || *y != now-2012 {
		t.Errorf("got %v", y)
	}
}

func TestSkillsRespectWordEdges(t *testing.T) {
	cases := []struct {
		text string
		want []string
	}{
		{"JavaScript and TypeScript", []string{"JavaScript", "TypeScript"}},
		{"C# and .NET, some C++", []string{"C#", ".NET", "C++"}},
		{"I excel at the rest of the work", nil},
	}
	for _, c := range cases {
		if got := findSkills(c.text); !slices.Equal(got, c.want) && !(len(got) == 0 && len(c.want) == 0) {
			t.Errorf("findSkills(%q) = %q, want %q", c.text, got, c.want)
		}
	}
	if !mentionsSkill("We use Golang", "go") || !mentionsSkill("Experience with Camunda", "Camunda") {
		t.Error("mentionsSkill")
	}
	if got := normaliseSkills([]string{" spring boot", "Spring", "k8s", ""}); !slices.Equal(got, []string{"Spring", "Kubernetes"}) {
		t.Errorf("normalise = %q", got)
	}
}

func TestPostingsSayWhetherTheySponsorVisas(t *testing.T) {
	yes := true
	cases := []struct {
		text string
		flag *bool
		want string
	}{
		{"We offer relocation and visa sponsorship.", nil, "OFFERED"},
		{"No visa sponsorship is available.", nil, "NOT_OFFERED"},
		{"You must have the right to work in Ireland.", nil, "NOT_OFFERED"},
		{"Great team, nice office.", nil, "UNKNOWN"},
		{"Great team.", &yes, "OFFERED"},
	}
	for _, c := range cases {
		if got := visaSignal(c.text, c.flag); got != c.want {
			t.Errorf("visaSignal(%q) = %s, want %s", c.text, got, c.want)
		}
	}
}

func TestWorkPermitNeedFollowsTheFreeMovementArea(t *testing.T) {
	cases := []struct{ citizen, country, want string }{
		{"OTHER", "DK", "NEEDED"}, {"OTHER", "CH", "NEEDED"}, {"EU_EEA", "NO", "NOT_NEEDED"},
		{"SWISS", "SE", "NOT_NEEDED"}, {"EU_EEA", "US", "CHECK"}, {"UNKNOWN", "DK", "CHECK"},
	}
	for _, c := range cases {
		if got := permitNeed(c.citizen, c.country); got != c.want {
			t.Errorf("permitNeed(%s, %s) = %s, want %s", c.citizen, c.country, got, c.want)
		}
	}
}

func TestMatchScoreExplainsItself(t *testing.T) {
	headline, years := "Senior Backend Engineer", 8
	p := &TalentProfile{Headline: &headline, Skills: []string{"Java", "Spring", "Kafka", "PostgreSQL", "Docker"}, YearsExperience: &years,
		Languages: []string{}, Citizenship: "OTHER", TargetCountries: []string{"DK", "CH"}, RemotePreference: "ANY"}
	dk, cph := "DK", "Copenhagen"
	j := &Job{ID: "j1", Source: "SAMPLE", Title: "Backend Engineer (Java)", Company: "Co", CountryCode: &dk, Location: &cph,
		VisaSignal: "OFFERED", Description: "Java and Spring Boot with Kafka. Kotlin is a plus.", Tags: []string{"Java", "Kotlin"}}
	m := matchJob(p, j)
	if !slices.Equal(m.MatchedSkills, []string{"Java", "Spring", "Kafka"}) || !slices.Equal(m.MissingSkills, []string{"Kotlin"}) {
		t.Errorf("skills = %q / %q", m.MatchedSkills, m.MissingSkills)
	}
	// 3 of 5 skills = 36, title shares "backend engineer" = 19, target country = 15
	if m.Score != 70 || m.WorkPermit != "NEEDED" {
		t.Errorf("score = %d, permit = %s", m.Score, m.WorkPermit)
	}
	for _, r := range []string{"Mentions 3 of your skills: Java, Spring, Kafka.", `Title shares "backend engineer" with your headline.`,
		"In Denmark, one of your target countries."} {
		if !slices.Contains(m.Reasons, r) {
			t.Errorf("reasons %q miss %q", m.Reasons, r)
		}
	}
	us, boston := "US", "Boston"
	nurse := &Job{ID: "j2", Source: "SAMPLE", Title: "Nurse", Company: "Clinic", CountryCode: &us, Location: &boston,
		VisaSignal: "UNKNOWN", Description: "Care for patients.", Tags: []string{}}
	if s := matchJob(p, nurse).Score; s != 0 {
		t.Errorf("unrelated score = %d", s)
	}
}

func TestArbeitnowPagesBecomePostings(t *testing.T) {
	jobs, err := parseArbeitnow([]byte(`{"data":[
	  {"slug":"java-dev-berlin-1","company_name":"Acme GmbH","title":"Java Developer (m/w/d)",
	   "description":"<p>Java &amp; Spring.</p><p>We offer visa sponsorship.</p>","remote":false,
	   "url":"https://www.arbeitnow.com/jobs/acme/java-dev-berlin-1","tags":["Java","Spring"],"job_types":["full time"],
	   "location":"Berlin","created_at":1761955200},
	  {"slug":"bad","title":"No link","url":"javascript:alert(1)"}
	],"links":{},"meta":{}}`))
	if err != nil || len(jobs) != 1 {
		t.Fatalf("jobs = %d, %v", len(jobs), err)
	}
	j := jobs[0]
	if j.ID != "arbeitnow-java-dev-berlin-1" || deref(j.CountryCode) != "DE" || j.VisaSignal != "OFFERED" ||
		j.Description != "Java & Spring.\nWe offer visa sponsorship." || !slices.Equal(j.Tags, []string{"Java", "Spring"}) || j.PostedAt == nil {
		t.Errorf("job = %+v", j)
	}
}

func TestLocationsArePlacedInCountries(t *testing.T) {
	for loc, want := range map[string]string{"Zürich, Switzerland": "CH", "Remote (Europe)": "", "København K": "DK"} {
		if got := fromLocation(loc); got != want {
			t.Errorf("fromLocation(%q) = %q, want %q", loc, got, want)
		}
	}
}

func job(title string, tags ...string) *Job {
	dk := "DK"
	return &Job{ID: "x", Source: "SAMPLE", Title: title, Company: "Co (sample)", CountryCode: &dk, VisaSignal: "UNKNOWN", Tags: tags}
}

func TestTitlesAndTagsDecideTheJobFamily(t *testing.T) {
	cases := []struct {
		j    *Job
		want string
	}{
		{job("Senior Backend Engineer (Java, Spring Boot)"), "BACKEND"},
		{job("Full-stack Developer (React, Java)"), "FRONTEND"},
		{job("Platform Engineer (Kubernetes, Terraform)"), "CLOUD_DEVOPS"},
		{job("Site Reliability Engineer"), "CLOUD_DEVOPS"},
		{job("Machine Learning Engineer"), "DATA_AI"},
		{job("AI Engineer (LLM applications)"), "DATA_AI"},
		{job("Product Owner, Mobile Banking"), "PRODUCT_LEAD"},
		{job("Engineering Manager", "Java"), "PRODUCT_LEAD"},
		{job("Consultant", "Python", "Spark"), "BACKEND"},
		{job("Consultant", "Kubernetes"), "CLOUD_DEVOPS"},
		{job("Shop assistant"), "OTHER"},
	}
	for _, c := range cases {
		if got := category(c.j); got != c.want {
			t.Errorf("category(%q) = %s, want %s", c.j.Title, got, c.want)
		}
	}
	labels := categoryLabels()
	if len(labels) != 6 || labels[5] != (pair{"OTHER", "Other roles"}) {
		t.Errorf("labels = %v", labels)
	}
}

func TestPostingTextSaysHowMuchTheLocalLanguageMatters(t *testing.T) {
	cases := []struct{ text, need, lang string }{
		{"English is our working language; Danish is a plus but not required.", "PLUS", "Danish"},
		{"Danish at a professional level is required for stakeholder work.", "REQUIRED", "Danish"},
		{"German at B2 level or better.", "REQUIRED", "German"},
		{"Norwegian is not required.", "ENGLISH_OK", ""},
		{"English-speaking team.", "ENGLISH_OK", ""},
		{"Build learning tools used by Danish schools.", "NOT_STATED", ""},
		{"", "NOT_STATED", ""},
	}
	for _, c := range cases {
		got := languageNeedOf(c.text)
		if got.need != c.need || deref(got.language) != c.lang {
			t.Errorf("languageNeedOf(%q) = %s/%s, want %s/%s", c.text, got.need, deref(got.language), c.need, c.lang)
		}
	}
}
