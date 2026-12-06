// Package pricing lists the paid offers and where to buy them (Stripe Payment Links set per environment).
// This server never sees card details and holds no payment keys.
package pricing

import (
	"net/http"
	"net/url"
	"strings"

	"github.com/ando7555/deepwater/backend-go/internal/web"
)

const LaunchBuyers = 50

type price struct {
	currency     string
	launch, full int
}

var prices = map[string]price{"pl": {"PLN", 100, 720}, "da": {"DKK", 175, 1249}, "de": {"EUR", 25, 169}}

var offers = []struct {
	id, name, includes string
	languages          []string
}{
	{"exam", "Exam-readiness course",
		"All practice tests for the exam, marking of every part, AI feedback on writing and speaking, and your readiness after each test.",
		[]string{"pl", "da", "de"}},
	{"course", "Language course",
		"The Echo course with lessons, phrase cards and daily review, with AI feedback on what you write and say.",
		[]string{"da", "de"}},
}

// Offer: Link is null while payments for this offer are not open yet.
type Offer struct {
	ID          string  `json:"id"`
	Name        string  `json:"name"`
	Includes    string  `json:"includes"`
	Currency    string  `json:"currency"`
	LaunchPrice int     `json:"launchPrice"`
	FullPrice   int     `json:"fullPrice"`
	Link        *string `json:"link"`
}

type Pricing struct {
	Language     string  `json:"language"`
	LaunchBuyers int     `json:"launchBuyers"`
	Offers       []Offer `json:"offers"`
}

// Handler serves GET /api/v1/pricing?language=pl.
type Handler struct{ Links map[string]string }

func (h Handler) Routes(mux *http.ServeMux) {
	mux.Handle("GET /api/v1/pricing", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		lang := r.URL.Query().Get("language")
		if lang == "" {
			lang = "pl" // Spring's @RequestParam(defaultValue = "pl")
		}
		return web.JSON(w, h.For(lang))
	}))
}

// For returns the offers of one Echo language; an unknown language has none.
func (h Handler) For(language string) Pricing {
	code := strings.ToLower(language)
	out := Pricing{Language: code, LaunchBuyers: LaunchBuyers, Offers: []Offer{}}
	p, ok := prices[code]
	if !ok {
		return out
	}
	for _, o := range offers {
		for _, l := range o.languages {
			if l == code {
				out.Offers = append(out.Offers, Offer{o.id, o.name, o.includes, p.currency, p.launch, p.full, Safe(h.Links[o.id+"-"+code])})
			}
		}
	}
	return out
}

// Safe shows only an https URL as a buy link; anything else counts as not set.
func Safe(link string) *string {
	link = strings.TrimSpace(link)
	if link == "" {
		return nil
	}
	u, err := url.Parse(link)
	if err != nil || u.Scheme != "https" || u.Host == "" {
		return nil
	}
	s := u.String()
	return &s
}
