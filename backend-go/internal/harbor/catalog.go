package harbor

import (
	"context"
	"encoding/json"
	"errors"
	"os"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/ando7555/deepwater/backend-go/internal/store"
)

// searchWindow: searches look at the newest postings only, enough for the MVP and fast without an index.
const searchWindow = 3000

// Catalog is JobCatalogService: the postings table.
type Catalog struct{ DB *store.DB }

type sampleJob struct {
	ID          string   `json:"id"`
	Title       string   `json:"title"`
	Company     string   `json:"company"`
	CountryCode *string  `json:"countryCode"`
	Location    *string  `json:"location"`
	Remote      bool     `json:"remote"`
	Tags        []string `json:"tags"`
	Description string   `json:"description"`
}

// LoadSamples stores the invented sample postings at start-up (an ApplicationRunner in Java).
func (c *Catalog) LoadSamples(ctx context.Context, path string) error {
	raw, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	var samples []sampleJob
	if err := json.Unmarshal(raw, &samples); err != nil {
		return err
	}
	for _, s := range samples {
		if err := c.Upsert(ctx, &Job{ID: s.ID, Source: "SAMPLE", Title: s.Title, Company: s.Company, CountryCode: s.CountryCode,
			Location: s.Location, Remote: s.Remote, VisaSignal: visaSignal(s.Title+"\n"+s.Description, nil),
			Description: s.Description, Tags: s.Tags}); err != nil {
			return err
		}
	}
	return nil
}

func (c *Catalog) Upsert(ctx context.Context, j *Job) error {
	var tags []string
	for _, t := range j.Tags {
		if t = strings.TrimSpace(strings.ReplaceAll(t, ",", " ")); t != "" {
			tags = append(tags, t)
		}
	}
	_, err := c.DB.Exec(ctx, `insert into harbor_jobs(id,source,title,company,country_code,location,remote,visa_signal,description,tags,url,posted_at,company_id)
		values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13)
		on conflict (id) do update set source=excluded.source,title=excluded.title,company=excluded.company,country_code=excluded.country_code,
		location=excluded.location,remote=excluded.remote,visa_signal=excluded.visa_signal,description=excluded.description,tags=excluded.tags,
		url=excluded.url,posted_at=excluded.posted_at,company_id=excluded.company_id,fetched_at=current_timestamp`,
		j.ID, j.Source, truncate(j.Title, 300), truncate(j.Company, 200), j.CountryCode, cutPtr(j.Location, 200), j.Remote,
		j.VisaSignal, truncate(j.Description, 20000), truncate(strings.Join(tags, ","), 1000), cutPtr(j.URL, 1500), j.PostedAt, j.CompanyID)
	return err
}

const jobColumns = "j.id,j.source,j.title,j.company,j.country_code,j.location,j.remote,j.visa_signal,j.description,j.tags,j.url,j.posted_at,j.company_id"

func scanJob(row pgx.Row, extra ...any) (*Job, error) {
	var j Job
	var tags string
	dest := append([]any{&j.ID, &j.Source, &j.Title, &j.Company, &j.CountryCode, &j.Location, &j.Remote, &j.VisaSignal,
		&j.Description, &tags, &j.URL, &j.PostedAt, &j.CompanyID}, extra...)
	if err := row.Scan(dest...); err != nil {
		return nil, err
	}
	j.Tags = []string{}
	if strings.TrimSpace(tags) != "" {
		j.Tags = strings.Split(tags, ",")
	}
	return &j, nil
}

func (c *Catalog) Recent(ctx context.Context) ([]*Job, error) {
	rows, err := c.DB.Query(ctx, "select "+jobColumns+" from harbor_jobs j order by coalesce(j.posted_at, j.fetched_at) desc, j.id limit 3000")
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, func(r pgx.CollectableRow) (*Job, error) { return scanJob(r) })
}

func (c *Catalog) Find(ctx context.Context, id string) (*Job, error) {
	j, err := scanJob(c.DB.QueryRow(ctx, "select "+jobColumns+" from harbor_jobs j where j.id=$1", id))
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	return j, err
}

// RemoveOthers drops a company's postings its board no longer lists; tracked postings stay.
func (c *Catalog) RemoveOthers(ctx context.Context, companyID string, keep []string) error {
	if keep == nil {
		keep = []string{}
	}
	_, err := c.DB.Exec(ctx, `delete from harbor_jobs where company_id=$1 and not (id = any($2))
		and id not in (select job_id from harbor_applications)`, companyID, keep)
	return err
}

func (c *Catalog) CountForCompany(ctx context.Context, id string) int {
	n, _ := store.Count(ctx, c.DB, "select count(*) from harbor_jobs where company_id=$1", id)
	return n
}

func (c *Catalog) CountsByCompany(ctx context.Context) (map[string]int, error) {
	rows, err := c.DB.Query(ctx, "select company_id, count(*) from harbor_jobs where company_id is not null group by company_id")
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]int{}
	for rows.Next() {
		var id string
		var n int
		if err := rows.Scan(&id, &n); err != nil {
			return nil, err
		}
		out[id] = n
	}
	return out, rows.Err()
}

func (c *Catalog) Count(ctx context.Context, source string) int {
	n, _ := store.Count(ctx, c.DB, "select count(*) from harbor_jobs where source=$1", source)
	return n
}

// JobView is a posting as the screen shows it.
type JobView struct {
	ID            string         `json:"id"`
	Source        string         `json:"source"`
	Title         string         `json:"title"`
	Company       string         `json:"company"`
	CountryCode   *string        `json:"countryCode"`
	CountryName   *string        `json:"countryName"`
	Location      *string        `json:"location"`
	Remote        bool           `json:"remote"`
	VisaSignal    string         `json:"visaSignal"`
	Description   string         `json:"description"`
	Tags          []string       `json:"tags"`
	URL           *string        `json:"url"`
	PostedAt      *string        `json:"postedAt"`
	Category      string         `json:"category"`
	LanguageNeed  string         `json:"languageNeed"`
	LocalLanguage *string        `json:"localLanguage"`
	CompanyID     *string        `json:"companyId"`
	HiringProcess *HiringProcess `json:"hiringProcess"`
}

func view(j *Job) JobView { return viewWith(j, category(j), languageNeedOf(j.Description)) }

func viewWith(j *Job, cat string, need languageNeed) JobView {
	var posted *string
	if j.PostedAt != nil {
		s := instant(*j.PostedAt)
		posted = &s
	}
	return JobView{ID: j.ID, Source: j.Source, Title: j.Title, Company: j.Company, CountryCode: j.CountryCode,
		CountryName: countryName(deref(j.CountryCode)), Location: j.Location, Remote: j.Remote, VisaSignal: j.VisaSignal,
		Description: j.Description, Tags: orEmpty(j.Tags), URL: j.URL, PostedAt: posted, Category: cat,
		LanguageNeed: need.need, LocalLanguage: need.language, CompanyID: j.CompanyID}
}

func instant(t time.Time) string { return instantText(t) }
