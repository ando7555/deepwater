//! Job families and how much a posting needs the local language. `(?-u:\b)` is an ASCII word boundary, which is
//! what Go's RE2 `\b` means; Java's `\b` is ASCII by default too. Rust's plain `\b` would be Unicode-aware.

use once_cell::sync::Lazy;
use regex::Regex;

fn words(alternatives: &str) -> Regex {
    Regex::new(&format!(r"(?-u:\b)({alternatives})(?-u:\b)")).unwrap()
}

pub static FAMILIES: Lazy<Vec<(&'static str, &'static str, Regex)>> = Lazy::new(|| {
    vec![
        (
            "PRODUCT_LEAD",
            "Product & leadership",
            words(
                "product owner|product manager|engineering manager|head of|director|scrum master|team lead|tech lead",
            ),
        ),
        (
            "DATA_AI",
            "Data & AI",
            words("data|machine learning|ml|ai|llm|analyst|scientist|analytics"),
        ),
        (
            "CLOUD_DEVOPS",
            "Cloud & DevOps",
            words("devops|platform|sre|site reliability|cloud|infrastructure|kubernetes"),
        ),
        (
            "FRONTEND",
            "Frontend & full-stack",
            words("frontend|front-end|full-stack|fullstack|react|ui|mobile"),
        ),
        (
            "BACKEND",
            "Backend",
            words("backend|back-end|java|kotlin|software engineer|developer|go|python"),
        ),
    ]
});

static LOCAL: Lazy<Regex> =
    Lazy::new(|| words("danish|swedish|norwegian|german|french|dutch|finnish|polish|italian|icelandic"));
static NOT_NEEDED: Lazy<Regex> = Lazy::new(|| words("not required|not needed|no need|not necessary|not a must"));
static PLUS: Lazy<Regex> = Lazy::new(|| words("a plus|nice to have|an advantage|a bonus|helpful|lessons|preferred"));
static REQUIRED: Lazy<Regex> =
    Lazy::new(|| words("required|must|fluent|fluency|professional level|native|level|[abc][12]"));
static ENGLISH_ONLY: Lazy<Regex> = Lazy::new(|| {
    Regex::new("english is (our|the) (working|company|office) language|working language is english|english-speaking|in english").unwrap()
});
static CLAUSES: Lazy<Regex> = Lazy::new(|| Regex::new(r"[.;!?\n]").unwrap());

/// The job family, from the title first and the tags second.
pub fn category(title: &str, tags: &[String]) -> &'static str {
    let title = title.to_lowercase();
    let tags = tags.join(" ").to_lowercase();
    for text in [&title, &tags] {
        if let Some((code, _, _)) = FAMILIES.iter().find(|(_, _, re)| re.is_match(text)) {
            return code;
        }
    }
    "OTHER"
}

/// REQUIRED, PLUS, ENGLISH_OK or NOT_STATED, and which language.
pub fn language_need(description: &str) -> (&'static str, Option<String>) {
    let text = description.to_lowercase();
    let rank = |n: &str| match n {
        "REQUIRED" => 3,
        "PLUS" => 2,
        "ENGLISH_OK" => 1,
        _ => 0,
    };
    let mut best: (&'static str, Option<String>) = if ENGLISH_ONLY.is_match(&text) {
        ("ENGLISH_OK", None)
    } else {
        ("NOT_STATED", None)
    };
    for clause in CLAUSES.split(&text) {
        let Some(m) = LOCAL.captures(clause) else { continue };
        let word = &m[1];
        let name = word[..1].to_uppercase() + &word[1..];
        let plus = PLUS.is_match(clause);
        let found = if NOT_NEEDED.is_match(clause) {
            if plus {
                Some(("PLUS", Some(name)))
            } else {
                Some(("ENGLISH_OK", None))
            }
        } else if plus {
            Some(("PLUS", Some(name)))
        } else if REQUIRED.is_match(clause) {
            Some(("REQUIRED", Some(name)))
        } else {
            None
        };
        if let Some(f) = found
            && rank(f.0) > rank(best.0)
        {
            best = f;
        }
    }
    best
}
