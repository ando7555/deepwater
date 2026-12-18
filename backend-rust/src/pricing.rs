//! GET /api/v1/pricing?language=pl: the paid offers and their buy links. Java: PricingController. Go: internal/pricing.

use std::collections::HashMap;

use axum::{
    extract::{Query, State},
    response::Response,
};
use serde::Serialize;

use crate::{AppState, web};

const LAUNCH_BUYERS: u32 = 50;

struct Offering {
    id: &'static str,
    name: &'static str,
    includes: &'static str,
    languages: &'static [&'static str],
}

const OFFERS: &[Offering] = &[
    Offering {
        id: "exam",
        name: "Exam-readiness course",
        includes: "All practice tests for the exam, marking of every part, AI feedback on writing and speaking, and your readiness after each test.",
        languages: &["pl", "da", "de"],
    },
    Offering {
        id: "course",
        name: "Language course",
        includes: "The Echo course with lessons, phrase cards and daily review, with AI feedback on what you write and say.",
        languages: &["da", "de"],
    },
];

fn price(language: &str) -> Option<(&'static str, u32, u32)> {
    match language {
        "pl" => Some(("PLN", 100, 720)),
        "da" => Some(("DKK", 175, 1249)),
        "de" => Some(("EUR", 25, 169)),
        _ => None,
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Offer {
    id: &'static str,
    name: &'static str,
    includes: &'static str,
    currency: &'static str,
    launch_price: u32,
    full_price: u32,
    link: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Pricing {
    language: String,
    launch_buyers: u32,
    offers: Vec<Offer>,
}

pub async fn pricing(State(s): State<AppState>, Query(q): Query<HashMap<String, String>>) -> Response {
    let code = q
        .get("language")
        .filter(|l| !l.is_empty())
        .map_or("pl".to_owned(), |l| l.to_lowercase());
    let mut out = Pricing {
        language: code.clone(),
        launch_buyers: LAUNCH_BUYERS,
        offers: vec![],
    };
    if let Some((currency, launch, full)) = price(&code) {
        for o in OFFERS.iter().filter(|o| o.languages.contains(&code.as_str())) {
            let link = s.payment_links.get(&format!("{}-{}", o.id, code)).and_then(|l| safe(l));
            out.offers.push(Offer {
                id: o.id,
                name: o.name,
                includes: o.includes,
                currency,
                launch_price: launch,
                full_price: full,
                link,
            });
        }
    }
    web::json(&out)
}

/// Only an https URL counts as a buy link.
fn safe(link: &str) -> Option<String> {
    let l = link.trim();
    let rest = l.strip_prefix("https://")?;
    (!rest.is_empty() && !rest.starts_with('/')).then(|| l.to_owned())
}
