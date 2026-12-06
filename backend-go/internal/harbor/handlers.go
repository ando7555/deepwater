package harbor

import (
	"io"
	"net/http"
	"strconv"
	"strings"

	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Handlers is HarborController (/api/v1/harbor) and MoveController (/api/v1/harbor/move).
type Handlers struct {
	Profiles     *Profiles
	Search       *Search
	Applications *Applications
	Arbeitnow    *Arbeitnow
	Catalog      *Catalog
	Companies    *Companies
	CompanyJobs  *CompanyJobs
	Logos        *Logos
	Move         *Move
}

const maxCV = 5 << 20

type companyView struct {
	ID         string  `json:"id"`
	Name       string  `json:"name"`
	Home       string  `json:"home"`
	HomeName   *string `json:"homeName"`
	CareersURL string  `json:"careersUrl"`
	Connected  bool    `json:"connected"`
	Board      *string `json:"board"`
	Jobs       int     `json:"jobs"`
	Problem    *string `json:"problem"`
}

type sources struct {
	SampleJobs               int            `json:"sampleJobs"`
	LiveJobs                 int            `json:"liveJobs"`
	LiveEnabled              bool           `json:"liveEnabled"`
	LastRefreshedAt          *string        `json:"lastRefreshedAt"`
	CompanyJobs              int            `json:"companyJobs"`
	CompanyBoardsEnabled     bool           `json:"companyBoardsEnabled"`
	CompanyBoardsRefreshing  bool           `json:"companyBoardsRefreshing"`
	CompanyBoardsRefreshedAt *string        `json:"companyBoardsRefreshedAt"`
	Countries                orderedMap     `json:"countries"`
	PermitGuides             []CountryGuide `json:"permitGuides"`
}

func (h *Handlers) Routes(mux *http.ServeMux) {
	const p = "/api/v1/harbor"
	handle := func(pattern string, fn web.HandlerFunc) { mux.Handle(pattern, web.Handle(fn)) }
	me := func(r *http.Request) string { return web.Me(r).ID }
	reply := func(w http.ResponseWriter, v any, err error) error {
		if err != nil {
			return err
		}
		return web.JSON(w, v)
	}

	handle("GET "+p+"/profile", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Profiles.Profile(r.Context(), me(r))
		return reply(w, v, err)
	})
	handle("PUT "+p+"/profile", func(w http.ResponseWriter, r *http.Request) error {
		var in ProfileInput
		if err := web.Decode(r, &in); err != nil {
			return err
		}
		v, err := h.Profiles.Update(r.Context(), me(r), in)
		return reply(w, v, err)
	})
	handle("POST "+p+"/cv", func(w http.ResponseWriter, r *http.Request) error {
		r.Body = http.MaxBytesReader(w, r.Body, maxCV+1<<20)
		file, header, err := r.FormFile("file")
		if err != nil {
			if strings.Contains(err.Error(), "too large") {
				return &web.Error{Status: http.StatusRequestEntityTooLarge, Detail: "The CV must be 5 MB or smaller."}
			}
			return web.BadRequest("Required part 'file' is not present.")
		}
		defer file.Close()
		b, err := io.ReadAll(io.LimitReader(file, maxCV+1))
		if err != nil {
			return err
		}
		if len(b) == 0 {
			return web.BadRequest("The file is empty.")
		}
		if len(b) > maxCV {
			return &web.Error{Status: http.StatusRequestEntityTooLarge, Detail: "The CV must be 5 MB or smaller."}
		}
		name := header.Filename
		if name == "" {
			name = "cv"
		}
		if n := jlen(name); n > 255 {
			name = javaSubstring(name, n-255, n)
		}
		doc, err := readCV(name, b)
		if err != nil {
			return err
		}
		v, err := h.Profiles.ImportCV(r.Context(), me(r), name, doc)
		return reply(w, v, err)
	})
	handle("POST "+p+"/cv/text", func(w http.ResponseWriter, r *http.Request) error {
		var body struct {
			Text *string `json:"text"`
		}
		if err := web.Decode(r, &body); err != nil {
			return err
		}
		if body.Text == nil || strings.TrimSpace(*body.Text) == "" {
			return web.BadRequest("Paste the text of your CV.")
		}
		doc, err := readCV("pasted.txt", []byte(*body.Text))
		if err != nil {
			return err
		}
		v, err := h.Profiles.ImportCV(r.Context(), me(r), "Pasted text", doc)
		return reply(w, v, err)
	})
	handle("DELETE "+p+"/cv", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Profiles.DeleteCV(r.Context(), me(r))
		return reply(w, v, err)
	})

	handle("GET "+p+"/jobs", func(w http.ResponseWriter, r *http.Request) error {
		q := r.URL.Query()
		num := func(k string) (*int, error) {
			if v := q.Get(k); v != "" {
				n, err := strconv.Atoi(v)
				if err != nil {
					return nil, web.BadRequest("Failed to convert '" + k + "' with value: '" + v + "'")
				}
				return &n, nil
			}
			return nil, nil
		}
		minScore, err := num("minScore")
		if err != nil {
			return err
		}
		maxN, err := num("max")
		if err != nil {
			return err
		}
		offset, err := num("offset")
		if err != nil {
			return err
		}
		f := Filters{Q: q.Get("q"), Country: q.Get("country"), Remote: q.Get("remote"), Visa: q.Get("visa"), MinScore: minScore,
			Source: q.Get("source"), Max: maxN, Category: q.Get("category"), Language: q.Get("language"), Company: q.Get("company")}
		off := 0
		if offset != nil {
			off = *offset
		}
		v, err := h.Search.Search(r.Context(), me(r), f, off)
		return reply(w, v, err)
	})
	handle("GET "+p+"/sources", func(w http.ResponseWriter, r *http.Request) error {
		ctx := r.Context()
		return web.JSON(w, sources{h.Catalog.Count(ctx, "SAMPLE"), h.Catalog.Count(ctx, "ARBEITNOW"), h.Arbeitnow.Enabled,
			h.Arbeitnow.lastRefresh(), h.Catalog.Count(ctx, "COMPANY"), h.CompanyJobs.Enabled, h.CompanyJobs.running.Load(),
			h.CompanyJobs.lastRefresh(), countryList, permitGuides})
	})
	handle("POST "+p+"/jobs/refresh", func(w http.ResponseWriter, r *http.Request) error {
		if !h.CompanyJobs.Enabled {
			return web.JSON(w, h.Arbeitnow.Refresh(r.Context()))
		}
		note := h.CompanyJobs.RequestRefresh()
		if !h.Arbeitnow.Enabled {
			return web.JSON(w, Refresh{true, 0, note, h.CompanyJobs.lastRefresh()})
		}
		live := h.Arbeitnow.Refresh(r.Context())
		return web.JSON(w, Refresh{true, live.Updated, live.Message + " " + note, live.LastRefreshedAt})
	})
	handle("GET "+p+"/companies", func(w http.ResponseWriter, r *http.Request) error {
		counts, err := h.Catalog.CountsByCompany(r.Context())
		if err != nil {
			return err
		}
		out := []companyView{}
		for _, c := range h.Companies.list {
			v := companyView{ID: c.ID, Name: c.Name, Home: c.Home, HomeName: countryName(c.Home), CareersURL: c.CareersURL,
				Connected: c.connected(), Jobs: counts[c.ID]}
			if c.connected() {
				t := c.Board.Type
				v.Board = &t
			}
			if st, ok := h.CompanyJobs.status(c.ID); ok {
				v.Problem = st.Problem
			}
			out = append(out, v)
		}
		return web.JSON(w, out)
	})
	// Public: an <img> tag cannot send the session header. Only logos of companies in companies.json are served.
	handle("GET "+p+"/companies/{id}/logo", func(w http.ResponseWriter, r *http.Request) error {
		l := h.Logos.Logo(r.Context(), r.PathValue("id"))
		if l == nil {
			w.WriteHeader(http.StatusNotFound)
			return nil
		}
		w.Header().Set("Content-Type", l.contentType)
		w.Header().Set("Cache-Control", "max-age=604800, public")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		_, err := w.Write(l.bytes)
		return err
	})

	handle("GET "+p+"/applications", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Applications.List(r.Context(), me(r))
		return reply(w, v, err)
	})
	handle("PUT "+p+"/applications/{jobId}", func(w http.ResponseWriter, r *http.Request) error {
		var body struct {
			Status *string `json:"status"`
			Note   *string `json:"note"`
		}
		if err := web.Decode(r, &body); err != nil {
			return err
		}
		v, err := h.Applications.Track(r.Context(), me(r), r.PathValue("jobId"), body.Status, body.Note)
		return reply(w, v, err)
	})
	handle("DELETE "+p+"/applications/{jobId}", func(w http.ResponseWriter, r *http.Request) error {
		if err := h.Applications.Remove(r.Context(), me(r), r.PathValue("jobId")); err != nil {
			return err
		}
		return web.NoContent(w)
	})

	handle("GET "+p+"/move", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Move.Plan(r.Context(), me(r))
		return reply(w, v, err)
	})
	handle("PUT "+p+"/move", func(w http.ResponseWriter, r *http.Request) error {
		var in PlanInput
		if err := web.Decode(r, &in); err != nil {
			return err
		}
		v, err := h.Move.Update(r.Context(), me(r), in)
		return reply(w, v, err)
	})
	handle("PUT "+p+"/move/steps/{stepId}", func(w http.ResponseWriter, r *http.Request) error {
		var in StepInput
		if err := web.Decode(r, &in); err != nil {
			return err
		}
		v, err := h.Move.UpdateStep(r.Context(), me(r), r.PathValue("stepId"), in)
		return reply(w, v, err)
	})
}
