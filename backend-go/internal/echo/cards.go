package echo

import (
	"context"
	"strconv"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Cards is EchoCardService: phrase cards on a calm Leitner schedule. A miss moves a card back one box, never to
// the start, so a bad day never wipes out progress.
type Cards struct{ DB *store.DB }

// Grade is how a review went.
type Grade string

const (
	Missed Grade = "MISSED"
	Close  Grade = "CLOSE"
	Knew   Grade = "KNEW"
)

// BoxIntervalDays: days until the next review for each box; box 0 is due straight away.
var BoxIntervalDays = []int{0, 1, 3, 7, 14, 30}

const (
	maxCards    = 500
	maxBatch    = 100
	maxSide     = 300
	cardColumns = "id,front,back,lesson_id,review_box,next_review_at,miss_count,last_miss"
)

func (c *Cards) List(ctx context.Context, accountID string) ([]EchoCard, error) {
	lang, err := languageCode(ctx, c.DB, accountID)
	if err != nil {
		return nil, err
	}
	rows, err := c.DB.Query(ctx, "select "+cardColumns+" from echo_cards where account_id=$1 and language_code=$2 order by next_review_at, created_at", accountID, lang)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, scanCard(time.Now()))
}

func (c *Cards) Save(ctx context.Context, accountID, front, back string, lessonID *string) (*EchoCard, error) {
	f, err := side(front, "Write the phrase")
	if err != nil {
		return nil, err
	}
	b, err := side(back, "Write what the phrase means")
	if err != nil {
		return nil, err
	}
	var out *EchoCard
	err = c.DB.Tx(ctx, func(q store.Q) error {
		if err := requireRoom(ctx, q, accountID, 1); err != nil {
			return err
		}
		var lesson *string
		if lessonID != nil && strings.TrimSpace(*lessonID) != "" {
			n, err := store.Count(ctx, q, "select count(*) from echo_lessons where id=$1 and review_status='PUBLISHED'", *lessonID)
			if err != nil {
				return err
			}
			if n == 0 {
				return web.NotFound("Lesson not found.")
			}
			lesson = lessonID
		}
		lang, err := languageCode(ctx, q, accountID)
		if err != nil {
			return err
		}
		id, err := insertCard(ctx, q, accountID, lang, f, b, lesson)
		if err != nil {
			return err
		}
		out, err = find(ctx, q, accountID, id)
		return err
	})
	return out, err
}

// SaveAll saves a pasted list; every pair is checked first, so a bad line saves nothing.
func (c *Cards) SaveAll(ctx context.Context, accountID string, inputs []CardInput) ([]EchoCard, error) {
	if len(inputs) == 0 || len(inputs) > maxBatch {
		return nil, web.BadRequest("Add 1–100 cards at a time.")
	}
	clean := make([]CardInput, len(inputs))
	for i, in := range inputs {
		line := "Line " + strconv.Itoa(i+1) + ": "
		f, err := side(in.Front, line+"write the phrase")
		if err != nil {
			return nil, err
		}
		b, err := side(in.Back, line+"write what it means")
		if err != nil {
			return nil, err
		}
		clean[i] = CardInput{f, b}
	}
	var out []EchoCard
	err := c.DB.Tx(ctx, func(q store.Q) error {
		if err := requireRoom(ctx, q, accountID, len(clean)); err != nil {
			return err
		}
		lang, err := languageCode(ctx, q, accountID)
		if err != nil {
			return err
		}
		for _, in := range clean {
			id, err := insertCard(ctx, q, accountID, lang, in.Front, in.Back, nil)
			if err != nil {
				return err
			}
			card, err := find(ctx, q, accountID, id)
			if err != nil {
				return err
			}
			out = append(out, *card)
		}
		return nil
	})
	return out, err
}

// Review applies a grade: KNEW up one box, CLOSE keeps the box and returns tomorrow, MISSED down one box.
func (c *Cards) Review(ctx context.Context, accountID, cardID string, grade Grade, answer *string) (*EchoCard, error) {
	var out *EchoCard
	err := c.DB.Tx(ctx, func(q store.Q) error {
		cur, err := find(ctx, q, accountID, cardID)
		if err != nil {
			return err
		}
		box := cur.Box
		switch grade {
		case Knew:
			box = min(box+1, len(BoxIntervalDays)-1)
		case Missed:
			box = max(box-1, 0)
		}
		days := BoxIntervalDays[box]
		if grade == Close {
			days = 1
		}
		next := time.Now().Add(time.Duration(days) * 24 * time.Hour)
		if grade == Missed {
			var miss *string
			if answer != nil && strings.TrimSpace(*answer) != "" {
				m := text.Truncate(strings.TrimSpace(*answer), maxSide)
				miss = &m
			}
			_, err = q.Exec(ctx, `update echo_cards set review_box=$1, next_review_at=$2, reviewed_at=current_timestamp, miss_count=miss_count+1,
				last_miss=coalesce($3, last_miss) where id=$4 and account_id=$5`, box, next, miss, cardID, accountID)
		} else {
			_, err = q.Exec(ctx, "update echo_cards set review_box=$1, next_review_at=$2, reviewed_at=current_timestamp where id=$3 and account_id=$4",
				box, next, cardID, accountID)
		}
		if err != nil {
			return err
		}
		out, err = find(ctx, q, accountID, cardID)
		return err
	})
	return out, err
}

func (c *Cards) Delete(ctx context.Context, accountID, cardID string) (bool, error) {
	tag, err := c.DB.Exec(ctx, "delete from echo_cards where id=$1 and account_id=$2", cardID, accountID)
	if err != nil {
		return false, err
	}
	if tag.RowsAffected() != 1 {
		return false, web.NotFound("Card not found.")
	}
	return true, nil
}

func requireRoom(ctx context.Context, q store.Q, accountID string, adding int) error {
	n, err := store.Count(ctx, q, "select count(*) from echo_cards where account_id=$1", accountID)
	if err != nil {
		return err
	}
	if n+adding > maxCards {
		return web.Conflict("You can keep up to 500 cards. Delete a few before adding more.")
	}
	return nil
}

func insertCard(ctx context.Context, q store.Q, accountID, lang, front, back string, lessonID *string) (string, error) {
	id := web.NewUUID()
	_, err := q.Exec(ctx, "insert into echo_cards(id,account_id,language_code,front,back,lesson_id,review_box,next_review_at) values($1,$2,$3,$4,$5,$6,0,$7)",
		id, accountID, lang, front, back, lessonID, time.Now())
	return id, err
}

func find(ctx context.Context, q store.Q, accountID, cardID string) (*EchoCard, error) {
	rows, err := q.Query(ctx, "select "+cardColumns+" from echo_cards where id=$1 and account_id=$2", cardID, accountID)
	if err != nil {
		return nil, err
	}
	card, err := pgx.CollectOneRow(rows, scanCard(time.Now()))
	if err == pgx.ErrNoRows {
		return nil, web.NotFound("Card not found.")
	}
	return &card, err
}

func languageCode(ctx context.Context, q store.Q, accountID string) (string, error) {
	var lang string
	err := q.QueryRow(ctx, "select language_code from echo_learner_profiles where account_id=$1", accountID).Scan(&lang)
	if err == pgx.ErrNoRows {
		return "", web.Conflict("Set up your Echo profile first.")
	}
	return lang, err
}

func side(value, message string) (string, error) {
	clean := strings.TrimSpace(value)
	if clean == "" || text.Len(clean) > maxSide {
		return "", web.BadRequest(message + " in 1–300 characters.")
	}
	return clean, nil
}

func scanCard(now time.Time) pgx.RowToFunc[EchoCard] {
	return func(r pgx.CollectableRow) (EchoCard, error) {
		var c EchoCard
		var next time.Time
		err := r.Scan(&c.ID, &c.Front, &c.Back, &c.LessonID, &c.Box, &next, &c.MissCount, &c.LastMiss)
		c.NextReviewAt = text.Instant(next)
		c.Due = !next.After(now)
		return c, err
	}
}
