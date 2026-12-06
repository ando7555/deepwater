package harbor

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"os"
	"regexp"
	"slices"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

// ---------------------------------------------------------------- companies.json

type Board struct {
	Type string `json:"type"`
	ID   string `json:"id"`
	Host string `json:"host"`
	Site string `json:"site"`
}

type Company struct {
	ID         string  `json:"id"`
	Name       string  `json:"name"`
	Domain     *string `json:"domain"`
	Home       string  `json:"home"`
	CareersURL string  `json:"careersUrl"`
	Board      *Board  `json:"board"`
}

func (c *Company) connected() bool { return c.Board != nil && c.Board.Type != "NONE" }

// Companies is CompanyRegistry: the employers Harbor follows.
type Companies struct{ list []Company }

func LoadCompanies(path string) (*Companies, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var list []Company
	return &Companies{list}, json.Unmarshal(raw, &list)
}

func (r *Companies) find(id string) *Company {
	for i := range r.list {
		if r.list[i].ID == id {
			return &r.list[i]
		}
	}
	return nil
}

// ---------------------------------------------------------------- HTML to text

var (
	htmlBreaks  = regexp.MustCompile(`(?i)<br\s*/?>|</p>|</li>|</h\d>`)
	htmlTags    = regexp.MustCompile(`<[^>]+>`)
	blanksRE    = regexp.MustCompile(`[ \t]+`)
	manyNewline = regexp.MustCompile(`\n{3,}`)
	entities    = strings.NewReplacer("&nbsp;", " ", "&amp;", "&", "&lt;", "<", "&gt;", ">", "&quot;", "\"", "&#39;", "'")
)

// plainText: postings arrive as HTML; Harbor shows and matches plain text only.
func plainText(html string) string {
	s := htmlTags.ReplaceAllString(htmlBreaks.ReplaceAllString(html, "\n"), " ")
	s = blanksRE.ReplaceAllString(entities.Replace(s), " ")
	lines := strings.Split(strings.ReplaceAll(strings.ReplaceAll(s, "\r\n", "\n"), "\r", "\n"), "\n")
	for i := range lines {
		lines[i] = strings.TrimSpace(lines[i])
	}
	return strings.TrimSpace(manyNewline.ReplaceAllString(strings.Join(lines, "\n"), "\n\n"))
}

// unescape: Greenhouse sends its HTML entity-escaped ("&lt;p&gt;").
var unescape = strings.NewReplacer("&lt;", "<", "&gt;", ">", "&quot;", "\"", "&#39;", "'", "&amp;", "&").Replace

// ---------------------------------------------------------------- Arbeitnow

// Refresh is the answer of a manual refresh.
type Refresh struct {
	Enabled         bool    `json:"enabled"`
	Updated         int     `json:"updated"`
	Message         string  `json:"message"`
	LastRefreshedAt *string `json:"lastRefreshedAt"`
}

// Arbeitnow is ArbeitnowJobSource: a free public job API, off unless HARBOR_ARBEITNOW_ENABLED is true.
type Arbeitnow struct {
	Enabled bool
	BaseURL string
	Catalog *Catalog
	HTTP    *http.Client
	mu      sync.Mutex
	last    *time.Time
}

func (a *Arbeitnow) lastRefresh() *string {
	if a.last == nil {
		return nil
	}
	s := instant(*a.last)
	return &s
}

func (a *Arbeitnow) Refresh(ctx context.Context) Refresh {
	a.mu.Lock() // one refresh at a time, like the synchronized Java method
	defer a.mu.Unlock()
	if !a.Enabled {
		return Refresh{false, 0, "Live postings are turned off on this server. Showing sample postings only.", a.lastRefresh()}
	}
	if a.last != nil && a.last.Add(10*time.Minute).After(time.Now()) {
		return Refresh{true, 0, "Live postings were refreshed less than ten minutes ago.", a.lastRefresh()}
	}
	saved := 0
	fail := func(err error) Refresh {
		slog.Warn("Arbeitnow refresh failed", "saved", saved, "error", err)
		now := time.Now()
		a.last = &now
		return Refresh{true, saved, "The live job source did not answer. " + strconv.Itoa(saved) + " postings were updated.", a.lastRefresh()}
	}
	for page := 1; page <= 3; page++ {
		body, err := get(ctx, a.HTTP, a.BaseURL+"?page="+strconv.Itoa(page))
		if err != nil {
			return fail(err)
		}
		jobs, err := parseArbeitnow(body)
		if err != nil {
			return fail(err)
		}
		if len(jobs) == 0 {
			break
		}
		for _, j := range jobs {
			if err := a.Catalog.Upsert(ctx, j); err != nil {
				return fail(err)
			}
			saved++
		}
	}
	now := time.Now()
	a.last = &now
	return Refresh{true, saved, strconv.Itoa(saved) + " live postings updated.", a.lastRefresh()}
}

func parseArbeitnow(body []byte) ([]*Job, error) {
	var root struct {
		Data []struct {
			Slug, Title, URL, Description, Location string
			CompanyName                             string `json:"company_name"`
			Remote                                  bool
			Tags                                    []string
			Visa                                    *bool `json:"visa_sponsorship"`
			CreatedAt                               int64 `json:"created_at"`
		}
	}
	if err := json.Unmarshal(body, &root); err != nil {
		return nil, err
	}
	var jobs []*Job
	for _, n := range root.Data {
		if strings.TrimSpace(n.Slug) == "" || strings.TrimSpace(n.Title) == "" || !strings.HasPrefix(n.URL, "https://") {
			continue
		}
		desc := plainText(n.Description)
		company := n.CompanyName
		if company == "" {
			company = "Unknown company"
		}
		j := &Job{ID: "arbeitnow-" + n.Slug, Source: "ARBEITNOW", Title: n.Title, Company: company, Location: &n.Location,
			Remote: n.Remote, VisaSignal: visaSignal(n.Title+"\n"+desc, n.Visa), Description: desc, Tags: orEmpty(n.Tags), URL: &n.URL}
		if c := fromLocation(n.Location); c != "" {
			j.CountryCode = &c
		}
		if n.CreatedAt > 0 {
			t := time.Unix(n.CreatedAt, 0).UTC()
			j.PostedAt = &t
		}
		jobs = append(jobs, j)
	}
	return jobs, nil
}

// ---------------------------------------------------------------- company job boards

var boardCountries = []string{"AT", "CH", "DE", "DK", "FI", "IS", "NL", "NO", "SE"} // sorted, like the Java stream

const (
	perCompany         = 60
	perCompanyDetailed = 30 // Workday and SmartRecruiters need one request per posting, so they get fewer
)

// CompanyStatus is how the last read of one employer's board went.
type CompanyStatus struct {
	Jobs      int
	CheckedAt time.Time
	Problem   *string
}

// CompanyJobs is CompanyJobSource: postings from employers' own public boards (Greenhouse, Lever, Ashby,
// SmartRecruiters, Workday), refreshed every six hours in a goroutine.
type CompanyJobs struct {
	Enabled  bool
	Registry *Companies
	Catalog  *Catalog
	HTTP     *http.Client
	running  atomic.Bool
	mu       sync.Mutex
	statuses map[string]CompanyStatus
	last     *time.Time
}

func (c *CompanyJobs) status(id string) (CompanyStatus, bool) {
	c.mu.Lock()
	defer c.mu.Unlock()
	s, ok := c.statuses[id]
	return s, ok
}

func (c *CompanyJobs) lastRefresh() *string {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.last == nil {
		return nil
	}
	s := instant(*c.last)
	return &s
}

// Schedule starts the background refresh: first after a minute, then every six hours, until ctx ends.
// Java used a ScheduledExecutorService on a virtual thread; Go uses a goroutine and a ticker.
func (c *CompanyJobs) Schedule(ctx context.Context) {
	if !c.Enabled {
		return
	}
	go func() {
		select {
		case <-ctx.Done():
			return
		case <-time.After(time.Minute):
		}
		ticker := time.NewTicker(6 * time.Hour)
		defer ticker.Stop()
		for {
			c.refreshAll(ctx)
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
			}
		}
	}()
}

// RequestRefresh starts a refresh in the background unless one runs or the last was under 30 minutes ago.
func (c *CompanyJobs) RequestRefresh() string {
	if !c.Enabled {
		return "Company job boards are turned off on this server."
	}
	if c.running.Load() {
		return "Harbor is already fetching the newest company postings."
	}
	c.mu.Lock()
	recent := c.last != nil && c.last.Add(30*time.Minute).After(time.Now())
	c.mu.Unlock()
	if recent {
		return "Company postings were refreshed less than 30 minutes ago."
	}
	go c.refreshAll(context.Background())
	return "Fetching the newest company postings. This takes a minute or two."
}

func (c *CompanyJobs) refreshAll(ctx context.Context) {
	if !c.running.CompareAndSwap(false, true) {
		return
	}
	defer c.running.Store(false)
	for i := range c.Registry.list {
		company := &c.Registry.list[i]
		if !company.connected() {
			continue
		}
		jobs, err := c.fetch(ctx, company)
		if err == nil {
			ids := make([]string, len(jobs))
			for k, j := range jobs {
				if err = c.Catalog.Upsert(ctx, j); err != nil {
					break
				}
				ids[k] = j.ID
			}
			if err == nil {
				err = c.Catalog.RemoveOthers(ctx, company.ID, ids)
			}
		}
		st := CompanyStatus{Jobs: len(jobs), CheckedAt: time.Now()}
		if err != nil {
			if ctx.Err() != nil {
				return
			}
			slog.Warn("Harbor could not read a job board", "company", company.Name, "error", err)
			problem := "The job board did not answer."
			st = CompanyStatus{c.Catalog.CountForCompany(ctx, company.ID), time.Now(), &problem}
		}
		c.mu.Lock()
		if c.statuses == nil {
			c.statuses = map[string]CompanyStatus{}
		}
		c.statuses[company.ID] = st
		c.mu.Unlock()
	}
	now := time.Now()
	c.mu.Lock()
	c.last = &now
	c.mu.Unlock()
}

func (c *CompanyJobs) fetch(ctx context.Context, company *Company) ([]*Job, error) {
	b := company.Board
	var jobs []*Job
	var err error
	switch b.Type {
	case "GREENHOUSE":
		var body []byte
		if body, err = get(ctx, c.HTTP, "https://boards-api.greenhouse.io/v1/boards/"+path(b.ID)+"/jobs?content=true"); err == nil {
			jobs, err = parseGreenhouse(company, body)
		}
	case "LEVER":
		var body []byte
		if body, err = get(ctx, c.HTTP, "https://api.lever.co/v0/postings/"+path(b.ID)+"?mode=json"); err == nil {
			jobs, err = parseLever(company, body)
		}
	case "ASHBY":
		var body []byte
		if body, err = get(ctx, c.HTTP, "https://api.ashbyhq.com/posting-api/job-board/"+path(b.ID)); err == nil {
			jobs, err = parseAshby(company, body)
		}
	case "SMARTRECRUITERS":
		jobs, err = c.smartRecruiters(ctx, company)
	case "WORKDAY":
		jobs, err = c.workday(ctx, company)
	}
	if err != nil {
		return nil, err
	}
	return newest(jobs, perCompany), nil
}

// node is a loosely typed JSON value with Jackson-like path().asString("") helpers.
type node map[string]any

func (n node) s(keys ...string) string {
	var v any = map[string]any(n)
	for _, k := range keys {
		m, ok := v.(map[string]any)
		if !ok {
			return ""
		}
		v = m[k]
	}
	switch t := v.(type) {
	case string:
		return t
	case float64:
		return strconv.FormatFloat(t, 'f', -1, 64)
	case bool:
		return strconv.FormatBool(t)
	}
	return ""
}

func (n node) b(key string) (bool, bool) {
	v, ok := n[key].(bool)
	return v, ok
}

func (n node) list(keys ...string) []node {
	var v any = map[string]any(n)
	for _, k := range keys {
		m, ok := v.(map[string]any)
		if !ok {
			return nil
		}
		v = m[k]
	}
	arr, _ := v.([]any)
	out := make([]node, 0, len(arr))
	for _, x := range arr {
		if m, ok := x.(map[string]any); ok {
			out = append(out, m)
		}
	}
	return out
}

func (n node) n(key string) node {
	m, _ := n[key].(map[string]any)
	return m
}

func parseObject(body []byte) (node, error) {
	var n map[string]any
	return n, json.Unmarshal(body, &n)
}

type posting struct {
	id, title, country, location string
	remote                       bool
	description                  string
	tags                         []string
	url                          string
	posted                       *time.Time
}

func parseGreenhouse(company *Company, body []byte) ([]*Job, error) {
	root, err := parseObject(body)
	if err != nil {
		return nil, err
	}
	var jobs []*Job
	for _, n := range root.list("jobs") {
		location := n.s("location", "name")
		country := fromLocation(location)
		if country == "" {
			for _, o := range n.list("offices") {
				if country = fromLocation(o.s("location")); country != "" {
					break
				}
			}
		}
		var tags []string
		for _, d := range n.list("departments") {
			tags = append(tags, d.s("name"))
		}
		published := n.s("first_published")
		if published == "" {
			published = n.s("updated_at")
		}
		jobs = add(jobs, company, posting{"gh-" + n.s("id"), n.s("title"), country, location,
			strings.Contains(strings.ToLower(location), "remote"), plainText(unescape(n.s("content"))), tags,
			n.s("absolute_url"), parseInstant(published)})
	}
	return jobs, nil
}

func parseLever(company *Company, body []byte) ([]*Job, error) {
	var list []map[string]any
	if err := json.Unmarshal(body, &list); err != nil {
		return nil, err
	}
	var jobs []*Job
	for _, raw := range list {
		n := node(raw)
		location := n.s("categories", "location")
		country := strings.ToUpper(n.s("country"))
		if len(country) != 2 {
			country = fromLocation(location)
		}
		var text strings.Builder
		text.WriteString(n.s("descriptionPlain"))
		for _, l := range n.list("lists") {
			text.WriteString("\n\n" + l.s("text") + "\n" + plainText(l.s("content")))
		}
		text.WriteString("\n\n" + n.s("additionalPlain"))
		var posted *time.Time
		if ms, ok := n["createdAt"].(float64); ok && ms > 0 {
			t := time.UnixMilli(int64(ms)).UTC()
			posted = &t
		}
		jobs = add(jobs, company, posting{"lever-" + n.s("id"), n.s("text"), country, location,
			strings.EqualFold(n.s("workplaceType"), "remote"), strings.TrimSpace(text.String()),
			[]string{n.s("categories", "team"), n.s("categories", "commitment")}, n.s("hostedUrl"), posted})
	}
	return jobs, nil
}

func parseAshby(company *Company, body []byte) ([]*Job, error) {
	root, err := parseObject(body)
	if err != nil {
		return nil, err
	}
	var jobs []*Job
	for _, n := range root.list("jobs") {
		if listed, ok := n.b("isListed"); ok && !listed {
			continue
		}
		location := n.s("location")
		country := fromLocation(n.s("address", "postalAddress", "addressCountry"))
		if country == "" {
			country = fromLocation(location)
		}
		if country == "" {
			for _, o := range n.list("secondaryLocations") {
				if country = fromLocation(o.s("location")); country != "" {
					break
				}
			}
		}
		remote, _ := n.b("isRemote")
		jobs = add(jobs, company, posting{"ashby-" + n.s("id"), n.s("title"), country, location,
			remote && strings.EqualFold(n.s("workplaceType"), "Remote"), n.s("descriptionPlain"),
			[]string{n.s("department"), n.s("employmentType")}, n.s("jobUrl"), parseInstant(n.s("publishedAt"))})
	}
	return jobs, nil
}

func (c *CompanyJobs) smartRecruiters(ctx context.Context, company *Company) ([]*Job, error) {
	base := "https://api.smartrecruiters.com/v1/companies/" + path(company.Board.ID) + "/postings"
	var listed []node
	for _, country := range boardCountries {
		body, err := get(ctx, c.HTTP, base+"?limit=100&country="+strings.ToLower(country))
		if err != nil {
			return nil, err
		}
		page, err := parseObject(body)
		if err != nil {
			return nil, err
		}
		listed = append(listed, page.list("content")...)
	}
	sort.SliceStable(listed, func(a, b int) bool { return listed[a].s("releasedDate") > listed[b].s("releasedDate") })
	var jobs []*Job
	for _, summary := range listed {
		if len(jobs) >= perCompanyDetailed {
			break
		}
		body, err := get(ctx, c.HTTP, base+"/"+path(summary.s("id")))
		if err != nil {
			return nil, err
		}
		n, err := parseObject(body)
		if err != nil {
			return nil, err
		}
		var text strings.Builder
		for _, key := range []string{"jobDescription", "qualifications", "additionalInformation"} {
			section := n.n("jobAd").n("sections").n(key)
			if strings.TrimSpace(section.s("text")) == "" {
				continue
			}
			text.WriteString(section.s("title") + "\n" + plainText(section.s("text")) + "\n\n")
		}
		loc := n.n("location")
		country := strings.ToUpper(loc.s("country"))
		var parts []string
		for _, p := range []string{loc.s("city"), deref(countryName(country))} {
			if strings.TrimSpace(p) != "" {
				parts = append(parts, p)
			}
		}
		remote, _ := loc.b("remote")
		jobs = add(jobs, company, posting{"sr-" + n.s("id"), n.s("name"), country, strings.Join(parts, ", "), remote,
			strings.TrimSpace(text.String()), []string{n.s("function", "label"), n.s("typeOfEmployment", "label")},
			n.s("postingUrl"), parseInstant(n.s("releasedDate"))})
	}
	return jobs, nil
}

func (c *CompanyJobs) workday(ctx context.Context, company *Company) ([]*Job, error) {
	b := company.Board
	base := "https://" + b.Host + "/wday/cxs/" + path(b.ID) + "/" + path(b.Site)
	firstBody, err := post(ctx, c.HTTP, base+"/jobs", `{"limit":1,"offset":0,"searchText":"","appliedFacets":{}}`)
	if err != nil {
		return nil, err
	}
	first, err := parseObject(firstBody)
	if err != nil {
		return nil, err
	}
	facets := workdayCountryFacet(first)
	var paths []string
	for offset := 0; len(paths) < perCompanyDetailed && offset < 200; offset += 20 {
		req, _ := json.Marshal(map[string]any{"limit": 20, "offset": offset, "searchText": "", "appliedFacets": facets})
		body, err := post(ctx, c.HTTP, base+"/jobs", string(req))
		if err != nil {
			return nil, err
		}
		page, err := parseObject(body)
		if err != nil {
			return nil, err
		}
		found := page.list("jobPostings")
		if len(found) == 0 {
			break
		}
		for _, p := range found {
			paths = append(paths, p.s("externalPath"))
		}
	}
	var jobs []*Job
	for _, p := range paths {
		if !strings.HasPrefix(p, "/job/") {
			continue
		}
		if len(jobs) >= perCompanyDetailed {
			break
		}
		body, err := get(ctx, c.HTTP, base+p)
		if err != nil {
			return nil, err
		}
		root, err := parseObject(body)
		if err != nil {
			return nil, err
		}
		info := root.n("jobPostingInfo")
		country := info.s("jobRequisitionLocation", "country", "alpha2Code")
		location := info.s("location")
		if len(country) != 2 {
			descriptor := info.s("country", "descriptor")
			if descriptor == "" {
				descriptor = location
			}
			country = fromLocation(descriptor)
		}
		var posted *time.Time
		if start := info.s("startDate"); len(start) == 10 {
			if t, err := time.Parse("2006-01-02", start); err == nil {
				posted = &t
			}
		}
		id := info.s("jobReqId")
		if id == "" {
			id = info.s("id")
		}
		jobs = add(jobs, company, posting{"wd-" + company.ID + "-" + id, info.s("title"), country, location,
			strings.EqualFold(info.s("remoteType"), "Remote"), plainText(info.s("jobDescription")),
			[]string{info.s("timeType")}, info.s("externalUrl"), posted})
	}
	return jobs, nil
}

// workdayCountryFacet picks the facet whose values are countries Harbor covers; empty if the site has none.
func workdayCountryFacet(listing node) map[string][]string {
	wanted := map[string]bool{}
	for _, code := range boardCountries {
		wanted[strings.ToLower(countryNames[code])] = true
	}
	best, bestIDs := "", []string{}
	found := false
	for _, f := range listing.list("facets") {
		var ids []string
		for _, v := range f.list("values") {
			if wanted[strings.ToLower(v.s("descriptor"))] {
				ids = append(ids, v.s("id"))
			}
		}
		if len(ids) > len(bestIDs) {
			best, bestIDs, found = f.s("facetParameter"), ids, true
		}
	}
	if !found {
		return map[string][]string{}
	}
	return map[string][]string{best: bestIDs}
}

func add(jobs []*Job, company *Company, p posting) []*Job {
	if strings.HasSuffix(p.id, "-") || strings.TrimSpace(p.title) == "" || !strings.HasPrefix(p.url, "https://") {
		return jobs
	}
	country := strings.ToUpper(p.country)
	if !slices.Contains(boardCountries, country) {
		return jobs
	}
	var tags []string
	for _, t := range p.tags {
		if t = strings.TrimSpace(t); t != "" && !slices.Contains(tags, t) {
			tags = append(tags, t)
		}
	}
	id, url := company.ID, p.url
	location := p.location
	return append(jobs, &Job{ID: p.id, Source: "COMPANY", Title: strings.TrimSpace(p.title), Company: company.Name,
		CountryCode: &country, Location: &location, Remote: p.remote, VisaSignal: visaSignal(p.title+"\n"+p.description, nil),
		Description: p.description, Tags: orEmpty(tags), URL: &url, PostedAt: p.posted, CompanyID: &id})
}

// newest keeps the first of each id and the newest max postings (undated last).
func newest(jobs []*Job, max int) []*Job {
	seen := map[string]bool{}
	var unique []*Job
	for _, j := range jobs {
		if !seen[j.ID] {
			seen[j.ID] = true
			unique = append(unique, j)
		}
	}
	sort.SliceStable(unique, func(a, b int) bool {
		pa, pb := unique[a].PostedAt, unique[b].PostedAt
		if pa == nil || pb == nil {
			return pa != nil
		}
		return pa.After(*pb)
	})
	return unique[:min(max, len(unique))]
}

func parseInstant(v string) *time.Time {
	if strings.TrimSpace(v) == "" {
		return nil
	}
	if t, err := time.Parse(time.RFC3339Nano, v); err == nil {
		return &t
	}
	return nil
}

func path(segment string) string { return strings.ReplaceAll(url.QueryEscape(segment), "+", "%20") }

func get(ctx context.Context, client *http.Client, u string) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	return send(client, req)
}

func post(ctx context.Context, client *http.Client, u, body string) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, u, bytes.NewBufferString(body))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	return send(client, req)
}

func send(client *http.Client, req *http.Request) ([]byte, error) {
	req.Header.Set("Accept", "application/json")
	req.Header.Set("User-Agent", "DeepwaterHarbor/1.0")
	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("status %d", resp.StatusCode)
	}
	return io.ReadAll(io.LimitReader(resp.Body, 20<<20))
}

// ---------------------------------------------------------------- logos

type logo struct {
	bytes       []byte
	contentType string
	checkedAt   time.Time
}

// Logos is CompanyLogoService: fetches a company icon once and keeps it in memory; a miss is retried after an hour.
type Logos struct {
	Registry *Companies
	IconURL  string
	HTTP     *http.Client
	cache    sync.Map // company id -> logo
}

func (l *Logos) Logo(ctx context.Context, companyID string) *logo {
	c := l.Registry.find(companyID)
	if c == nil || c.Domain == nil {
		return nil
	}
	if v, ok := l.cache.Load(companyID); ok {
		cached := v.(logo)
		if cached.bytes != nil {
			return &cached
		}
		if cached.checkedAt.Add(time.Hour).After(time.Now()) {
			return nil
		}
	}
	fetched := l.fetch(ctx, *c.Domain)
	l.cache.Store(companyID, fetched)
	if fetched.bytes == nil {
		return nil
	}
	return &fetched
}

func (l *Logos) fetch(ctx context.Context, domain string) logo {
	miss := logo{checkedAt: time.Now()}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, l.IconURL+domain, nil)
	if err != nil {
		return miss
	}
	resp, err := l.HTTP.Do(req)
	if err != nil {
		return miss
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 200_001))
	ct := resp.Header.Get("Content-Type")
	if ct == "" {
		ct = "image/png"
	}
	if err != nil || resp.StatusCode != 200 || !strings.HasPrefix(ct, "image/") || len(body) == 0 || len(body) > 200_000 {
		return miss
	}
	return logo{body, ct, time.Now()}
}
