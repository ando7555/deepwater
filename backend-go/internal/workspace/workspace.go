// Package workspace is the owner's AI workspace: tasks for the owner's AI roles from proposal to done, an activity
// log, the MCP tools the roles use, and the voice room (Java: com.deepwater.workspace).
//
// Rules that hold everywhere (REST and MCP alike): only the owner account sees or changes anything; only the owner
// approves, rejects, accepts or sends back (no tool offers those moves); an approval is bound to the exact task text;
// a task reaches review only with evidence; repeating a move changes nothing; owner moves carry the version the owner
// saw and a stale version is a 409.
package workspace

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"os"
	"slices"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// ---------------------------------------------------------------- status (Java: enum TaskStatus)

type Status string

const (
	Proposed   Status = "PROPOSED"
	Approved   Status = "APPROVED"
	Rejected   Status = "REJECTED"
	InProgress Status = "IN_PROGRESS"
	InReview   Status = "IN_REVIEW"
	Done       Status = "DONE"
)

// next is the whole state machine:
//
//	PROPOSED ─approve─► APPROVED ─start─► IN_PROGRESS ─evidence─► IN_REVIEW ─accept─► DONE
//	   └─reject─► REJECTED                    ▲                         │
//	                                          └────────send back────────┘
var next = map[Status][]Status{
	Proposed:   {Approved, Rejected},
	Approved:   {InProgress, Proposed},
	Rejected:   {},
	InProgress: {InReview},
	InReview:   {Done, InProgress},
	Done:       {},
}

func (s Status) CanMoveTo(t Status) bool { return slices.Contains(next[s], t) }

func parseStatus(s string) (Status, error) {
	st := Status(strings.ToUpper(strings.TrimSpace(s)))
	if _, ok := next[st]; !ok {
		return "", web.BadRequest("Unknown status: " + s + ".")
	}
	return st, nil
}

func (s Status) words() string { return strings.ReplaceAll(strings.ToLower(string(s)), "_", " ") }

// ---------------------------------------------------------------- roles (Java: AgentRoles)

type Role struct {
	ID        string   `json:"id"`
	Name      string   `json:"name"`
	Purpose   string   `json:"purpose"`
	Does      []string `json:"does"`
	DoesNot   []string `json:"doesNot"`
	HandsBack []string `json:"handsBack"`
	Tools     []string `json:"tools"`
}

type Roles struct{ all []Role }

// LoadRoles reads ai-workspace/roles.json. No role may have an approve tool: approving is a human step.
func LoadRoles(path string) (*Roles, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return nil, fmt.Errorf("workspace roles: %w", err)
	}
	var all []Role
	if err := json.Unmarshal(b, &all); err != nil {
		return nil, fmt.Errorf("workspace roles: %w", err)
	}
	for _, r := range all {
		for _, t := range r.Tools {
			if strings.Contains(t, "approve") {
				return nil, fmt.Errorf("role %s must not have an approve tool", r.ID)
			}
		}
	}
	return &Roles{all}, nil
}

func (r *Roles) All() []Role { return r.all }

func (r *Roles) Find(id string) *Role {
	for i := range r.all {
		if r.all[i].ID == id {
			return &r.all[i]
		}
	}
	return nil
}

func (r *Roles) Allows(roleID, tool string) bool {
	role := r.Find(roleID)
	return role != nil && slices.Contains(role.Tools, tool)
}

// ---------------------------------------------------------------- service (Java: WorkspaceService)

var Products = []string{"AI_FASHION", "AMBER", "ASK_DEEPWATER", "ECHO", "HARBOR", "PLATFORM"} // sorted

const (
	owner       = "owner"
	maxCriteria = 12
	maxList     = 200
	selectTasks = "select id,title,product,role_id,objective,acceptance_criteria,status,proposed_by,approved_hash," +
		"approved_at,evidence,version,created_at,updated_at from workspace_tasks"
)

// Actor is who acts: the owner in the workspace screen, or one AI role through MCP.
type Actor struct{ Name, RoleID string }

func OwnerActor() Actor         { return Actor{owner, ""} }
func Agent(roleID string) Actor { return Actor{"agent:" + roleID, roleID} }
func (a Actor) isOwner() bool   { return a.RoleID == "" }

type TaskInput struct {
	Title              string   `json:"title"`
	Product            string   `json:"product"`
	RoleID             string   `json:"roleId"`
	Objective          string   `json:"objective"`
	AcceptanceCriteria []string `json:"acceptanceCriteria"`
}

type Event struct {
	Actor  string  `json:"actor"`
	Action string  `json:"action"`
	Detail *string `json:"detail"`
	At     string  `json:"at"`
}

// TaskView keeps the Java record's field order, so the JSON matches.
type TaskView struct {
	ID                 string   `json:"id"`
	Title              string   `json:"title"`
	Product            string   `json:"product"`
	RoleID             string   `json:"roleId"`
	RoleName           string   `json:"roleName"`
	Objective          string   `json:"objective"`
	AcceptanceCriteria []string `json:"acceptanceCriteria"`
	Status             Status   `json:"status"`
	ProposedBy         string   `json:"proposedBy"`
	ApprovedAt         *string  `json:"approvedAt"`
	Evidence           *string  `json:"evidence"`
	Version            int      `json:"version"`
	CreatedAt          string   `json:"createdAt"`
	UpdatedAt          string   `json:"updatedAt"`
	Handoff            *string  `json:"handoff"`
	Events             []Event  `json:"events"`
}

type row struct {
	id, title, product, roleID, objective string
	criteria                              []string
	status                                Status
	proposedBy                            string
	approvedHash                          *string
	approvedAt                            *time.Time
	evidence                              *string
	version                               int
	createdAt, updatedAt                  time.Time
}

type Service struct {
	DB         *store.DB
	Roles      *Roles
	OwnerEmail string
}

func (s *Service) IsOwner(ctx context.Context, accountID string) (bool, error) {
	ownerEmail := strings.TrimSpace(s.OwnerEmail)
	if accountID == "" || ownerEmail == "" {
		return false, nil
	}
	emails, err := store.Strings(ctx, s.DB, "select email from accounts where id=$1", accountID)
	if err != nil {
		return false, err
	}
	return len(emails) > 0 && strings.EqualFold(ownerEmail, emails[0]), nil
}

func (s *Service) RequireOwner(ctx context.Context, accountID string) error {
	ok, err := s.IsOwner(ctx, accountID)
	if err != nil {
		return err
	}
	if !ok {
		return web.Forbidden("The AI workspace is only open to the owner account.")
	}
	return nil
}

func (s *Service) Tasks(ctx context.Context, accountID, status string) ([]TaskView, error) {
	if err := s.RequireOwner(ctx, accountID); err != nil {
		return nil, err
	}
	var rows []row
	var err error
	if strings.TrimSpace(status) == "" {
		rows, err = s.query(ctx, s.DB, selectTasks+fmt.Sprintf(" order by updated_at desc limit %d", maxList))
	} else {
		st, perr := parseStatus(status)
		if perr != nil {
			return nil, perr
		}
		rows, err = s.query(ctx, s.DB, selectTasks+fmt.Sprintf(" where status=$1 order by updated_at desc limit %d", maxList), string(st))
	}
	if err != nil {
		return nil, err
	}
	out := make([]TaskView, 0, len(rows))
	for _, r := range rows {
		out = append(out, s.view(r, []Event{}))
	}
	return out, nil
}

func (s *Service) Task(ctx context.Context, accountID, id string) (*TaskView, error) {
	if err := s.RequireOwner(ctx, accountID); err != nil {
		return nil, err
	}
	return s.taskIn(ctx, s.DB, id)
}

func (s *Service) taskIn(ctx context.Context, q store.Q, id string) (*TaskView, error) {
	r, err := s.load(ctx, q, id)
	if err != nil {
		return nil, err
	}
	events, err := s.events(ctx, q, id)
	if err != nil {
		return nil, err
	}
	v := s.view(*r, events)
	return &v, nil
}

// inTx runs one move as the owner account in a transaction and returns the task as it is afterwards.
func (s *Service) inTx(ctx context.Context, accountID, id string, fn func(q store.Q) (string, error)) (*TaskView, error) {
	if err := s.RequireOwner(ctx, accountID); err != nil {
		return nil, err
	}
	var out *TaskView
	err := s.DB.Tx(ctx, func(q store.Q) error {
		taskID, err := fn(q)
		if err != nil {
			return err
		}
		if taskID == "" {
			taskID = id
		}
		out, err = s.taskIn(ctx, q, taskID)
		return err
	})
	return out, err
}

func (s *Service) Propose(ctx context.Context, accountID string, actor Actor, in *TaskInput) (*TaskView, error) {
	return s.inTx(ctx, accountID, "", func(q store.Q) (string, error) {
		if !actor.isOwner() {
			if err := s.requireTool(actor, "workspace_propose_task"); err != nil {
				return "", err
			}
		}
		clean, err := s.validate(in)
		if err != nil {
			return "", err
		}
		id := web.NewUUID()
		now := time.Now()
		if _, err := q.Exec(ctx, "insert into workspace_tasks(id,title,product,role_id,objective,acceptance_criteria,status,"+
			"proposed_by,created_at,updated_at) values ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10)", id, clean.Title, clean.Product,
			clean.RoleID, clean.Objective, strings.Join(clean.AcceptanceCriteria, "\n"), string(Proposed), actor.Name, now, now); err != nil {
			return "", err
		}
		return id, s.log(ctx, q, id, actor, "PROPOSED", nil)
	})
}

// Edit changes the text. An approved task goes back to PROPOSED, because the approval was for the old text.
func (s *Service) Edit(ctx context.Context, accountID, id string, version int, in *TaskInput) (*TaskView, error) {
	return s.inTx(ctx, accountID, id, func(q store.Q) (string, error) {
		r, err := s.load(ctx, q, id)
		if err != nil {
			return "", err
		}
		if err := checkVersion(r, version); err != nil {
			return "", err
		}
		if r.status != Proposed && r.status != Approved {
			return "", web.Conflict("Only a proposed or approved task can be edited.")
		}
		clean, err := s.validate(in)
		if err != nil {
			return "", err
		}
		changed := hashInput(*clean) != hashRow(r)
		nextStatus := r.status
		if changed && r.status == Approved {
			nextStatus = Proposed
		}
		var approvedHash *string
		var approvedAt *time.Time
		if nextStatus != Proposed {
			approvedHash, approvedAt = r.approvedHash, r.approvedAt
		}
		if _, err := q.Exec(ctx, "update workspace_tasks set title=$1,product=$2,role_id=$3,objective=$4,acceptance_criteria=$5,"+
			"status=$6,approved_hash=$7,approved_at=$8,version=version+1,updated_at=$9 where id=$10",
			clean.Title, clean.Product, clean.RoleID, clean.Objective, strings.Join(clean.AcceptanceCriteria, "\n"),
			string(nextStatus), approvedHash, approvedAt, time.Now(), id); err != nil {
			return "", err
		}
		var detail *string
		if nextStatus != r.status {
			detail = text.Ptr("Approval removed: the text changed.")
		}
		return id, s.log(ctx, q, id, OwnerActor(), "EDITED", detail)
	})
}

func (s *Service) Approve(ctx context.Context, accountID, id string, version int) (*TaskView, error) {
	return s.inTx(ctx, accountID, id, func(q store.Q) (string, error) {
		r, err := s.load(ctx, q, id)
		if err != nil || r.status == Approved {
			return id, err
		}
		if err := checkVersion(r, version); err != nil {
			return "", err
		}
		if err := s.move(ctx, q, r, Approved, OwnerActor(), "APPROVED", nil); err != nil {
			return "", err
		}
		_, err = q.Exec(ctx, "update workspace_tasks set approved_hash=$1, approved_at=$2 where id=$3", hashRow(r), time.Now(), id)
		return id, err
	})
}

func (s *Service) Reject(ctx context.Context, accountID, id string, version int, reason string) (*TaskView, error) {
	return s.ownerMove(ctx, accountID, id, version, Rejected, "REJECTED", trim(reason, 1000))
}

func (s *Service) Accept(ctx context.Context, accountID, id string, version int) (*TaskView, error) {
	return s.ownerMove(ctx, accountID, id, version, Done, "ACCEPTED", nil)
}

func (s *Service) SendBack(ctx context.Context, accountID, id string, version int, note string) (*TaskView, error) {
	return s.ownerMove(ctx, accountID, id, version, InProgress, "SENT_BACK", trim(note, 1000))
}

// Start: the owner or the task's own role starts approved work. The approval must still match the text.
func (s *Service) Start(ctx context.Context, accountID string, actor Actor, id string) (*TaskView, error) {
	return s.inTx(ctx, accountID, id, func(q store.Q) (string, error) {
		r, err := s.load(ctx, q, id)
		if err != nil {
			return "", err
		}
		if !actor.isOwner() {
			if err := s.requireOwnTask(actor, r, "workspace_start_task"); err != nil {
				return "", err
			}
		}
		if r.status == InProgress {
			return id, nil
		}
		if r.status == Approved && (r.approvedHash == nil || hashRow(r) != *r.approvedHash) {
			return "", web.Conflict("The task changed after it was approved. Ask the owner to approve it again.")
		}
		return id, s.move(ctx, q, r, InProgress, actor, "STARTED", nil)
	})
}

// SubmitEvidence hands work in for the owner's review. Nobody can skip review.
func (s *Service) SubmitEvidence(ctx context.Context, accountID string, actor Actor, id, evidence string) (*TaskView, error) {
	return s.inTx(ctx, accountID, id, func(q store.Q) (string, error) {
		r, err := s.load(ctx, q, id)
		if err != nil {
			return "", err
		}
		if !actor.isOwner() {
			if err := s.requireOwnTask(actor, r, "workspace_submit_evidence"); err != nil {
				return "", err
			}
		}
		clean := trim(evidence, 4000)
		if clean == nil || text.Len(*clean) < 10 {
			return "", web.BadRequest("Add the evidence: the pull request link and the test result lines that show it works.")
		}
		if r.status == InReview && r.evidence != nil && *clean == *r.evidence {
			return id, nil
		}
		if err := s.move(ctx, q, r, InReview, actor, "SUBMITTED", clean); err != nil {
			return "", err
		}
		_, err = q.Exec(ctx, "update workspace_tasks set evidence=$1 where id=$2", *clean, id)
		return id, err
	})
}

func (s *Service) ownerMove(ctx context.Context, accountID, id string, version int, target Status, action string, detail *string) (*TaskView, error) {
	return s.inTx(ctx, accountID, id, func(q store.Q) (string, error) {
		r, err := s.load(ctx, q, id)
		if err != nil || r.status == target {
			return id, err
		}
		if err := checkVersion(r, version); err != nil {
			return "", err
		}
		return id, s.move(ctx, q, r, target, OwnerActor(), action, detail)
	})
}

func (s *Service) move(ctx context.Context, q store.Q, r *row, target Status, actor Actor, action string, detail *string) error {
	if !r.status.CanMoveTo(target) {
		return web.Conflict("A " + r.status.words() + " task cannot move to " + target.words() + ".")
	}
	tag, err := q.Exec(ctx, "update workspace_tasks set status=$1, version=version+1, updated_at=$2 where id=$3 and version=$4",
		string(target), time.Now(), r.id, r.version)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return web.Conflict("Someone changed this task a moment ago. Reload it and try again.")
	}
	return s.log(ctx, q, r.id, actor, action, detail)
}

func (s *Service) requireTool(actor Actor, tool string) error {
	if s.Roles.Find(actor.RoleID) == nil {
		return web.BadRequest("Unknown role: " + actor.RoleID + ".")
	}
	if !s.Roles.Allows(actor.RoleID, tool) {
		return web.Forbidden("The " + actor.RoleID + " role may not use " + tool + ".")
	}
	return nil
}

func (s *Service) requireOwnTask(actor Actor, r *row, tool string) error {
	if err := s.requireTool(actor, tool); err != nil {
		return err
	}
	if r.roleID != actor.RoleID {
		return web.Forbidden("This task belongs to the " + r.roleID + " role.")
	}
	return nil
}

func checkVersion(r *row, version int) error {
	if r.version != version {
		return web.Conflict("Someone changed this task a moment ago. Reload it and try again.")
	}
	return nil
}

func (s *Service) validate(in *TaskInput) (*TaskInput, error) {
	if in == nil {
		return nil, web.BadRequest("Send the task.")
	}
	title := trim(in.Title, 120)
	if title == nil {
		return nil, web.BadRequest("Give the task a title.")
	}
	product := strings.ToUpper(strings.TrimSpace(in.Product))
	if !slices.Contains(Products, product) {
		return nil, web.BadRequest("Product must be one of " + strings.Join(Products, ", ") + ".")
	}
	roleID := strings.TrimSpace(in.RoleID)
	if s.Roles.Find(roleID) == nil {
		ids := make([]string, 0, len(s.Roles.all))
		for _, r := range s.Roles.all {
			ids = append(ids, r.ID)
		}
		return nil, web.BadRequest("Pick one of the roles: " + strings.Join(ids, ", ") + ".")
	}
	objective := trim(in.Objective, 2000)
	if objective == nil {
		return nil, web.BadRequest("Say what the task should achieve.")
	}
	criteria := []string{}
	for _, c := range in.AcceptanceCriteria {
		if t := trim(strings.ReplaceAll(c, "\n", " "), 500); t != nil {
			criteria = append(criteria, *t)
		}
	}
	if len(criteria) == 0 {
		return nil, web.BadRequest("Add at least one acceptance criterion.")
	}
	if len(criteria) > maxCriteria {
		return nil, web.BadRequest(fmt.Sprintf("Keep it to %d acceptance criteria or split the task.", maxCriteria))
	}
	return &TaskInput{*title, product, roleID, *objective, criteria}, nil
}

// trim is Java's strip() then cut to max UTF-16 units; blank is nil.
func trim(s string, max int) *string {
	t := strings.TrimSpace(s)
	if t == "" {
		return nil
	}
	if text.Len(t) > max {
		t = text.Truncate(t, max)
	}
	return &t
}

func (s *Service) view(r row, events []Event) TaskView {
	roleName := r.roleID
	if role := s.Roles.Find(r.roleID); role != nil {
		roleName = role.Name
	}
	var handoff *string
	if r.status == Approved || r.status == InProgress {
		handoff = text.Ptr(Handoff(r.id, r.title, r.product, r.roleID, r.objective, r.criteria, roleName))
	}
	return TaskView{r.id, r.title, r.product, r.roleID, roleName, r.objective, r.criteria, r.status, r.proposedBy,
		text.InstantPtr(r.approvedAt), r.evidence, r.version, text.Instant(r.createdAt), text.Instant(r.updatedAt), handoff, events}
}

// Handoff is the text the owner pastes into Claude Code: the deepwater-developer feature command with the whole task.
func Handoff(id, title, product, roleID, objective string, criteria []string, roleName string) string {
	var b strings.Builder
	fmt.Fprintf(&b, "/deepwater-developer:feature %s\n\nWorkspace task %s (%s), working as the %s agent (%s).\n"+
		"Objective: %s\nAcceptance criteria:\n", title, id, product, roleName, roleID, objective)
	for _, c := range criteria {
		b.WriteString("- " + c + "\n")
	}
	fmt.Fprintf(&b, "\nBefore you change code, call the Deepwater MCP tool workspace_start_task with taskId %s and roleId %s. "+
		"When the pull request is open, call workspace_submit_evidence with the pull request link and the test result lines. "+
		"Do not merge or deploy.", id, roleID)
	return b.String()
}

func (s *Service) load(ctx context.Context, q store.Q, id string) (*row, error) {
	rows, err := s.query(ctx, q, selectTasks+" where id=$1", id)
	if err != nil {
		return nil, err
	}
	if len(rows) == 0 {
		return nil, web.NotFound("No such workspace task.")
	}
	return &rows[0], nil
}

func (s *Service) query(ctx context.Context, q store.Q, sql string, args ...any) ([]row, error) {
	rs, err := q.Query(ctx, sql, args...)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rs, func(rs pgx.CollectableRow) (row, error) {
		var r row
		var criteria, status string
		err := rs.Scan(&r.id, &r.title, &r.product, &r.roleID, &r.objective, &criteria, &status, &r.proposedBy,
			&r.approvedHash, &r.approvedAt, &r.evidence, &r.version, &r.createdAt, &r.updatedAt)
		r.criteria = strings.Split(criteria, "\n")
		r.status = Status(status)
		return r, err
	})
}

func (s *Service) events(ctx context.Context, q store.Q, taskID string) ([]Event, error) {
	rs, err := q.Query(ctx, "select actor, action, detail, created_at from workspace_events where task_id=$1 order by created_at, id", taskID)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rs, func(rs pgx.CollectableRow) (Event, error) {
		var e Event
		var at time.Time
		err := rs.Scan(&e.Actor, &e.Action, &e.Detail, &at)
		e.At = text.Instant(at)
		return e, err
	})
}

func (s *Service) log(ctx context.Context, q store.Q, taskID string, actor Actor, action string, detail *string) error {
	_, err := q.Exec(ctx, "insert into workspace_events(id, task_id, actor, action, detail, created_at) values ($1,$2,$3,$4,$5,$6)",
		web.NewUUID(), taskID, actor.Name, action, detail, time.Now())
	return err
}

func hashRow(r *row) string {
	return hashInput(TaskInput{r.title, r.product, r.roleID, r.objective, r.criteria})
}

func hashInput(t TaskInput) string {
	parts := append([]string{t.Title, t.Product, t.RoleID, t.Objective}, t.AcceptanceCriteria...)
	sum := sha256.Sum256([]byte(strings.Join(parts, "\x00")))
	return hex.EncodeToString(sum[:])
}
