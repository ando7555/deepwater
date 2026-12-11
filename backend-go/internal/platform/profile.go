package platform

import (
	"context"
	"regexp"
	"strings"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// KnownLanguage is one language the person knows. Level: NATIVE, FLUENT, GOOD or BASIC.
type KnownLanguage struct {
	Language string `json:"language"`
	Level    string `json:"level"`
}

// PersonProfile is the one Deepwater profile shared by Echo, Harbor and Amber.
type PersonProfile struct {
	Name           string          `json:"name"`
	Email          string          `json:"email"`
	EmailVerified  bool            `json:"emailVerified"`
	Phone          *string         `json:"phone"`
	City           *string         `json:"city"`
	Country        *string         `json:"country"`
	NativeLanguage *string         `json:"nativeLanguage"`
	About          *string         `json:"about"`
	PublicName     *string         `json:"publicName"`
	BirthDate      *string         `json:"birthDate"`
	Age            *int            `json:"age"`
	Bio            *string         `json:"bio"`
	Languages      []KnownLanguage `json:"languages"`
	Photos         []Photo         `json:"photos"`
}

// PersonProfileInput is the GraphQL updateMyProfile input. A nil Languages keeps the saved list.
type PersonProfileInput struct {
	Name           string
	Phone          *string
	City           *string
	Country        *string
	NativeLanguage *string
	About          *string
	PublicName     *string
	BirthDate      *string
	Bio            *string
	Languages      []KnownLanguage // nil = keep the saved list
}

// Profiles is PersonProfileService.
type Profiles struct {
	DB     *store.DB
	Photos *Photos
}

const MaxLanguages = 10

var levels = map[string]bool{"NATIVE": true, "FLUENT": true, "GOOD": true, "BASIC": true}

func (p *Profiles) Profile(ctx context.Context, accountID string) (*PersonProfile, error) {
	return p.ProfileIn(ctx, p.DB, accountID)
}

// ProfileIn reads the profile through q, so a transaction sees its own uncommitted changes.
func (p *Profiles) ProfileIn(ctx context.Context, q store.Q, accountID string) (*PersonProfile, error) {
	var out PersonProfile
	var birth *time.Time
	err := q.QueryRow(ctx, `select a.name,a.email,a.email_verified,p.phone,p.city,p.country,p.native_language,p.about,
		p.public_name,p.birth_date,p.bio from accounts a left join person_profiles p on p.account_id=a.id where a.id=$1`, accountID).
		Scan(&out.Name, &out.Email, &out.EmailVerified, &out.Phone, &out.City, &out.Country, &out.NativeLanguage, &out.About,
			&out.PublicName, &birth, &out.Bio)
	if err != nil {
		return nil, err
	}
	if birth != nil {
		s := birth.Format("2006-01-02")
		age := AgeOn(*birth, today())
		out.BirthDate, out.Age = &s, &age
	}
	if out.Languages, err = p.Languages(ctx, accountID); err != nil {
		return nil, err
	}
	if out.Photos, err = p.Photos.List(ctx, accountID); err != nil {
		return nil, err
	}
	return &out, nil
}

func (p *Profiles) Update(ctx context.Context, accountID string, in PersonProfileInput) (*PersonProfile, error) {
	name := strings.TrimSpace(in.Name)
	if name == "" || len([]rune(name)) > 160 {
		return nil, web.BadRequest("Enter your name in 1–160 characters.")
	}
	phone, err := NormalizePhone(in.Phone)
	if err != nil {
		return nil, err
	}
	var fields [6]*string
	for i, f := range []struct {
		v     *string
		max   int
		label string
	}{{in.City, 120, "City"}, {in.Country, 80, "Country"}, {in.NativeLanguage, 60, "Native language"},
		{in.About, 500, "Why you are learning"}, {in.PublicName, 40, "The name others see"}, {in.Bio, 500, "Bio"}} {
		if fields[i], err = Optional(f.v, f.max, f.label); err != nil {
			return nil, err
		}
	}
	birth, err := birthDate(in.BirthDate)
	if err != nil {
		return nil, err
	}
	var langs []KnownLanguage
	if in.Languages != nil {
		if langs, err = CleanLanguages(in.Languages); err != nil {
			return nil, err
		}
	}
	err = p.DB.Tx(ctx, func(q store.Q) error {
		if _, err := q.Exec(ctx, "update accounts set name=$1 where id=$2", name, accountID); err != nil {
			return err
		}
		if err := ensureRow(ctx, q, accountID); err != nil {
			return err
		}
		if _, err := q.Exec(ctx, `update person_profiles set phone=$1,city=$2,country=$3,native_language=$4,about=$5,public_name=$6,
			birth_date=$7,bio=$8,updated_at=current_timestamp where account_id=$9`,
			phone, fields[0], fields[1], fields[2], fields[3], fields[4], birth, fields[5], accountID); err != nil {
			return err
		}
		if in.Languages == nil {
			return nil
		}
		if _, err := q.Exec(ctx, "delete from person_languages where account_id=$1", accountID); err != nil {
			return err
		}
		for i, l := range langs {
			if _, err := q.Exec(ctx, "insert into person_languages(account_id,language,level,position) values($1,$2,$3,$4)", accountID, l.Language, l.Level, i); err != nil {
				return err
			}
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	return p.Profile(ctx, accountID)
}

// UpdatePublic sets only the public fields a product form collected (Amber's join form). nil = not on that form.
func (p *Profiles) UpdatePublic(ctx context.Context, q store.Q, accountID string, publicName, birth, city, bio *string) error {
	if err := ensureRow(ctx, q, accountID); err != nil {
		return err
	}
	set := func(column string, value any) error {
		_, err := q.Exec(ctx, "update person_profiles set "+column+"=$1 where account_id=$2", value, accountID)
		return err
	}
	if publicName != nil {
		v, err := Optional(publicName, 40, "The name others see")
		if err != nil {
			return err
		}
		if err := set("public_name", v); err != nil {
			return err
		}
	}
	if birth != nil {
		d, err := birthDate(birth)
		if err != nil {
			return err
		}
		if err := set("birth_date", d); err != nil {
			return err
		}
	}
	if city != nil {
		v, err := Optional(city, 120, "City")
		if err != nil {
			return err
		}
		if err := set("city", v); err != nil {
			return err
		}
	}
	if bio != nil {
		v, err := Optional(bio, 500, "Bio")
		if err != nil {
			return err
		}
		if err := set("bio", v); err != nil {
			return err
		}
	}
	_, err := q.Exec(ctx, "update person_profiles set updated_at=current_timestamp where account_id=$1", accountID)
	return err
}

// SavePhone stores the optional phone number given at sign-up.
func (p *Profiles) SavePhone(ctx context.Context, accountID string, phone *string) error {
	if phone == nil {
		return nil
	}
	if err := ensureRow(ctx, p.DB, accountID); err != nil {
		return err
	}
	_, err := p.DB.Exec(ctx, "update person_profiles set phone=$1 where account_id=$2", *phone, accountID)
	return err
}

func (p *Profiles) Languages(ctx context.Context, accountID string) ([]KnownLanguage, error) {
	rows, err := p.DB.Query(ctx, "select language, level from person_languages where account_id=$1 order by position", accountID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []KnownLanguage{}
	for rows.Next() {
		var l KnownLanguage
		if err := rows.Scan(&l.Language, &l.Level); err != nil {
			return nil, err
		}
		out = append(out, l)
	}
	return out, rows.Err()
}

var phoneSeparators = regexp.MustCompile(`[\s().-]`)
var phonePattern = regexp.MustCompile(`^\+?\d{6,15}$`)

// NormalizePhone keeps a leading + and the digits; blank means no phone number.
func NormalizePhone(phone *string) (*string, error) {
	if phone == nil || strings.TrimSpace(*phone) == "" {
		return nil, nil
	}
	compact := phoneSeparators.ReplaceAllString(strings.TrimSpace(*phone), "")
	if !phonePattern.MatchString(compact) {
		return nil, web.BadRequest("Enter a phone number with 6–15 digits, for example +45 12 34 56 78.")
	}
	return &compact, nil
}

// AgeOn is whole years between birth and day.
func AgeOn(birth, day time.Time) int {
	years := day.Year() - birth.Year()
	if day.Month() < birth.Month() || (day.Month() == birth.Month() && day.Day() < birth.Day()) {
		years--
	}
	return years
}

var spaces = regexp.MustCompile(`\s+`)

// CleanLanguages trims names, drops blanks and case-insensitive duplicates, and checks each level.
func CleanLanguages(raw []KnownLanguage) ([]KnownLanguage, error) {
	out := []KnownLanguage{}
	seen := map[string]bool{}
	for _, l := range raw {
		if strings.TrimSpace(l.Language) == "" {
			continue
		}
		name := spaces.ReplaceAllString(strings.TrimSpace(l.Language), " ")
		if len([]rune(name)) > 40 {
			return nil, web.BadRequest("Keep each language name under 40 characters.")
		}
		level := strings.ToUpper(strings.TrimSpace(l.Level))
		if !levels[level] {
			return nil, web.BadRequest("Choose how well you know " + name + ".")
		}
		if key := strings.ToLower(name); !seen[key] {
			seen[key] = true
			out = append(out, KnownLanguage{name, level})
		}
	}
	if len(out) > MaxLanguages {
		return nil, web.BadRequest("List up to 10 languages.")
	}
	return out, nil
}

func ensureRow(ctx context.Context, q store.Q, accountID string) error {
	_, err := q.Exec(ctx, "insert into person_profiles(account_id) values($1) on conflict do nothing", accountID)
	return err
}

func birthDate(value *string) (*time.Time, error) {
	if value == nil || strings.TrimSpace(*value) == "" {
		return nil, nil
	}
	d, err := time.Parse("2006-01-02", strings.TrimSpace(*value))
	if err != nil {
		return nil, web.BadRequest("Enter your birth date as year-month-day, for example 1994-05-27.")
	}
	if d.After(today()) || AgeOn(d, today()) > 120 {
		return nil, web.BadRequest("Check your birth date.")
	}
	return &d, nil
}

func today() time.Time {
	y, m, d := time.Now().UTC().Date()
	return time.Date(y, m, d, 0, 0, 0, 0, time.UTC)
}

// Optional trims a text field; blank becomes nil; longer than max is a 400 naming the field.
func Optional(value *string, max int, label string) (*string, error) {
	if value == nil || strings.TrimSpace(*value) == "" {
		return nil, nil
	}
	clean := strings.TrimSpace(*value)
	if len([]rune(clean)) > max {
		return nil, web.Errorf(400, "%s can be at most %d characters.", label, max)
	}
	return &clean, nil
}
