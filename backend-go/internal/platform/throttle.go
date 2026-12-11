package platform

import (
	"sync"
	"time"
)

// LoginThrottle limits failed password sign-ins per email (5 in 15 minutes). In memory, per instance.
// Java used a ConcurrentHashMap of deques with synchronized blocks; Go uses one mutex, which is simpler and enough.
type LoginThrottle struct {
	mu       sync.Mutex
	failures map[string][]time.Time
	Now      func() time.Time
}

const (
	maxFailures  = 5
	throttleSpan = 15 * time.Minute
	maxTracked   = 10_000
)

func NewLoginThrottle() *LoginThrottle {
	return &LoginThrottle{failures: map[string][]time.Time{}, Now: time.Now}
}

func (t *LoginThrottle) Blocked(email string) bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	recent := t.prune(email)
	return len(recent) >= maxFailures
}

func (t *LoginThrottle) Failure(email string) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if len(t.failures) >= maxTracked {
		for e := range t.failures {
			t.prune(e)
		}
	}
	t.failures[email] = append(t.prune(email), t.Now())
}

func (t *LoginThrottle) Success(email string) {
	t.mu.Lock()
	defer t.mu.Unlock()
	delete(t.failures, email)
}

func (t *LoginThrottle) prune(email string) []time.Time {
	cutoff := t.Now().Add(-throttleSpan)
	recent := t.failures[email]
	i := 0
	for i < len(recent) && recent[i].Before(cutoff) {
		i++
	}
	recent = recent[i:]
	if len(recent) == 0 {
		delete(t.failures, email)
		return nil
	}
	t.failures[email] = recent
	return recent
}
