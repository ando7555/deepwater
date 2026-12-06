package platform

import (
	"bytes"
	"context"
	"image"
	"image/color"
	"image/jpeg"
	"math"

	_ "image/gif" // register decoders: Go finds them by the file's magic bytes
	_ "image/png"

	_ "golang.org/x/image/bmp"
	"golang.org/x/image/draw"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Photo is a reference to one profile photo. The image itself is fetched through a route that checks who asks.
type Photo struct {
	ID       string `json:"id"`
	Position int    `json:"position"`
}

// Photos is PersonPhotoService: up to 4 photos, re-encoded as JPEG (which drops EXIF data such as GPS position).
type Photos struct{ DB *store.DB }

const (
	MaxPhotos = 4
	maxSide   = 1080
	minSide   = 200
	maxPixels = 40_000_000
)

func (p *Photos) List(ctx context.Context, accountID string) ([]Photo, error) {
	rows, err := p.DB.Query(ctx, "select id, position from person_photos where account_id=$1 order by position, created_at", accountID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Photo{}
	for rows.Next() {
		var ph Photo
		if err := rows.Scan(&ph.ID, &ph.Position); err != nil {
			return nil, err
		}
		out = append(out, ph)
	}
	return out, rows.Err()
}

func (p *Photos) Add(ctx context.Context, accountID string, upload []byte) (*Photo, error) {
	var photo *Photo
	err := p.DB.Tx(ctx, func(q store.Q) error {
		n, err := store.Count(ctx, q, "select count(*) from person_photos where account_id=$1", accountID)
		if err != nil {
			return err
		}
		if n >= MaxPhotos {
			return web.BadRequest("You can have up to 4 photos. Remove one first.")
		}
		jpg, err := Reencode(upload, maxSide)
		if err != nil {
			return err
		}
		var last int
		if err := q.QueryRow(ctx, "select coalesce(max(position), -1) from person_photos where account_id=$1", accountID).Scan(&last); err != nil {
			return err
		}
		photo = &Photo{ID: web.NewUUID(), Position: last + 1}
		_, err = q.Exec(ctx, "insert into person_photos(id,account_id,position,content_type,bytes) values($1,$2,$3,'image/jpeg',$4)", photo.ID, accountID, photo.Position, jpg)
		return err
	})
	return photo, err
}

func (p *Photos) Remove(ctx context.Context, accountID, photoID string) error {
	return p.DB.Tx(ctx, func(q store.Q) error {
		tag, err := q.Exec(ctx, "delete from person_photos where id=$1 and account_id=$2", photoID, accountID)
		if err != nil {
			return err
		}
		if tag.RowsAffected() == 0 {
			return web.NotFound("Photo not found.")
		}
		return p.renumber(ctx, q, accountID, "")
	})
}

// MakeFirst makes this photo the cover.
func (p *Photos) MakeFirst(ctx context.Context, accountID, photoID string) error {
	return p.DB.Tx(ctx, func(q store.Q) error {
		n, err := store.Count(ctx, q, "select count(*) from person_photos where id=$1 and account_id=$2", photoID, accountID)
		if err != nil {
			return err
		}
		if n == 0 {
			return web.NotFound("Photo not found.")
		}
		return p.renumber(ctx, q, accountID, photoID)
	})
}

// Bytes returns the JPEG of one of this account's photos, or 404. Callers decide whether the viewer may see it.
func (p *Photos) Bytes(ctx context.Context, ownerID, photoID string) ([]byte, error) {
	var b []byte
	err := p.DB.QueryRow(ctx, "select bytes from person_photos where id=$1 and account_id=$2", photoID, ownerID).Scan(&b)
	if err != nil {
		return nil, web.NotFound("Photo not found.")
	}
	return b, nil
}

func (p *Photos) renumber(ctx context.Context, q store.Q, accountID, firstID string) error {
	ids, err := store.Strings(ctx, q, "select id from person_photos where account_id=$1 order by position, created_at", accountID)
	if err != nil {
		return err
	}
	if firstID != "" {
		ordered := []string{firstID}
		for _, id := range ids {
			if id != firstID {
				ordered = append(ordered, id)
			}
		}
		ids = ordered
	}
	for i, id := range ids {
		if _, err := q.Exec(ctx, "update person_photos set position=$1 where id=$2", i, id); err != nil {
			return err
		}
	}
	return nil
}

// Reencode decodes a JPEG, PNG, GIF or BMP and writes a fresh, metadata-free JPEG whose longest side is at most
// maxSide px. Transparent areas become white.
func Reencode(upload []byte, maxSide int) ([]byte, error) {
	if len(upload) == 0 {
		return nil, web.BadRequest("Choose a photo to upload.")
	}
	cfg, _, err := image.DecodeConfig(bytes.NewReader(upload))
	if err != nil {
		return nil, web.BadRequest("Use a JPEG or PNG photo.")
	}
	if int64(cfg.Width)*int64(cfg.Height) > maxPixels {
		return nil, web.BadRequest("That photo is too large. Use one under 40 megapixels.")
	}
	src, _, err := image.Decode(bytes.NewReader(upload))
	if err != nil {
		return nil, web.BadRequest("That file could not be read as a photo. Use a JPEG or PNG photo.")
	}
	w, h := src.Bounds().Dx(), src.Bounds().Dy()
	if min(w, h) < minSide {
		return nil, web.BadRequest("Use a photo at least 200 px wide and high.")
	}
	scale := math.Min(1, float64(maxSide)/float64(max(w, h)))
	tw, th := max(1, int(math.Round(float64(w)*scale))), max(1, int(math.Round(float64(h)*scale)))
	dst := image.NewRGBA(image.Rect(0, 0, tw, th))
	draw.Draw(dst, dst.Bounds(), &image.Uniform{color.White}, image.Point{}, draw.Src)
	draw.CatmullRom.Scale(dst, dst.Bounds(), src, src.Bounds(), draw.Over, nil)
	var out bytes.Buffer
	if err := jpeg.Encode(&out, dst, &jpeg.Options{Quality: 85}); err != nil {
		return nil, web.Errorf(500, "The photo could not be saved.")
	}
	return out.Bytes(), nil
}
