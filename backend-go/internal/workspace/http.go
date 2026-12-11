package workspace

import (
	"net/http"

	"github.com/ando7555/deepwater/backend-go/internal/assistant"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Handler is the owner's workspace screen, the only door that can approve, reject, accept or send back. AI roles
// reach the workspace through the MCP tools instead.
type Handler struct {
	Workspace *Service
	Voice     *Voice
}

type moveRequest struct {
	Version *int   `json:"version"`
	Note    string `json:"note"`
}

type editRequest struct {
	Version *int       `json:"version"`
	Task    *TaskInput `json:"task"`
}

type talkRequest struct {
	Messages []*assistant.ChatMessage `json:"messages"`
	Text     string                   `json:"text"`
}

func version(v *int) (int, error) {
	if v == nil {
		return 0, web.BadRequest("Send the task version you saw, so a stale screen cannot overwrite a newer change.")
	}
	return *v, nil
}

// ownerOnly wraps a handler with the OWNER role check (Java: @PreAuthorize("hasRole('OWNER')")).
func ownerOnly(fn func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error)) http.Handler {
	return web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		me, err := web.Require(r, web.Owner)
		if err != nil {
			return err
		}
		out, err := fn(w, r, me)
		if err != nil || out == nil {
			return err
		}
		return web.JSON(w, out)
	})
}

// move reads a moveRequest body and runs one owner move with its version.
func move(fn func(r *http.Request, me *web.Account, version int, note string) (any, error)) http.Handler {
	return ownerOnly(func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error) {
		var body moveRequest
		if err := web.Decode(r, &body); err != nil {
			return nil, err
		}
		v, err := version(body.Version)
		if err != nil {
			return nil, err
		}
		return fn(r, me, v, body.Note)
	})
}

func (h Handler) Routes(mux *http.ServeMux) {
	ws, voice := h.Workspace, h.Voice
	const base = "/api/v1/workspace"
	mux.Handle("POST "+base+"/roles/{roleId}/talk", ownerOnly(func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error) {
		var body talkRequest
		if r.ContentLength != 0 {
			if err := web.Decode(r, &body); err != nil {
				return nil, err
			}
		}
		return voice.Talk(r.Context(), me.ID, r.PathValue("roleId"), body.Messages, body.Text)
	}))
	mux.Handle("GET "+base+"/roles/{roleId}/talk", ownerOnly(func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error) {
		turns, err := voice.Conversation(r.Context(), me.ID, r.PathValue("roleId"))
		if err != nil {
			return nil, err
		}
		return map[string]any{"turns": turns}, nil
	}))
	// Java had no @PreAuthorize here; the service's owner check still applies.
	mux.Handle("DELETE "+base+"/roles/{roleId}/talk", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		if err := voice.Forget(r.Context(), web.Me(r).ID, r.PathValue("roleId")); err != nil {
			return err
		}
		return web.NoContent(w)
	}))
	mux.Handle("GET "+base+"/access", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		return web.JSON(w, map[string]bool{"owner": web.Me(r).Has(web.Owner)})
	}))
	mux.Handle("GET "+base+"/roles", ownerOnly(func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error) {
		if err := ws.RequireOwner(r.Context(), me.ID); err != nil {
			return nil, err
		}
		return ws.Roles.All(), nil
	}))
	mux.Handle("GET "+base+"/tasks", ownerOnly(func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error) {
		return ws.Tasks(r.Context(), me.ID, r.URL.Query().Get("status"))
	}))
	mux.Handle("GET "+base+"/tasks/{id}", ownerOnly(func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error) {
		return ws.Task(r.Context(), me.ID, r.PathValue("id"))
	}))
	mux.Handle("POST "+base+"/tasks", ownerOnly(func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error) {
		var in TaskInput
		if err := web.Decode(r, &in); err != nil {
			return nil, err
		}
		return ws.Propose(r.Context(), me.ID, OwnerActor(), &in)
	}))
	mux.Handle("PUT "+base+"/tasks/{id}", ownerOnly(func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error) {
		var body editRequest
		if err := web.Decode(r, &body); err != nil {
			return nil, err
		}
		v, err := version(body.Version)
		if err != nil {
			return nil, err
		}
		return ws.Edit(r.Context(), me.ID, r.PathValue("id"), v, body.Task)
	}))
	mux.Handle("POST "+base+"/tasks/{id}/approve", move(func(r *http.Request, me *web.Account, v int, _ string) (any, error) {
		return ws.Approve(r.Context(), me.ID, r.PathValue("id"), v)
	}))
	mux.Handle("POST "+base+"/tasks/{id}/reject", move(func(r *http.Request, me *web.Account, v int, note string) (any, error) {
		return ws.Reject(r.Context(), me.ID, r.PathValue("id"), v, note)
	}))
	mux.Handle("POST "+base+"/tasks/{id}/accept", move(func(r *http.Request, me *web.Account, v int, _ string) (any, error) {
		return ws.Accept(r.Context(), me.ID, r.PathValue("id"), v)
	}))
	mux.Handle("POST "+base+"/tasks/{id}/send-back", move(func(r *http.Request, me *web.Account, v int, note string) (any, error) {
		return ws.SendBack(r.Context(), me.ID, r.PathValue("id"), v, note)
	}))
	mux.Handle("POST "+base+"/tasks/{id}/start", ownerOnly(func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error) {
		return ws.Start(r.Context(), me.ID, OwnerActor(), r.PathValue("id"))
	}))
	mux.Handle("POST "+base+"/tasks/{id}/evidence", ownerOnly(func(w http.ResponseWriter, r *http.Request, me *web.Account) (any, error) {
		var body moveRequest
		if err := web.Decode(r, &body); err != nil {
			return nil, err
		}
		return ws.SubmitEvidence(r.Context(), me.ID, OwnerActor(), r.PathValue("id"), body.Note)
	}))
}
