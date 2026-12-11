//! JobSearchService: ranks every posting for one person, filters, pages and counts.

use std::collections::{BTreeMap, HashMap};

use axum::{
    extract::{Query, State},
    response::Response,
};
use serde::Serialize;

use super::{
    JobView,
    categories::FAMILIES,
    load_profile,
    matching::Match,
    matching::{Skills, match_job},
    recent_jobs, statuses_by_job, view,
};
use crate::{
    AppState,
    web::{Account, Problem, json},
};

/// visa ANY | SPONSORED | NO_PERMIT_NEEDED | OPEN_TO_ME | NOT_RULED_OUT; remote ANY | REMOTE | ONSITE;
/// source ALL | SAMPLE | LIVE; category ANY or a family code; language ANY | NO_LOCAL_REQUIRED.
#[derive(Clone, Default)]
pub struct Filters {
    q: String,
    country: String,
    remote: String,
    visa: String,
    source: String,
    category: String,
    language: String,
    company: String,
    min_score: Option<i32>,
    max: Option<i32>,
}

#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct JobMatch {
    job: JobView,
    #[serde(rename = "match")]
    matched: Match,
    application_status: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SearchResult {
    jobs: Vec<JobMatch>,
    total_jobs: usize,
    jobs_by_country: BTreeMap<String, usize>, // sorted keys, like Java's TreeMap
    jobs_by_category: BTreeMap<String, usize>,
    category_labels: serde_json::Map<String, serde_json::Value>,
    profile_is_empty: bool,
    jobs_by_company: BTreeMap<String, usize>,
    matched_jobs: usize,
    offset: usize,
}

impl Filters {
    fn accepts(&self, m: &JobMatch) -> bool {
        let j = &m.job;
        self.keyword(j)
            && self.country(j)
            && self.remote(j)
            && self.visa(j, m.matched.work_permit)
            && self.min_score.is_none_or(|s| m.matched.score >= s)
            && self.source(j)
            && (self.category.is_empty() || self.category == "ANY" || self.category == j.category)
            && (self.language != "NO_LOCAL_REQUIRED" || j.language_need != "REQUIRED")
            && (self.company.is_empty()
                || self.company == "ANY"
                || j.company_id.as_deref() == Some(self.company.as_str()))
    }

    fn keyword(&self, j: &JobView) -> bool {
        if self.q.trim().is_empty() {
            return true;
        }
        let text = format!("{} {} {} {}", j.title, j.company, j.tags.join(" "), j.description).to_lowercase();
        self.q.to_lowercase().split_whitespace().all(|w| text.contains(w))
    }

    fn country(&self, j: &JobView) -> bool {
        if self.country.trim().is_empty() || self.country == "ANY" {
            return true;
        }
        let wanted = self.country.to_uppercase();
        j.country_code
            .as_deref()
            .is_some_and(|c| wanted.split(',').any(|w| w == c))
    }

    fn remote(&self, j: &JobView) -> bool {
        match self.remote.as_str() {
            "REMOTE" => j.remote,
            "ONSITE" => !j.remote,
            _ => true,
        }
    }

    fn visa(&self, j: &JobView, permit: &str) -> bool {
        let (no_permit, sponsored) = (permit == "NOT_NEEDED", j.visa_signal == "OFFERED");
        match self.visa.as_str() {
            "SPONSORED" => sponsored,
            "NO_PERMIT_NEEDED" => no_permit,
            "OPEN_TO_ME" => no_permit || sponsored,
            "NOT_RULED_OUT" => no_permit || j.visa_signal != "NOT_OFFERED",
            _ => true,
        }
    }

    fn source(&self, j: &JobView) -> bool {
        let sample = j.source == "SAMPLE";
        match self.source.as_str() {
            "SAMPLE" => sample,
            "LIVE" => !sample,
            _ => true,
        }
    }

    fn limit(&self) -> usize {
        self.max.map_or(100, |m| m.clamp(1, 200) as usize)
    }
}

fn count_by(all: &[JobMatch], f: &Filters, key: impl Fn(&JobMatch) -> Option<String>) -> BTreeMap<String, usize> {
    let mut out = BTreeMap::new();
    for m in all {
        if let Some(k) = key(m).filter(|_| f.accepts(m)) {
            *out.entry(k).or_insert(0) += 1;
        }
    }
    out
}

pub async fn search(s: &AppState, account_id: &str, f: Filters, offset: i32) -> Result<SearchResult, Problem> {
    let profile = load_profile(&s.db, account_id).await?;
    let statuses = statuses_by_job(&s.db, account_id).await?;
    let jobs = recent_jobs(&s.db).await?;

    let facts = s.job_facts.facts_for(&jobs);
    let mine = Skills::of(&profile);
    let real_jobs = jobs.iter().any(|j| j.source != "SAMPLE");
    let mut all: Vec<JobMatch> = jobs
        .iter()
        .map(|j| {
            let f = &facts[&j.id];
            JobMatch {
                job: view(j, f),
                matched: match_job(&profile, &mine, j, f),
                application_status: statuses.get(&j.id).cloned(),
            }
        })
        .collect();
    // Once real postings are in, the invented samples step aside unless someone asks for them.
    if real_jobs && f.source != "SAMPLE" {
        all.retain(|m| m.job.source != "SAMPLE");
    }
    let mut matching: Vec<&JobMatch> = all.iter().filter(|m| f.accepts(m)).collect();
    matching.sort_by(|a, b| {
        b.matched
            .score
            .cmp(&a.matched.score)
            .then_with(|| a.job.title.cmp(&b.job.title))
    });

    let from = offset.clamp(0, matching.len() as i32) as usize;
    let shown: Vec<JobMatch> = matching[from..]
        .iter()
        .take(f.limit())
        .map(|m| {
            let mut m = (*m).clone();
            m.job.hiring_process = facts[&m.job.id].hiring_process.clone();
            m
        })
        .collect();

    let mut countries: BTreeMap<String, usize> = all
        .iter()
        .filter_map(|m| m.job.country_code.clone())
        .map(|c| (c, 0))
        .collect();
    let without_country = Filters {
        country: String::new(),
        ..f.clone()
    };
    countries.extend(count_by(&all, &without_country, |m| m.job.country_code.clone()));
    let without_category = Filters {
        category: String::new(),
        ..f.clone()
    };
    let without_company = Filters {
        company: String::new(),
        ..f.clone()
    };

    let mut labels = serde_json::Map::new();
    for (code, label, _) in FAMILIES.iter() {
        labels.insert((*code).into(), (*label).into());
    }
    labels.insert("OTHER".into(), "Other roles".into());

    Ok(SearchResult {
        total_jobs: all.len(),
        jobs_by_country: countries,
        jobs_by_category: count_by(&all, &without_category, |m| Some(m.job.category.to_owned())),
        category_labels: labels,
        profile_is_empty: profile.skills.is_empty(),
        jobs_by_company: count_by(&all, &without_company, |m| m.job.company_id.clone()),
        matched_jobs: matching.len(),
        offset: from,
        jobs: shown,
    })
}

/// GET /api/v1/harbor/jobs. Numbers that do not parse answer like Spring's type conversion error.
pub async fn jobs(
    State(s): State<AppState>,
    me: Account,
    Query(q): Query<HashMap<String, String>>,
) -> Result<Response, Problem> {
    let text = |k: &str| q.get(k).cloned().unwrap_or_default();
    let num = |k: &str| -> Result<Option<i32>, Problem> {
        match q.get(k).filter(|v| !v.is_empty()) {
            None => Ok(None),
            Some(v) => v
                .parse()
                .map(Some)
                .map_err(|_| Problem::bad_request(format!("Failed to convert '{k}' with value: '{v}'"))),
        }
    };
    let f = Filters {
        q: text("q"),
        country: text("country"),
        remote: text("remote"),
        visa: text("visa"),
        source: text("source"),
        category: text("category"),
        language: text("language"),
        company: text("company"),
        min_score: num("minScore")?,
        max: num("max")?,
    };
    let offset = num("offset")?.unwrap_or(0);
    Ok(json(&search(&s, &me.id, f, offset).await?))
}
