//! Reads the hiring steps a posting describes ("Interview process: Call -> Case -> Offer"), with plain text
//! rules. A line-for-line port of HiringProcessReader (Java) and hiring.go (Go).

use once_cell::sync::Lazy;
use regex::Regex;
use serde::Serialize;

use crate::text::{len as jlen, truncate};

#[derive(Serialize, Clone, Debug)]
pub struct HiringProcess {
    pub steps: Vec<Step>,
    pub interviews: usize,
}

#[derive(Serialize, Clone, Debug)]
pub struct Step {
    pub name: String,
    pub detail: String,
    pub interview: bool,
}

const PROCESS_FIRST: &[&str] = &[
    "interview",
    "recruitment",
    "recruiting",
    "hiring",
    "selection",
    "application",
];
const PROCESS_SECOND: &[&str] = &["process", "journey", "steps", "stages"];
const LEADING_WORDS: &[&str] = &["the", "our", "about", "what", "is", "what's", "how", "does"];
const OTHER_HEADINGS: &[&str] = &[
    "how we hire",
    "what to expect",
    "what happens next",
    "our process",
    "next steps in the process",
    "rekrutteringsproces",
    "ansættelsesproces",
    "rekryteringsprocess",
    "ansettelsesprosess",
    "rekrutteringsprosess",
    "bewerbungsprozess",
    "der bewerbungsprozess",
    "unser bewerbungsprozess",
    "auswahlprozess",
    "der auswahlprozess",
    "so geht's weiter",
    "so gehts weiter",
];
const PROSE_TRIGGERS: &[&str] = &[
    "includes",
    "include",
    "consists of",
    "consist of",
    "involves",
    "involve",
    "looks like this",
    "is as follows",
];
const STEP_WORDS: &[&str] = &[
    "interview",
    "call",
    "chat",
    "screen",
    "test",
    "assignment",
    "case",
    "challenge",
    "assessment",
    "presentation",
    "meeting",
    "conversation",
    "offer",
    "reference",
    "task",
    "onsite",
    "on-site",
    "panel",
    "final",
    "technical",
    "culture",
    "coffee",
    "fika",
    "deep dive",
    "deep-dive",
    "hiring manager",
    "recruiter",
    "talent",
    "home test",
    "take-home",
    "pair",
    "coding",
    "demo",
    "pitch",
    "working session",
    "samtale",
    "gespräch",
    "intervju",
    "kennenlernen",
    "vorstellung",
    "opgave",
    "aufgabe",
    "referenzen",
    "tilbud",
    "angebot",
    "erbjudande",
];
const INTERVIEW_WORDS: &[&str] = &[
    "interview",
    "call",
    "chat",
    "screen",
    "meeting",
    "conversation",
    "panel",
    "onsite",
    "on-site",
    "coffee",
    "fika",
    "deep dive",
    "deep-dive",
    "pair",
    "samtale",
    "gespräch",
    "intervju",
    "kennenlernen",
    "vorstellung",
];
const NOT_INTERVIEW: &[&str] = &["offer", "reference", "tilbud", "angebot", "erbjudande", "referenzen"];
const LIST_WORDS: &[&str] = &["step", "stage", "round"];
const FILLER_WORDS: &[&str] = &["an", "a", "the", "one", "finally"];
const BULLETS: &str = "-•●*·▪◦‣➤✓✔→";
const NUMBER_SEPARATORS: &str = ".):-–";
const ARROW: &str = "→";
const MAX_STEPS: usize = 8;
const MAX_SKIPPED: usize = 3;

static LINE_BREAKS: Lazy<Regex> = Lazy::new(|| Regex::new(r"\r\n|\r|\n").unwrap());
static LABEL_MARK: Lazy<Regex> = Lazy::new(|| Regex::new(r"^\s*[:–—-]").unwrap());

/// The steps the posting lists, or None when it names fewer than two.
pub fn read(text: &str) -> Option<HiringProcess> {
    if text.trim().is_empty() {
        return None;
    }
    let clean = text.replace(['\u{a0}', '\u{202f}'], " ");
    let lines: Vec<&str> = LINE_BREAKS
        .split(&clean)
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .collect();
    (0..lines.len())
        .find_map(|i| under_heading(&lines, i))
        .or_else(|| from_prose(&clean.replace('\n', " ")))
}

fn under_heading(lines: &[&str], i: usize) -> Option<HiringProcess> {
    let line = lines[i];
    if jlen(line) > 120 || !is_heading(line) {
        return None;
    }
    let after = line.find(':').map(|c| &line[c + 1..]).unwrap_or("");
    arrows(after)
        .or_else(|| lines.get(i + 1).and_then(|next| arrows(next)))
        .or_else(|| steps_after(lines, i + 1))
}

fn is_heading(line: &str) -> bool {
    let lower = line.to_lowercase();
    if OTHER_HEADINGS.iter().any(|h| lower.starts_with(h)) {
        return true;
    }
    let normal = normalise(&lower);
    let words: Vec<&str> = normal.split_whitespace().collect();
    let mut at = 0;
    while at < words.len() && at < 3 && LEADING_WORDS.contains(&words[at]) {
        at += 1;
    }
    at + 1 < words.len() && PROCESS_FIRST.contains(&words[at]) && PROCESS_SECOND.contains(&words[at + 1])
}

fn from_prose(text: &str) -> Option<HiringProcess> {
    let lower = text.to_lowercase();
    // Lowercasing can change byte offsets; then search and slice the lowered copy only.
    let text = if lower.len() != text.len() {
        lower.as_str()
    } else {
        text
    };
    for first in PROCESS_FIRST {
        let phrase = format!("{first} process");
        for (at, _) in lower.match_indices(&phrase) {
            if let Some(listed) = prose_after(text, &lower, at + phrase.len()) {
                return Some(listed);
            }
        }
    }
    None
}

fn prose_after(text: &str, lower: &str, from: usize) -> Option<HiringProcess> {
    let end = lower[from..].find('.').map_or(lower.len(), |e| e + from);
    let sentence = &lower[from..end];
    for t in PROSE_TRIGGERS {
        if let Some(at) = sentence.find(t).filter(|&at| at <= 40) {
            let clause = text
                .get(from + at + t.len()..end)
                .unwrap_or(&lower[from + at + t.len()..end]);
            if let Some(listed) = list_after(clause) {
                return Some(listed);
            }
        }
    }
    None
}

fn list_after(clause: &str) -> Option<HiringProcess> {
    let rest = clause.trim();
    let rest = rest.strip_prefix(':').unwrap_or(rest);
    if jlen(rest) < 10 {
        return None;
    }
    let joined = rest
        .replace(" and then ", ",")
        .replace(" followed by ", ",")
        .replace(" and ", ",")
        .replace(';', ",");
    from_parts(joined.split(','))
}

fn arrows(line: &str) -> Option<HiringProcess> {
    let joined = line.replace("->", ARROW).replace(['⟶', '➔', '»'], ARROW);
    if !joined.contains(ARROW) {
        return None;
    }
    from_parts(joined.split(ARROW))
}

fn from_parts<'a>(parts: impl Iterator<Item = &'a str>) -> Option<HiringProcess> {
    let mut steps = Vec::new();
    for p in parts {
        let name = drop_fillers(p.trim());
        let n = jlen(name);
        if (3..=90).contains(&n) && mentions(name, STEP_WORDS) && steps.len() < MAX_STEPS {
            steps.push(named(name, ""));
        }
    }
    finish(steps)
}

fn steps_after(lines: &[&str], start: usize) -> Option<HiringProcess> {
    let mut steps = Vec::new();
    let mut skipped = 0;
    let mut i = start;
    while i < lines.len() && steps.len() < MAX_STEPS && skipped <= MAX_SKIPPED {
        match step_of(lines[i], true) {
            Some(s) => steps.push(s),
            None if steps.is_empty() => skipped += 1,
            None => skipped = MAX_SKIPPED + 1,
        }
        i += 1;
    }
    finish(steps)
}

fn finish(steps: Vec<Step>) -> Option<HiringProcess> {
    if steps.len() < 2 {
        return None;
    }
    let interviews = steps.iter().filter(|s| s.interview).count();
    Some(HiringProcess { steps, interviews })
}

fn strip_marks(s: &str) -> String {
    s.replace(['*', '_'], "").trim().to_owned()
}

fn step_of(line: &str, under_heading: bool) -> Option<Step> {
    let (body, listed) = after_number(line)
        .or_else(|| after_bullet(line))
        .map_or((line, false), |b| (b, true));
    let body = body.trim();
    if let Some(split) = label_end(body).filter(|&s| s > 0 && mentions(&body[..s], STEP_WORDS)) {
        let name = strip_marks(&body[..split]);
        let detail = LABEL_MARK.replace(&body[split..], "").trim().to_owned();
        if name.is_empty() || name.split_whitespace().count() > 9 {
            return None;
        }
        return Some(named(&name, &detail));
    }
    let limit = if listed { 110 } else { 90 };
    let plain =
        (listed || (under_heading && !body.ends_with('.'))) && jlen(body) <= limit && mentions(body, STEP_WORDS);
    if !plain {
        return None;
    }
    let name = strip_marks(body);
    if name.is_empty() || name.split_whitespace().count() > 9 {
        return None;
    }
    Some(named(&name, ""))
}

fn after_number(line: &str) -> Option<&str> {
    let mut rest = line;
    let lower = line.to_lowercase();
    if let Some(w) = LIST_WORDS.iter().find(|w| lower.starts_with(*w)) {
        rest = line.get(w.len()..).unwrap_or("").trim_start();
    }
    let worded = rest.len() != line.len();
    let digits = rest.bytes().take(2).take_while(u8::is_ascii_digit).count();
    if digits == 0 {
        return None;
    }
    rest = rest[digits..].trim_start();
    match rest.chars().next() {
        Some(c) if NUMBER_SEPARATORS.contains(c) => rest = &rest[c.len_utf8()..],
        _ if !worded => return None,
        _ => {}
    }
    Some(rest.trim()).filter(|r| !r.is_empty())
}

fn after_bullet(line: &str) -> Option<&str> {
    let mut chars = line.chars();
    let first = chars.next()?;
    if line.chars().count() < 2 || !BULLETS.contains(first) {
        return None;
    }
    Some(chars.as_str().trim()).filter(|r| !r.is_empty())
}

/// Where a "Name: detail" or "Name – detail" label ends (a byte offset), checked in UTF-16 units like Java.
fn label_end(body: &str) -> Option<usize> {
    let mut best: Option<usize> = None;
    for mark in [":", " – ", " — ", " - "] {
        let Some(at) = body.find(mark) else { continue };
        let units = jlen(&body[..at]);
        if (3..=70).contains(&units) && best.is_none_or(|b| at < b) {
            best = Some(at);
        }
    }
    best
}

fn named(name: &str, detail: &str) -> Step {
    let clean = name.trim_end_matches(['.', ';', ':']).trim();
    let short = if jlen(detail) > 220 {
        format!("{}…", truncate(detail, 217).trim())
    } else {
        detail.to_owned()
    };
    let interview = mentions(clean, INTERVIEW_WORDS) && !mentions(clean, NOT_INTERVIEW);
    let mut chars = clean.chars();
    let name = match chars.next() {
        Some(c) => c.to_uppercase().collect::<String>() + chars.as_str(),
        None => String::new(),
    };
    Step {
        name,
        detail: short,
        interview,
    }
}

fn drop_fillers(part: &str) -> &str {
    let lower = part.to_lowercase();
    for f in FILLER_WORDS {
        if lower.starts_with(&format!("{f} ")) && part.len() > f.len() + 1 {
            return part[f.len() + 1..].trim();
        }
    }
    part
}

/// True when any keyword starts a word of the text ("call" matches "calls", not "recall").
fn mentions(text: &str, keywords: &[&str]) -> bool {
    let padded = format!(" {} ", normalise(text));
    keywords.iter().any(|k| padded.contains(&format!(" {k}")))
}

fn normalise(text: &str) -> String {
    text.to_lowercase()
        .chars()
        .map(|c| {
            if c.is_alphabetic() || c.is_numeric() || c == '-' || c == '\'' {
                c
            } else {
                ' '
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_arrows_under_a_heading() {
        let p = read("About us\nInterview process: Recruiter call -> Technical interview -> Offer").unwrap();
        let names: Vec<_> = p.steps.iter().map(|s| s.name.as_str()).collect();
        assert_eq!(names, ["Recruiter call", "Technical interview", "Offer"]);
        assert_eq!(p.interviews, 2);
    }

    #[test]
    fn reads_numbered_steps() {
        let p =
            read("Our hiring process\n1. Intro call with HR\n2. Case study: a small task at home\n3. Final interview")
                .unwrap();
        assert_eq!(p.steps.len(), 3);
        assert_eq!(p.steps[1].detail, "a small task at home");
    }

    #[test]
    fn reads_prose() {
        let p = read("The interview process includes a phone screen, a coding task and a final interview.").unwrap();
        assert_eq!(p.steps.len(), 3);
    }

    #[test]
    fn needs_two_steps() {
        assert!(read("We offer a nice office.").is_none());
    }
}
