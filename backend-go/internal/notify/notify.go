// Package notify tells the owner about events that need a human (a new sign-up, a new Amber report) over Signal.
// Messages carry no names, emails or notes. Sending happens in a goroutine, so a slow Signal service never delays
// a request (Java: a virtual-thread executor).
package notify

import (
	"bytes"
	"encoding/json"
	"fmt"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/config"
)

// Owner sends owner notifications for the enabled events.
type Owner struct {
	apiURL, sender string
	recipients     []string
	enabled        map[string]bool
	http           *http.Client
}

// New reads NOTIFY_CHANNEL (none or signal) and NOTIFY_EVENTS.
func New(c config.Config) (*Owner, error) {
	o := &Owner{enabled: map[string]bool{}, http: &http.Client{Timeout: 15 * time.Second}}
	switch strings.ToLower(strings.TrimSpace(c.NotifyChannel)) {
	case "signal":
		o.apiURL = strings.TrimRight(strings.TrimSpace(c.SignalAPIURL), "/")
		o.sender = strings.TrimSpace(c.SignalSender)
		o.recipients = c.SignalRecips
	case "none", "":
	default:
		return nil, fmt.Errorf("unknown NOTIFY_CHANNEL %q: use signal or none", c.NotifyChannel)
	}
	for _, e := range c.NotifyEvents {
		o.enabled[strings.ToLower(e)] = true
	}
	return o, nil
}

func (o *Owner) configured() bool {
	return o != nil && o.apiURL != "" && o.sender != "" && len(o.recipients) > 0
}

// AccountRegistered is sent after a new account is committed. method is "password" or "google".
func (o *Owner) AccountRegistered(method string) {
	o.notify("signup", "Deepwater: a new account was created ("+method+" sign-up).")
}

// AmberReport is sent after a report is committed.
func (o *Owner) AmberReport(reason string) {
	o.notify("amber-report", "Deepwater Amber: a new report ("+reason+") is waiting for review.")
}

func (o *Owner) notify(event, text string) {
	if o == nil || !o.enabled[event] || !o.configured() {
		return
	}
	go o.send(text)
}

func (o *Owner) send(text string) {
	body, _ := json.Marshal(map[string]any{"message": text, "number": o.sender, "recipients": o.recipients})
	resp, err := o.http.Post(o.apiURL+"/v2/send", "application/json", bytes.NewReader(body))
	if err != nil {
		slog.Warn("could not reach the Signal service", "error", err)
		return
	}
	resp.Body.Close()
	if resp.StatusCode/100 != 2 {
		slog.Warn("the Signal service rejected a notification", "status", resp.StatusCode)
	}
}
