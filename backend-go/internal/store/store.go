// Package store opens the PostgreSQL pool and runs the shared schema.sql at start-up, exactly like
// spring.sql.init.mode=always does for the Java backend. Both backends can use the same database.
//
// Java: JdbcTemplate + @Transactional. Go: pgx (a PostgreSQL driver) with an explicit Tx function.
package store

import (
	"context"
	"errors"
	"fmt"
	"net/url"
	"os"
	"strings"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"
)

// Q is what both the pool and a transaction can do, so service code works inside or outside a transaction.
type Q interface {
	Exec(ctx context.Context, sql string, args ...any) (pgconn.CommandTag, error)
	Query(ctx context.Context, sql string, args ...any) (pgx.Rows, error)
	QueryRow(ctx context.Context, sql string, args ...any) pgx.Row
}

// DB is the connection pool.
type DB struct{ *pgxpool.Pool }

// Open connects to PostgreSQL. dbURL may be a JDBC URL (jdbc:postgresql://host:port/db), as the Java backend uses.
func Open(ctx context.Context, dbURL, user, password string) (*DB, error) {
	conn, err := ConnString(dbURL, user, password)
	if err != nil {
		return nil, err
	}
	pool, err := pgxpool.New(ctx, conn)
	if err != nil {
		return nil, err
	}
	if err := pool.Ping(ctx); err != nil {
		pool.Close()
		return nil, fmt.Errorf("database not reachable: %w", err)
	}
	return &DB{pool}, nil
}

// ConnString turns a JDBC or postgres:// URL plus optional user and password into a pgx connection string.
func ConnString(dbURL, user, password string) (string, error) {
	raw := strings.TrimPrefix(dbURL, "jdbc:")
	if strings.HasPrefix(raw, "h2:") {
		return "", errors.New("the Go backend needs PostgreSQL; H2 is a Java-only database (set DB_URL)")
	}
	if strings.HasPrefix(raw, "postgresql://") {
		raw = "postgres://" + strings.TrimPrefix(raw, "postgresql://")
	}
	u, err := url.Parse(raw)
	if err != nil {
		return "", fmt.Errorf("DB_URL is not a valid URL: %w", err)
	}
	if user != "" {
		if password != "" {
			u.User = url.UserPassword(user, password)
		} else {
			u.User = url.User(user)
		}
	}
	return u.String(), nil
}

// Migrate runs schema.sql. Every statement in it is idempotent (create ... if not exists).
func (db *DB) Migrate(ctx context.Context, schemaPath string) error {
	sql, err := os.ReadFile(schemaPath)
	if err != nil {
		return err
	}
	// No arguments: pgx uses the simple protocol, which accepts many statements in one call.
	_, err = db.Exec(ctx, string(sql))
	return err
}

// Tx runs fn in one transaction: commit when fn returns nil, roll back otherwise (Java: @Transactional).
func (db *DB) Tx(ctx context.Context, fn func(q Q) error) error {
	return pgx.BeginFunc(ctx, db.Pool, func(tx pgx.Tx) error { return fn(tx) })
}

// IsUniqueViolation reports a duplicate key (Java: DuplicateKeyException).
func IsUniqueViolation(err error) bool {
	var pg *pgconn.PgError
	return errors.As(err, &pg) && pg.Code == "23505"
}

// Strings runs a query that returns one text column.
func Strings(ctx context.Context, q Q, sql string, args ...any) ([]string, error) {
	rows, err := q.Query(ctx, sql, args...)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowTo[string])
}

// Count runs a select count(*) query.
func Count(ctx context.Context, q Q, sql string, args ...any) (int, error) {
	var n int
	err := q.QueryRow(ctx, sql, args...).Scan(&n)
	return n, err
}

// Maps runs a query and returns each row as column name -> value (Java: JdbcTemplate.queryForList).
func Maps(ctx context.Context, q Q, sql string, args ...any) ([]map[string]any, error) {
	rows, err := q.Query(ctx, sql, args...)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowToMap)
}

// NullString returns nil for "" so optional text is stored as SQL null.
func NullString(s string) any {
	if s == "" {
		return nil
	}
	return s
}
