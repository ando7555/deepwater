package harbor

import (
	"context"
	"strings"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

var applicationStatuses = map[string]bool{"SAVED": true, "APPLIED": true, "INTERVIEW": true, "OFFER": true, "REJECTED": true, "WITHDRAWN": true}

// Applications is ApplicationService: the person's own application tracker.
type Applications struct {
	DB      *store.DB
	Catalog *Catalog
}

type Application struct {
	Job       JobView `json:"job"`
	Status    string  `json:"status"`
	Note      *string `json:"note"`
	CreatedAt string  `json:"createdAt"`
	UpdatedAt string  `json:"updatedAt"`
}

// Track saves a status; a missing note keeps the saved one, an empty note clears it.
func (a *Applications) Track(ctx context.Context, accountID, jobID string, status, note *string) (*Application, error) {
	job, err := a.Catalog.Find(ctx, jobID)
	if err != nil {
		return nil, err
	}
	if job == nil {
		return nil, web.NotFound("This posting is no longer available.")
	}
	s := "SAVED"
	if status != nil {
		s = *status
	}
	if !applicationStatuses[s] {
		return nil, web.BadRequest("Unknown application status.")
	}
	var clean *string
	if note != nil && strings.TrimSpace(*note) != "" {
		v := strings.TrimSpace(*note)
		if jlen(v) > 1000 {
			return nil, web.BadRequest("Keep the note under 1000 characters.")
		}
		clean = &v
	}
	keepNote := note == nil
	_, err = a.DB.Exec(ctx, `insert into harbor_applications(id,account_id,job_id,status,note) values($1,$2,$3,$4,$5)
		on conflict (account_id, job_id) do update set status=excluded.status,
		note=case when $6 then harbor_applications.note else excluded.note end, updated_at=current_timestamp`,
		web.NewUUID(), accountID, jobID, s, clean, keepNote)
	if err != nil {
		return nil, err
	}
	list, err := a.List(ctx, accountID)
	if err != nil {
		return nil, err
	}
	for i := range list {
		if list[i].Job.ID == jobID {
			return &list[i], nil
		}
	}
	return nil, web.NotFound("This posting is no longer available.")
}

func (a *Applications) Remove(ctx context.Context, accountID, jobID string) error {
	_, err := a.DB.Exec(ctx, "delete from harbor_applications where account_id=$1 and job_id=$2", accountID, jobID)
	return err
}

func (a *Applications) List(ctx context.Context, accountID string) ([]Application, error) {
	rows, err := a.DB.Query(ctx, "select "+jobColumns+`, a.status, a.note, a.created_at, a.updated_at from harbor_applications a
		join harbor_jobs j on j.id=a.job_id where a.account_id=$1 order by a.updated_at desc`, accountID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Application{}
	for rows.Next() {
		var app Application
		var created, updated time.Time
		job, err := scanJob(rows, &app.Status, &app.Note, &created, &updated)
		if err != nil {
			return nil, err
		}
		app.Job, app.CreatedAt, app.UpdatedAt = view(job), instant(created), instant(updated)
		out = append(out, app)
	}
	return out, rows.Err()
}

func (a *Applications) statusesByJob(ctx context.Context, accountID string) (map[string]string, error) {
	rows, err := a.DB.Query(ctx, "select job_id, status from harbor_applications where account_id=$1", accountID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]string{}
	for rows.Next() {
		var id, s string
		if err := rows.Scan(&id, &s); err != nil {
			return nil, err
		}
		out[id] = s
	}
	return out, rows.Err()
}
