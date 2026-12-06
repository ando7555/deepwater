package writing

import (
	"io"
	"net/http"
	"strconv"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Routes: /api/v1/writing (Java: WritingController).
func (s *Service) Routes(mux *http.ServeMux) {
	mux.Handle("GET /api/v1/writing/tasks", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		if !r.URL.Query().Has("language") {
			return web.BadRequest("Required parameter 'language' is not present.")
		}
		shares := ""
		if s.Checker != nil {
			shares = s.Checker.SharesWith()
		}
		return web.JSON(w, (&store.Ordered{}).Set("tasks", s.ForLanguage(r.URL.Query().Get("language"))).Set("aiCheck", s.Checker != nil).Set("aiSharesWith", shares))
	}))
	mux.Handle("POST /api/v1/writing/tasks/{taskId}/submissions", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		r.Body = http.MaxBytesReader(w, r.Body, 16<<20)
		if err := r.ParseMultipartForm(16 << 20); err != nil {
			if _, tooBig := err.(*http.MaxBytesError); tooBig {
				return web.Errorf(http.StatusRequestEntityTooLarge, "The photos are too big together. Use smaller photos (at most 16 MB in total).")
			}
			return web.BadRequest("Required part 'pages' is not present.")
		}
		var pages [][]byte
		for _, fh := range r.MultipartForm.File["pages"] {
			f, err := fh.Open()
			if err != nil {
				return err
			}
			b, err := io.ReadAll(f)
			f.Close()
			if err != nil {
				return err
			}
			pages = append(pages, b)
		}
		sub, err := s.Submit(r.Context(), web.Me(r).ID, r.PathValue("taskId"), pages)
		if err != nil {
			return err
		}
		return web.JSON(w, sub)
	}))
	mux.Handle("GET /api/v1/writing/submissions", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		list, err := s.Mine(r.Context(), web.Me(r).ID)
		if err != nil {
			return err
		}
		return web.JSON(w, list)
	}))
	mux.Handle("GET /api/v1/writing/submissions/{id}/pages/{position}", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		pos, err := strconv.Atoi(r.PathValue("position"))
		if err != nil {
			return web.BadRequest("Failed to convert 'position'.")
		}
		me := web.Me(r)
		b, err := s.Page(r.Context(), me.ID, me.Has(web.Teacher), r.PathValue("id"), pos)
		if err != nil {
			return err
		}
		w.Header().Set("Content-Type", "image/jpeg")
		w.Header().Set("Cache-Control", "no-store")
		_, err = w.Write(b)
		return err
	}))
	mux.Handle("GET /api/v1/writing/review", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		if _, err := web.Require(r, web.Teacher); err != nil {
			return err
		}
		list, err := s.Queue(r.Context())
		if err != nil {
			return err
		}
		return web.JSON(w, list)
	}))
	mux.Handle("PUT /api/v1/writing/review/{id}", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		me, err := web.Require(r, web.Teacher)
		if err != nil {
			return err
		}
		var v *Verification
		if err := web.Decode(r, &v); err != nil {
			return err
		}
		sub, err := s.Verify(r.Context(), me.ID, r.PathValue("id"), v)
		if err != nil {
			return err
		}
		return web.JSON(w, sub)
	}))
}
