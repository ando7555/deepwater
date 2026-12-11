// Command deepwater runs the Deepwater backend: one process, one HTTP server, one PostgreSQL pool.
package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/app"
	"github.com/ando7555/deepwater/backend-go/internal/config"
)

func main() {
	slog.SetDefault(slog.New(slog.NewTextHandler(os.Stdout, nil)))
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	c := config.Load()
	a, err := app.New(ctx, c)
	if err != nil {
		slog.Error("start-up failed", "error", err)
		os.Exit(1)
	}
	defer a.Close()

	server := &http.Server{Addr: c.Address, Handler: a.Handler, ReadHeaderTimeout: 10 * time.Second}
	go func() {
		slog.Info("Deepwater backend listening", "address", c.Address)
		if err := server.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			slog.Error("server stopped", "error", err)
			stop()
		}
	}()
	<-ctx.Done()
	// Graceful shutdown: finish requests in flight (Spring: server.shutdown=graceful).
	shutdown, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	_ = server.Shutdown(shutdown)
}
