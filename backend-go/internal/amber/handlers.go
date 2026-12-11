package amber

import (
	"bytes"
	"io"
	"net/http"
	"strings"

	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Handlers is AmberController: /api/v1/amber. Same sign-in as the rest; the safety-link page is public.
type Handlers struct {
	Amber       *Service
	Connections *Connections
	Meetings    *Meetings
}

type memberRequest struct {
	MemberID string `json:"memberId"`
}

func (h *Handlers) Routes(mux *http.ServeMux) {
	const p = "/api/v1/amber"
	handle := func(pattern string, fn web.HandlerFunc) { mux.Handle(pattern, web.Handle(fn)) }
	me := func(r *http.Request) string { return web.Me(r).ID }
	id := func(r *http.Request) string { return r.PathValue("id") }
	noContent := func(w http.ResponseWriter, err error) error {
		if err != nil {
			return err
		}
		return web.NoContent(w)
	}
	reply := func(w http.ResponseWriter, v any, err error) error {
		if err != nil {
			return err
		}
		return web.JSON(w, v)
	}

	handle("GET "+p+"/profile", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Amber.Profile(r.Context(), me(r))
		return reply(w, v, err)
	})
	handle("PUT "+p+"/profile", func(w http.ResponseWriter, r *http.Request) error {
		var in ProfileInput
		if err := web.Decode(r, &in); err != nil {
			return err
		}
		v, err := h.Amber.Save(r.Context(), me(r), in)
		return reply(w, v, err)
	})
	handle("DELETE "+p+"/profile", func(w http.ResponseWriter, r *http.Request) error {
		return noContent(w, h.Amber.Leave(r.Context(), me(r)))
	})
	handle("GET "+p+"/suggestions", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Amber.Suggestions(r.Context(), me(r))
		return reply(w, v, err)
	})
	handle("POST "+p+"/suggestions/{memberId}/pass", func(w http.ResponseWriter, r *http.Request) error {
		return noContent(w, h.Amber.Decide(r.Context(), me(r), r.PathValue("memberId"), "PASS"))
	})
	handle("POST "+p+"/suggestions/{memberId}/hide", func(w http.ResponseWriter, r *http.Request) error {
		return noContent(w, h.Amber.Decide(r.Context(), me(r), r.PathValue("memberId"), "HIDE"))
	})

	handle("POST "+p+"/invitations", func(w http.ResponseWriter, r *http.Request) error {
		var body memberRequest
		if err := web.Decode(r, &body); err != nil {
			return err
		}
		v, err := h.Connections.Invite(r.Context(), me(r), body.MemberID)
		return reply(w, v, err)
	})
	handle("GET "+p+"/invitations", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Connections.Invitations(r.Context(), me(r))
		return reply(w, v, err)
	})
	handle("POST "+p+"/invitations/{id}/accept", func(w http.ResponseWriter, r *http.Request) error {
		return noContent(w, h.Connections.Respond(r.Context(), me(r), id(r), true))
	})
	handle("POST "+p+"/invitations/{id}/decline", func(w http.ResponseWriter, r *http.Request) error {
		return noContent(w, h.Connections.Respond(r.Context(), me(r), id(r), false))
	})
	handle("POST "+p+"/invitations/{id}/withdraw", func(w http.ResponseWriter, r *http.Request) error {
		return noContent(w, h.Connections.Withdraw(r.Context(), me(r), id(r)))
	})

	handle("GET "+p+"/connections", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Connections.Connections(r.Context(), me(r))
		return reply(w, v, err)
	})
	handle("GET "+p+"/connections/closed", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Connections.Closed(r.Context(), me(r))
		return reply(w, v, err)
	})
	handle("GET "+p+"/connections/{id}/messages", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Connections.Messages(r.Context(), me(r), id(r))
		return reply(w, v, err)
	})
	handle("POST "+p+"/connections/{id}/messages", func(w http.ResponseWriter, r *http.Request) error {
		var body struct {
			Body *string `json:"body"`
		}
		if err := web.Decode(r, &body); err != nil {
			return err
		}
		v, err := h.Connections.Send(r.Context(), me(r), id(r), body.Body)
		return reply(w, v, err)
	})
	handle("POST "+p+"/connections/{id}/leave", func(w http.ResponseWriter, r *http.Request) error {
		var body struct {
			Note *string `json:"note"`
		}
		if err := decodeOptional(r, &body); err != nil {
			return err
		}
		return noContent(w, h.Connections.Leave(r.Context(), me(r), id(r), body.Note))
	})

	handle("GET "+p+"/connections/{id}/meeting", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Meetings.Current(r.Context(), me(r), id(r))
		return reply(w, v, err)
	})
	handle("POST "+p+"/connections/{id}/meeting", func(w http.ResponseWriter, r *http.Request) error {
		var body struct {
			Place    *string `json:"place"`
			StartsAt *string `json:"startsAt"`
		}
		if err := web.Decode(r, &body); err != nil {
			return err
		}
		v, err := h.Meetings.Propose(r.Context(), me(r), id(r), body.Place, body.StartsAt)
		return reply(w, v, err)
	})
	handle("POST "+p+"/meetings/{id}/accept", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Meetings.Respond(r.Context(), me(r), id(r), true)
		return reply(w, v, err)
	})
	handle("POST "+p+"/meetings/{id}/decline", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Meetings.Respond(r.Context(), me(r), id(r), false)
		return reply(w, v, err)
	})
	handle("POST "+p+"/meetings/{id}/cancel", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Meetings.Cancel(r.Context(), me(r), id(r))
		return reply(w, v, err)
	})
	handle("POST "+p+"/meetings/{id}/safety-link", func(w http.ResponseWriter, r *http.Request) error {
		var body struct {
			CheckInBy *string `json:"checkInBy"`
		}
		if err := decodeOptional(r, &body); err != nil {
			return err
		}
		v, err := h.Meetings.SafetyLink(r.Context(), me(r), id(r), body.CheckInBy)
		return reply(w, v, err)
	})
	handle("POST "+p+"/meetings/{id}/check-in", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Meetings.CheckIn(r.Context(), me(r), id(r))
		return reply(w, v, err)
	})
	// Public: the trusted contact has no account. web.WithAccount lets this path through without a token.
	handle("GET "+p+"/safety-links/{token}", func(w http.ResponseWriter, r *http.Request) error {
		v, err := h.Meetings.Trusted(r.Context(), r.PathValue("token"))
		return reply(w, v, err)
	})

	handle("GET "+p+"/members/{memberId}/photos/{photoId}", func(w http.ResponseWriter, r *http.Request) error {
		b, err := h.Amber.Photo(r.Context(), me(r), r.PathValue("memberId"), r.PathValue("photoId"))
		if err != nil {
			return err
		}
		return web.PrivateJPEG(w, b)
	})
	handle("POST "+p+"/safety/block", func(w http.ResponseWriter, r *http.Request) error {
		var body memberRequest
		if err := web.Decode(r, &body); err != nil {
			return err
		}
		return noContent(w, h.Amber.Block(r.Context(), me(r), body.MemberID))
	})
	handle("POST "+p+"/safety/report", func(w http.ResponseWriter, r *http.Request) error {
		var body struct {
			MemberID string  `json:"memberId"`
			Reason   *string `json:"reason"`
			Note     *string `json:"note"`
		}
		if err := web.Decode(r, &body); err != nil {
			return err
		}
		return noContent(w, h.Amber.Report(r.Context(), me(r), body.MemberID, body.Reason, body.Note))
	})
}

// decodeOptional reads a JSON body that may be missing, like @RequestBody(required = false).
func decodeOptional(r *http.Request, v any) error {
	body, err := io.ReadAll(io.LimitReader(r.Body, 1<<20))
	if err != nil || strings.TrimSpace(string(body)) == "" {
		return nil
	}
	r.Body = io.NopCloser(bytes.NewReader(body))
	return web.Decode(r, v)
}
