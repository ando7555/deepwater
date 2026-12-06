package exam

import (
	"net/http"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Routes: /api/v1/exam/{examId} (Java: ExamController).
func (s *Service) Routes(mux *http.ServeMux) {
	mux.Handle("GET /api/v1/exam/{examId}", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		e, err := s.Content.Public(r.PathValue("examId"))
		if err != nil {
			return err
		}
		return web.JSON(w, (&store.Ordered{}).Set("exam", e).Set("passPercent", s.Pass()).Set("aiExaminer", s.AIExaminer()))
	}))
	mux.Handle("POST /api/v1/exam/{examId}/attempts", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		var body *struct {
			Answers map[string]*string `json:"answers"`
		}
		if err := web.Decode(r, &body); err != nil {
			return err
		}
		var answers map[string]*string
		if body != nil {
			answers = body.Answers
		}
		res, err := s.Submit(r.Context(), web.Me(r).ID, r.PathValue("examId"), answers)
		if err != nil {
			return err
		}
		return web.JSON(w, res)
	}))
	mux.Handle("GET /api/v1/exam/{examId}/attempts", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		list, err := s.History(r.Context(), web.Me(r).ID, r.PathValue("examId"))
		if err != nil {
			return err
		}
		return web.JSON(w, list)
	}))
	mux.Handle("GET /api/v1/exam/{examId}/attempts/{id}", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		res, err := s.Attempt(r.Context(), web.Me(r).ID, r.PathValue("examId"), r.PathValue("id"))
		if err != nil {
			return err
		}
		return web.JSON(w, res)
	}))
}
