package harbor

import (
	"context"
	"encoding/json"
	"errors"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Profiles is TalentProfileService.
type Profiles struct{ DB *store.DB }

type ProfileInput struct {
	Headline         *string  `json:"headline"`
	Summary          *string  `json:"summary"`
	Skills           []string `json:"skills"`
	YearsExperience  *int     `json:"yearsExperience"`
	Languages        []string `json:"languages"`
	Citizenship      *string  `json:"citizenship"`
	TargetCountries  []string `json:"targetCountries"`
	RemotePreference *string  `json:"remotePreference"`
}

func (p *Profiles) Profile(ctx context.Context, accountID string) (*TalentProfile, error) {
	var t TalentProfile
	var skills, langs, countries string
	var check *string
	var updated *time.Time
	err := p.DB.QueryRow(ctx, `select headline, summary, skills, years_experience, languages, citizenship, target_countries,
		remote_preference, cv_file_name, cv_text is not null, updated_at, cv_check from harbor_profiles where account_id=$1`, accountID).
		Scan(&t.Headline, &t.Summary, &skills, &t.YearsExperience, &langs, &t.Citizenship, &countries, &t.RemotePreference,
			&t.CVFileName, &t.HasCV, &updated, &check)
	if errors.Is(err, pgx.ErrNoRows) {
		return emptyProfile(), nil
	}
	if err != nil {
		return nil, err
	}
	t.Skills, t.Languages, t.TargetCountries = split(skills), split(langs), split(countries)
	if updated != nil {
		s := instant(*updated)
		t.UpdatedAt = &s
	}
	if check != nil {
		var c CVCheck
		if err := json.Unmarshal([]byte(*check), &c); err == nil {
			t.CVCheck = &c
		}
	}
	return &t, nil
}

// ImportCV fills headline, summary, skills, years and languages from a CV. Citizenship, target countries and
// remote preference, which a CV cannot tell, are kept.
func (p *Profiles) ImportCV(ctx context.Context, accountID, fileName string, doc *cvDocument) (*TalentProfile, error) {
	d := extract(doc.text)
	current, err := p.Profile(ctx, accountID)
	if err != nil {
		return nil, err
	}
	next := &TalentProfile{Headline: d.headline, Summary: d.summary, Skills: d.skills, YearsExperience: d.years, Languages: d.languages,
		Citizenship: current.Citizenship, TargetCountries: current.TargetCountries, RemotePreference: current.RemotePreference,
		CVFileName: &fileName, HasCV: true}
	check, _ := store.Marshal(checkCV(doc.text, doc.layout))
	err = p.DB.Tx(ctx, func(q store.Q) error {
		if err := save(ctx, q, accountID, next, &doc.text); err != nil {
			return err
		}
		_, err := q.Exec(ctx, "update harbor_profiles set cv_check=$1 where account_id=$2", string(check), accountID)
		return err
	})
	if err != nil {
		return nil, err
	}
	return p.Profile(ctx, accountID)
}

var countryCode = regexp.MustCompile(`^[A-Z]{2}$`)

func (p *Profiles) Update(ctx context.Context, accountID string, in ProfileInput) (*TalentProfile, error) {
	current, err := p.Profile(ctx, accountID)
	if err != nil {
		return nil, err
	}
	headline, err := optional(in.Headline, 200, "Headline")
	if err != nil {
		return nil, err
	}
	summary, err := optional(in.Summary, 2000, "Summary")
	if err != nil {
		return nil, err
	}
	skills := normaliseSkills(in.Skills)
	if len(skills) > 60 {
		return nil, web.BadRequest("Keep your profile to 60 skills or fewer.")
	}
	if y := in.YearsExperience; y != nil && (*y < 0 || *y > 60) {
		return nil, web.BadRequest("Years of experience must be between 0 and 60.")
	}
	langs, err := clean(in.Languages, 20, 40)
	if err != nil {
		return nil, err
	}
	citizen := "UNKNOWN"
	if in.Citizenship != nil {
		citizen = *in.Citizenship
	}
	if citizenship(citizen) == "UNKNOWN" && citizen != "UNKNOWN" {
		return nil, web.BadRequest("Choose EU/EEA, Swiss, another citizenship, or prefer not to say.")
	}
	raw, err := clean(in.TargetCountries, 30, 2)
	if err != nil {
		return nil, err
	}
	countries := make([]string, len(raw))
	for i, c := range raw {
		if countries[i] = strings.ToUpper(c); !countryCode.MatchString(countries[i]) {
			return nil, web.BadRequest("Use two-letter country codes such as DK or CH.")
		}
	}
	remote := "ANY"
	if in.RemotePreference != nil {
		remote = *in.RemotePreference
	}
	if !slices.Contains([]string{"ANY", "REMOTE_ONLY", "ONSITE"}, remote) {
		return nil, web.BadRequest("Choose any, remote only, or on-site.")
	}
	next := &TalentProfile{Headline: headline, Summary: summary, Skills: skills, YearsExperience: in.YearsExperience, Languages: langs,
		Citizenship: citizen, TargetCountries: countries, RemotePreference: remote, CVFileName: current.CVFileName, HasCV: current.HasCV}
	if err := save(ctx, p.DB, accountID, next, nil); err != nil {
		return nil, err
	}
	return p.Profile(ctx, accountID)
}

// DeleteCV forgets the CV file and its text but keeps the profile the person corrected.
func (p *Profiles) DeleteCV(ctx context.Context, accountID string) (*TalentProfile, error) {
	if _, err := p.DB.Exec(ctx, `update harbor_profiles set cv_file_name=null, cv_text=null, cv_check=null,
		updated_at=current_timestamp where account_id=$1`, accountID); err != nil {
		return nil, err
	}
	return p.Profile(ctx, accountID)
}

// save writes the profile; a nil cvText keeps the stored CV text.
func save(ctx context.Context, q store.Q, accountID string, t *TalentProfile, cvText *string) error {
	_, err := q.Exec(ctx, `insert into harbor_profiles(headline,summary,skills,years_experience,languages,citizenship,target_countries,
		remote_preference,cv_file_name,cv_text,account_id) values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11)
		on conflict (account_id) do update set headline=excluded.headline,summary=excluded.summary,skills=excluded.skills,
		years_experience=excluded.years_experience,languages=excluded.languages,citizenship=excluded.citizenship,
		target_countries=excluded.target_countries,remote_preference=excluded.remote_preference,cv_file_name=excluded.cv_file_name,
		cv_text=coalesce(excluded.cv_text, harbor_profiles.cv_text),updated_at=current_timestamp`,
		t.Headline, t.Summary, strings.Join(t.Skills, ","), t.YearsExperience, strings.Join(t.Languages, ","), t.Citizenship,
		strings.Join(t.TargetCountries, ","), t.RemotePreference, t.CVFileName, cvText, accountID)
	return err
}

func split(v string) []string {
	out := []string{}
	for _, s := range strings.Split(v, ",") {
		if s = strings.TrimSpace(s); s != "" {
			out = append(out, s)
		}
	}
	return out
}

func clean(values []string, maxItems, maxLength int) ([]string, error) {
	out := []string{}
	for _, v := range values {
		if strings.TrimSpace(v) == "" {
			continue
		}
		v = strings.ReplaceAll(strings.TrimSpace(v), ",", " ")
		if !slices.Contains(out, v) {
			out = append(out, v)
		}
	}
	if len(out) > maxItems || slices.ContainsFunc(out, func(v string) bool { return jlen(v) > maxLength }) {
		return nil, web.BadRequest("Keep lists short: at most " + strconv.Itoa(maxItems) + " items of " + strconv.Itoa(maxLength) + " characters.")
	}
	return out, nil
}

func optional(v *string, max int, label string) (*string, error) {
	if v == nil || strings.TrimSpace(*v) == "" {
		return nil, nil
	}
	c := strings.TrimSpace(*v)
	if jlen(c) > max {
		return nil, web.BadRequest(label + " can be at most " + strconv.Itoa(max) + " characters.")
	}
	return &c, nil
}
