package platform

import (
	"context"
	"strings"
	"time"

	"github.com/jackc/pgx/v5/pgtype"

	"github.com/ando7555/deepwater/backend-go/internal/store"
)

// Accounts is AccountService: a copy of everything Deepwater keeps about a person, and signing out everywhere.
type Accounts struct{ DB *store.DB }

// ownTables are keyed by account_id and exported whole (minus secrets).
var ownTables = []string{"person_profiles", "person_languages", "echo_learner_profiles", "echo_cards", "echo_skill_states",
	"echo_attempts", "echo_audio_attempts", "exam_attempts", "harbor_profiles", "harbor_applications", "harbor_move_plans",
	"harbor_move_steps", "amber_profiles", "assistant_consents"}

// Ordered is a JSON object that keeps its keys in insertion order, like Java's LinkedHashMap.
type Ordered = store.Ordered

// Export returns everything stored about this account. Left out: password hash, tokens, photo pixels, other people's
// account ids.
func (a *Accounts) Export(ctx context.Context, accountID string) (*Ordered, error) {
	out := &Ordered{}
	out.Set("exportedAt", time.Now().UTC().Format(time.RFC3339Nano))
	acc, err := exportRows(ctx, a.DB, "select id, name, email, email_verified, created_at from accounts where id=$1", accountID)
	if err != nil {
		return nil, err
	}
	if len(acc) > 0 {
		out.Set("account", acc[0])
	}
	for _, t := range ownTables {
		rows, err := exportRows(ctx, a.DB, "select * from "+t+" where account_id=$1", accountID)
		if err != nil {
			return nil, err
		}
		out.Set(t, rows)
	}
	more := []struct{ key, sql string }{
		{"person_photos", "select id, position, content_type, created_at from person_photos where account_id=$1 order by position"},
		{"amber_invitations", `select i.id, i.status, i.created_at, i.responded_at, i.ended_at,
			case when i.sender_id=$1 then 'SENT' else 'RECEIVED' end as direction, p.member_id as other_member_id
			from amber_invitations i left join amber_profiles p on p.account_id = case when i.sender_id=$1 then i.recipient_id else i.sender_id end
			where i.sender_id=$1 or i.recipient_id=$1`},
		{"amber_messages_written", "select invitation_id, body, created_at from amber_messages where sender_id=$1 order by created_at"},
		{"amber_blocks_made", `select p.member_id as blocked_member_id, b.created_at from amber_blocks b
			left join amber_profiles p on p.account_id=b.blocked_id where b.blocker_id=$1`},
		{"amber_reports_filed", "select r.reason, r.note, r.status, r.created_at from amber_reports r where r.reporter_id=$1"},
	}
	for _, m := range more {
		rows, err := exportRows(ctx, a.DB, m.sql, accountID)
		if err != nil {
			return nil, err
		}
		out.Set(m.key, rows)
	}
	return out, nil
}

// SignOutEverywhere ends every session of the account, including the current one.
func (a *Accounts) SignOutEverywhere(ctx context.Context, accountID string) (int, error) {
	tag, err := a.DB.Exec(ctx, "delete from user_sessions where account_id=$1", accountID)
	return int(tag.RowsAffected()), err
}

const dateOID = 1082

// exportRows returns rows as ordered maps: dates as ISO text; secrets, binary data and account ids skipped.
func exportRows(ctx context.Context, q store.Q, sql string, args ...any) ([]*Ordered, error) {
	rows, err := q.Query(ctx, sql, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	fields := rows.FieldDescriptions()
	out := []*Ordered{}
	for rows.Next() {
		values, err := rows.Values()
		if err != nil {
			return nil, err
		}
		row := &Ordered{}
		for i, f := range fields {
			key := strings.ToLower(f.Name)
			if key == "password_hash" || key == "token" || key == "account_id" {
				continue
			}
			switch v := values[i].(type) {
			case []byte:
				continue
			case time.Time:
				if f.DataTypeOID == dateOID {
					row.Set(key, v.Format("2006-01-02"))
				} else {
					row.Set(key, v.UTC().Format(time.RFC3339Nano))
				}
			case pgtype.Numeric:
				f, _ := v.Float64Value()
				row.Set(key, f.Float64)
			default:
				row.Set(key, v)
			}
		}
		out = append(out, row)
	}
	return out, rows.Err()
}
