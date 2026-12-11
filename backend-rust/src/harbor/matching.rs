//! The 0-100 match score: up to 60 for skills, 25 for the title, 15 for the place. Same rules as JobMatcher (Java)
//! and match.go (Go), down to Java's float rounding.

use std::collections::HashSet;

use once_cell::sync::Lazy;
use regex::Regex;
use serde::Serialize;

use super::{Job, TalentProfile, countries, facts::JobFacts, skills};

#[derive(Serialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Match {
    pub score: i32,
    pub matched_skills: Vec<String>,
    pub missing_skills: Vec<String>,
    pub reasons: Vec<String>,
    pub work_permit: &'static str,
}

const TITLE_STOP_WORDS: &[&str] = &[
    "and", "or", "the", "a", "an", "of", "for", "in", "at", "to", "with", "m", "w", "d", "f", "x", "senior", "junior",
    "mid", "level", "remote", "hybrid", "full", "time", "part",
];

static TITLE_SPLIT: Lazy<Regex> = Lazy::new(|| Regex::new(r"[^\p{L}\p{N}+#]+").unwrap());

/// The person's skills looked up once per search: each one's catalog name, or None when the catalog lacks it.
pub struct Skills {
    canonical: Vec<Option<String>>,
    lower: HashSet<String>,
}

impl Skills {
    pub fn of(p: &TalentProfile) -> Self {
        Skills {
            canonical: p
                .skills
                .iter()
                .map(|s| skills::known(s).then(|| skills::canonical(s)))
                .collect(),
            lower: p.skills.iter().map(|s| s.to_lowercase()).collect(),
        }
    }
}

pub fn match_job(p: &TalentProfile, mine: &Skills, j: &Job, facts: &JobFacts) -> Match {
    let matched: Vec<String> = p
        .skills
        .iter()
        .zip(&mine.canonical)
        .filter(|(s, canonical)| match canonical {
            Some(c) => facts.text_skills.contains(c),
            None => skills::mentions(&format!("{}\n{}\n{}", j.title, j.tags.join(" "), j.description), s),
        })
        .map(|(s, _)| s.clone())
        .collect();
    let missing: Vec<String> = facts
        .title_skills
        .iter()
        .filter(|s| !mine.lower.contains(&s.to_lowercase()))
        .take(4)
        .cloned()
        .collect();

    let target = p.skills.len().clamp(1, 5);
    let skill_points = if p.skills.is_empty() {
        0
    } else {
        // Java: Math.round(60f * min(matched, target) / target), a float rounded half up.
        (60f32 * matched.len().min(target) as f32 / target as f32 + 0.5).floor() as i32
    };
    let shared = shared_words(p.headline.as_deref(), &j.title);
    let title_points = if shared.is_empty() {
        0
    } else {
        25.min(13 + 6 * (shared.len() as i32 - 1))
    };
    let country = j.country_code.as_deref().unwrap_or("");
    let in_target = !country.is_empty() && p.target_countries.iter().any(|c| c == country);
    let remote_ok = j.remote && p.remote_preference != "ONSITE";
    let place_points = if in_target || remote_ok || p.target_countries.is_empty() {
        15
    } else {
        0
    };

    let mut reasons = Vec::new();
    if !matched.is_empty() {
        let first: Vec<&str> = matched.iter().take(6).map(String::as_str).collect();
        reasons.push(format!(
            "Mentions {} of your skills: {}.",
            matched.len(),
            first.join(", ")
        ));
    } else if !p.skills.is_empty() {
        reasons.push("Mentions none of the skills in your profile.".to_owned());
    }
    if !shared.is_empty() {
        reasons.push(format!("Title shares \"{}\" with your headline.", shared.join(" ")));
    }
    if in_target {
        reasons.push(format!(
            "In {}, one of your target countries.",
            countries::name(country).unwrap_or_default()
        ));
    } else if remote_ok {
        reasons.push("Remote, which you said you accept.".to_owned());
    }
    if !missing.is_empty() {
        reasons.push(format!("Asks for skills not in your profile: {}.", missing.join(", ")));
    }
    Match {
        score: 100.min(skill_points + title_points + place_points),
        matched_skills: matched,
        missing_skills: missing,
        reasons,
        work_permit: countries::permit_need(&p.citizenship, country),
    }
}

fn shared_words(headline: Option<&str>, title: &str) -> Vec<String> {
    let Some(headline) = headline.filter(|h| !h.trim().is_empty()) else {
        return Vec::new();
    };
    let in_title: HashSet<String> = title_words(title).into_iter().collect();
    title_words(headline)
        .into_iter()
        .filter(|w| in_title.contains(w))
        .collect()
}

fn title_words(s: &str) -> Vec<String> {
    let mut seen = HashSet::new();
    TITLE_SPLIT
        .split(&s.to_lowercase())
        .filter(|w| w.chars().count() > 1 && !TITLE_STOP_WORDS.contains(w))
        .filter(|w| seen.insert(w.to_string()))
        .map(str::to_owned)
        .collect()
}
