//! Small string helpers that keep Rust's answers identical to the Java backend's. Java strings count UTF-16
//! units and `Instant.toString()` prints fractions in groups of three digits.

use chrono::{DateTime, Timelike, Utc};

/// Java's `String.length()`: UTF-16 code units.
pub fn len(s: &str) -> usize {
    s.encode_utf16().count()
}

/// Cuts `s` to at most `n` UTF-16 units, never inside a character.
pub fn truncate(s: &str, n: usize) -> &str {
    let mut count = 0;
    for (i, c) in s.char_indices() {
        count += c.len_utf16();
        if count > n {
            return &s[..i];
        }
    }
    s
}

/// Java's `Instant.toString()`, e.g. `2026-12-10T14:35:19.123Z`.
pub fn instant(t: &DateTime<Utc>) -> String {
    let ns = t.nanosecond();
    let fmt = if ns == 0 {
        "%Y-%m-%dT%H:%M:%SZ"
    } else if ns.is_multiple_of(1_000_000) {
        "%Y-%m-%dT%H:%M:%S%.3fZ"
    } else if ns.is_multiple_of(1_000) {
        "%Y-%m-%dT%H:%M:%S%.6fZ"
    } else {
        "%Y-%m-%dT%H:%M:%S%.9fZ"
    };
    t.format(fmt).to_string()
}
