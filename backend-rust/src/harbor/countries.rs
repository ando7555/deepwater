//! Countries, work-permit needs and the order-preserving country list. Java: Countries, WorkPermitRules.

use once_cell::sync::Lazy;
use regex::Regex;

pub const COUNTRIES: &[(&str, &str)] = &[
    ("DK", "Denmark"),
    ("SE", "Sweden"),
    ("NO", "Norway"),
    ("CH", "Switzerland"),
    ("FI", "Finland"),
    ("IS", "Iceland"),
    ("DE", "Germany"),
    ("NL", "Netherlands"),
    ("BE", "Belgium"),
    ("AT", "Austria"),
    ("FR", "France"),
    ("IE", "Ireland"),
    ("ES", "Spain"),
    ("PT", "Portugal"),
    ("IT", "Italy"),
    ("PL", "Poland"),
    ("CZ", "Czechia"),
    ("EE", "Estonia"),
    ("LU", "Luxembourg"),
    ("GB", "United Kingdom"),
    ("US", "United States"),
    ("CA", "Canada"),
    ("AU", "Australia"),
    ("AE", "United Arab Emirates"),
    ("SG", "Singapore"),
    ("AM", "Armenia"),
];

const EU_EEA: &[&str] = &[
    "AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI", "FR", "DE", "GR", "HU", "IE", "IT", "LV", "LT", "LU", "MT",
    "NL", "PL", "PT", "RO", "SK", "SI", "ES", "SE", "IS", "LI", "NO",
];

/// The display name; the code itself when unknown; None for no code.
pub fn name(code: &str) -> Option<String> {
    if code.is_empty() {
        return None;
    }
    Some(
        COUNTRIES
            .iter()
            .find(|(c, _)| *c == code)
            .map_or(code, |(_, n)| n)
            .to_owned(),
    )
}

/// NOT_NEEDED, NEEDED or CHECK.
pub fn permit_need(citizen: &str, country: &str) -> &'static str {
    let c = if ["EU_EEA", "SWISS", "OTHER"].contains(&citizen) {
        citizen
    } else {
        "UNKNOWN"
    };
    if country.is_empty() || c == "UNKNOWN" || (!EU_EEA.contains(&country) && country != "CH") {
        return "CHECK";
    }
    if c == "OTHER" { "NEEDED" } else { "NOT_NEEDED" }
}

static VISA_NOT_OFFERED: Lazy<Vec<Regex>> = Lazy::new(|| {
    patterns(&[
        "no visa sponsorship",
        "not (?:able to |in a position to )?(?:offer |provide )?(?:visa )?sponsor",
        "(?:unable to|cannot|can't|can not) sponsor",
        "without (?:visa )?sponsorship",
        "must (?:already )?(?:have|hold) (?:a |the )?(?:valid )?(?:right|permit) to work",
        "eu work permit required",
        "(?:valid|existing) (?:eu )?work permit",
    ])
});
static VISA_OFFERED: Lazy<Vec<Regex>> = Lazy::new(|| {
    patterns(&[
        "visa sponsorship",
        "recogni[sz]ed sponsor",
        "sponsor (?:your |a |the )?(?:work )?visa",
        "we sponsor",
        "visa support",
        "relocation (?:and|&) visa",
        "help with (?:your )?(?:visa|work permit)",
        "work permit support",
        "support (?:with |for )?(?:your )?work permit",
    ])
});

fn patterns(exprs: &[&str]) -> Vec<Regex> {
    exprs.iter().map(|e| Regex::new(&format!("(?i){e}")).unwrap()).collect()
}

/// NOT_OFFERED, OFFERED or UNKNOWN from a posting's text. A refusal wins over everything.
pub fn visa_signal(text: &str) -> &'static str {
    if VISA_NOT_OFFERED.iter().any(|p| p.is_match(text)) {
        "NOT_OFFERED"
    } else if VISA_OFFERED.iter().any(|p| p.is_match(text)) {
        "OFFERED"
    } else {
        "UNKNOWN"
    }
}
