//! Harbor, the job portal: the talent profile and ranked job search. Only the read side is ported for the
//! benchmark; CV upload, applications, company boards and the move plan stay in Java/Go.

pub mod categories;
pub mod countries;
pub mod hiring;
pub mod matching;
pub mod search;
pub mod skills;

use std::collections::HashMap;

use axum::{Router, extract::State, response::Response, routing::get};
use chrono::{DateTime, Utc};
use serde::Serialize;
use sqlx::{PgPool, Row};

use crate::{
    AppState,
    text::instant,
    web::{Account, Problem, json},
};

pub fn routes() -> Router<AppState> {
    Router::new()
        .route("/api/v1/harbor/profile", get(profile).put(update_profile))
        .route("/api/v1/harbor/jobs", get(search::jobs))
        .route("/api/v1/harbor/sources", get(sources))
}

/// One posting as stored in harbor_jobs.
pub struct Job {
    pub id: String,
    pub source: String,
    pub title: String,
    pub company: String,
    pub country_code: Option<String>,
    pub location: Option<String>,
    pub remote: bool,
    pub visa_signal: String,
    pub description: String,
    pub tags: Vec<String>,
    pub url: Option<String>,
    pub posted_at: Option<DateTime<Utc>>,
    pub company_id: Option<String>,
}

pub async fn recent_jobs(db: &PgPool) -> Result<Vec<Job>, sqlx::Error> {
    let rows = sqlx::query(
        "select j.id,j.source,j.title,j.company,j.country_code,j.location,j.remote,j.visa_signal,j.description,j.tags,\
         j.url,j.posted_at,j.company_id from harbor_jobs j order by coalesce(j.posted_at, j.fetched_at) desc, j.id limit 3000",
    )
    .fetch_all(db)
    .await?;
    rows.iter()
        .map(|r| {
            let tags: Option<String> = r.try_get("tags")?;
            Ok(Job {
                id: r.try_get("id")?,
                source: r.try_get("source")?,
                title: r.try_get("title")?,
                company: r.try_get("company")?,
                country_code: r.try_get("country_code")?,
                location: r.try_get("location")?,
                remote: r.try_get("remote")?,
                visa_signal: r.try_get("visa_signal")?,
                description: r.try_get::<Option<String>, _>("description")?.unwrap_or_default(),
                tags: tags
                    .filter(|t| !t.trim().is_empty())
                    .map(|t| t.split(',').map(str::to_owned).collect())
                    .unwrap_or_default(),
                url: r.try_get("url")?,
                posted_at: r.try_get("posted_at")?,
                company_id: r.try_get("company_id")?,
            })
        })
        .collect()
}

/// A posting as the screen shows it. Field order is the JSON order.
#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct JobView {
    pub id: String,
    pub source: String,
    pub title: String,
    pub company: String,
    pub country_code: Option<String>,
    pub country_name: Option<String>,
    pub location: Option<String>,
    pub remote: bool,
    pub visa_signal: String,
    pub description: String,
    pub tags: Vec<String>,
    pub url: Option<String>,
    pub posted_at: Option<String>,
    pub category: &'static str,
    pub language_need: &'static str,
    pub local_language: Option<String>,
    pub company_id: Option<String>,
    pub hiring_process: Option<hiring::HiringProcess>,
}

pub fn view(j: &Job) -> JobView {
    let (need, language) = categories::language_need(&j.description);
    JobView {
        id: j.id.clone(),
        source: j.source.clone(),
        title: j.title.clone(),
        company: j.company.clone(),
        country_code: j.country_code.clone(),
        country_name: j.country_code.as_deref().and_then(countries::name),
        location: j.location.clone(),
        remote: j.remote,
        visa_signal: j.visa_signal.clone(),
        description: j.description.clone(),
        tags: j.tags.clone(),
        url: j.url.clone(),
        posted_at: j.posted_at.as_ref().map(instant),
        category: categories::category(&j.title, &j.tags),
        language_need: need,
        local_language: language,
        company_id: j.company_id.clone(),
        hiring_process: None,
    }
}

/// What Harbor knows about the person, mostly read from their CV and then corrected by them.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TalentProfile {
    pub headline: Option<String>,
    pub summary: Option<String>,
    pub skills: Vec<String>,
    pub years_experience: Option<i32>,
    pub languages: Vec<String>,
    pub citizenship: String,
    pub target_countries: Vec<String>,
    pub remote_preference: String,
    #[serde(rename = "cvFileName")]
    pub cv_file_name: Option<String>,
    #[serde(rename = "hasCv")]
    pub has_cv: bool,
    pub updated_at: Option<String>,
    #[serde(rename = "cvCheck")]
    pub cv_check: Option<serde_json::Value>,
}

fn split(v: &str) -> Vec<String> {
    v.split(',')
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
        .collect()
}

pub async fn load_profile(db: &PgPool, account_id: &str) -> Result<TalentProfile, sqlx::Error> {
    let row = sqlx::query(
        "select headline, summary, skills, years_experience, languages, citizenship, target_countries, \
         remote_preference, cv_file_name, cv_text is not null as has_cv, updated_at, cv_check from harbor_profiles where account_id=$1",
    )
    .bind(account_id)
    .fetch_optional(db)
    .await?;
    let Some(r) = row else {
        return Ok(TalentProfile {
            headline: None,
            summary: None,
            skills: vec![],
            years_experience: None,
            languages: vec![],
            citizenship: "UNKNOWN".into(),
            target_countries: vec![],
            remote_preference: "ANY".into(),
            cv_file_name: None,
            has_cv: false,
            updated_at: None,
            cv_check: None,
        });
    };
    let text = |c: &str| -> Result<String, sqlx::Error> { Ok(r.try_get::<Option<String>, _>(c)?.unwrap_or_default()) };
    Ok(TalentProfile {
        headline: r.try_get("headline")?,
        summary: r.try_get("summary")?,
        skills: split(&text("skills")?),
        years_experience: r.try_get("years_experience")?,
        languages: split(&text("languages")?),
        citizenship: r.try_get("citizenship")?,
        target_countries: split(&text("target_countries")?),
        remote_preference: r.try_get("remote_preference")?,
        cv_file_name: r.try_get("cv_file_name")?,
        has_cv: r.try_get("has_cv")?,
        updated_at: r
            .try_get::<Option<DateTime<Utc>>, _>("updated_at")?
            .as_ref()
            .map(instant),
        cv_check: r
            .try_get::<Option<String>, _>("cv_check")?
            .and_then(|c| serde_json::from_str(&c).ok()),
    })
}

pub async fn statuses_by_job(db: &PgPool, account_id: &str) -> Result<HashMap<String, String>, sqlx::Error> {
    let rows = sqlx::query("select job_id, status from harbor_applications where account_id=$1")
        .bind(account_id)
        .fetch_all(db)
        .await?;
    rows.iter()
        .map(|r| Ok((r.try_get("job_id")?, r.try_get("status")?)))
        .collect()
}

async fn profile(State(s): State<AppState>, me: Account) -> Result<Response, Problem> {
    Ok(json(&load_profile(&s.db, &me.id).await?))
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct SampleJob {
    id: String,
    title: String,
    company: String,
    country_code: Option<String>,
    location: Option<String>,
    #[serde(default)]
    remote: bool,
    #[serde(default)]
    tags: Vec<String>,
    description: String,
}

/// Stores the invented sample postings at start-up, like Java's ApplicationRunner and Go's LoadSamples.
pub async fn load_samples(db: &PgPool, path: &std::path::Path) -> Result<usize, Box<dyn std::error::Error>> {
    let samples: Vec<SampleJob> = serde_json::from_slice(&std::fs::read(path)?)?;
    for s in &samples {
        let tags: Vec<String> = s
            .tags
            .iter()
            .map(|t| t.replace(',', " ").trim().to_owned())
            .filter(|t| !t.is_empty())
            .collect();
        let visa = countries::visa_signal(&format!("{}\n{}", s.title, s.description));
        sqlx::query(
            "insert into harbor_jobs(id,source,title,company,country_code,location,remote,visa_signal,description,tags) \
             values($1,'SAMPLE',$2,$3,$4,$5,$6,$7,$8,$9) on conflict (id) do update set title=excluded.title, \
             company=excluded.company, country_code=excluded.country_code, location=excluded.location, remote=excluded.remote, \
             visa_signal=excluded.visa_signal, description=excluded.description, tags=excluded.tags, fetched_at=current_timestamp",
        )
        .bind(&s.id)
        .bind(crate::text::truncate(&s.title, 300))
        .bind(crate::text::truncate(&s.company, 200))
        .bind(&s.country_code)
        .bind(s.location.as_deref().map(|l| crate::text::truncate(l, 200)))
        .bind(s.remote)
        .bind(visa)
        .bind(crate::text::truncate(&s.description, 20000))
        .bind(crate::text::truncate(&tags.join(","), 1000))
        .execute(db)
        .await?;
    }
    Ok(samples.len())
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct CountryGuide {
    code: &'static str,
    name: &'static str,
    non_eu_route: &'static str,
    official_site: &'static str,
    official_url: &'static str,
}

const PERMIT_GUIDES: &[CountryGuide] = &[
    CountryGuide {
        code: "DK",
        name: "Denmark",
        non_eu_route: "Citizens outside the EU/EEA and Switzerland need a residence and work permit before they start work. Common routes are tied to a job offer, such as the Pay Limit scheme and the Positive Lists.",
        official_site: "New to Denmark (SIRI)",
        official_url: "https://www.nyidanmark.dk/en-GB",
    },
    CountryGuide {
        code: "SE",
        name: "Sweden",
        non_eu_route: "Citizens outside the EU/EEA and Switzerland need a work permit, usually applied for before travelling, based on a job offer whose pay and terms meet Swedish requirements.",
        official_site: "Swedish Migration Agency",
        official_url: "https://www.migrationsverket.se/English/Private-individuals/Working-in-Sweden.html",
    },
    CountryGuide {
        code: "NO",
        name: "Norway",
        non_eu_route: "Citizens outside the EU/EEA and Switzerland need a residence permit for work, most often as a skilled worker with a job offer.",
        official_site: "Norwegian Directorate of Immigration (UDI)",
        official_url: "https://www.udi.no/en/want-to-apply/work-immigration/",
    },
    CountryGuide {
        code: "CH",
        name: "Switzerland",
        non_eu_route: "Citizens outside the EU/EFTA can be hired only in limited numbers, mostly for highly qualified roles, and the employer usually has to show no suitable Swiss or EU/EFTA candidate was found. The employer applies.",
        official_site: "State Secretariat for Migration (SEM)",
        official_url: "https://www.sem.admin.ch/sem/en/home/themen/arbeit.html",
    },
];

async fn count(db: &PgPool, source: &str) -> i64 {
    sqlx::query_scalar("select count(*) from harbor_jobs where source=$1")
        .bind(source)
        .fetch_one(db)
        .await
        .unwrap_or(0)
}

/// GET /api/v1/harbor/sources. The Rust slice fetches no live job boards, so those are reported as off.
async fn sources(State(s): State<AppState>) -> Result<Response, Problem> {
    let mut countries = serde_json::Map::new();
    for (code, name) in countries::COUNTRIES {
        countries.insert((*code).into(), (*name).into());
    }
    Ok(json(&serde_json::json!({
        "sampleJobs": count(&s.db, "SAMPLE").await,
        "liveJobs": count(&s.db, "ARBEITNOW").await,
        "liveEnabled": false,
        "lastRefreshedAt": null,
        "companyJobs": count(&s.db, "COMPANY").await,
        "companyBoardsEnabled": false,
        "companyBoardsRefreshing": false,
        "companyBoardsRefreshedAt": null,
        "countries": countries,
        "permitGuides": PERMIT_GUIDES,
    })))
}

#[derive(serde::Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct ProfileInput {
    headline: Option<String>,
    summary: Option<String>,
    #[serde(default)]
    skills: Option<Vec<String>>,
    years_experience: Option<i32>,
    #[serde(default)]
    languages: Option<Vec<String>>,
    citizenship: Option<String>,
    #[serde(default)]
    target_countries: Option<Vec<String>>,
    remote_preference: Option<String>,
}

fn optional(v: Option<String>, max: usize, label: &str) -> Result<Option<String>, Problem> {
    let Some(c) = v.map(|v| v.trim().to_owned()).filter(|v| !v.is_empty()) else {
        return Ok(None);
    };
    if crate::text::len(&c) > max {
        return Err(Problem::bad_request(format!(
            "{label} can be at most {max} characters."
        )));
    }
    Ok(Some(c))
}

fn clean(values: Option<Vec<String>>, max_items: usize, max_length: usize) -> Result<Vec<String>, Problem> {
    let mut out: Vec<String> = Vec::new();
    for v in values.unwrap_or_default().iter().filter(|v| !v.trim().is_empty()) {
        let v = v.trim().replace(',', " ");
        if !out.contains(&v) {
            out.push(v);
        }
    }
    if out.len() > max_items || out.iter().any(|v| crate::text::len(v) > max_length) {
        return Err(Problem::bad_request(format!(
            "Keep lists short: at most {max_items} items of {max_length} characters."
        )));
    }
    Ok(out)
}

/// PUT /api/v1/harbor/profile: the person corrects what Harbor read from their CV.
async fn update_profile(State(s): State<AppState>, me: Account, body: axum::body::Bytes) -> Result<Response, Problem> {
    let input: ProfileInput = crate::web::decode(&body)?;
    let current = load_profile(&s.db, &me.id).await?;
    let headline = optional(input.headline, 200, "Headline")?;
    let summary = optional(input.summary, 2000, "Summary")?;
    let skills = skills::normalise(&input.skills.unwrap_or_default());
    if skills.len() > 60 {
        return Err(Problem::bad_request("Keep your profile to 60 skills or fewer."));
    }
    if input.years_experience.is_some_and(|y| !(0..=60).contains(&y)) {
        return Err(Problem::bad_request("Years of experience must be between 0 and 60."));
    }
    let languages = clean(input.languages, 20, 40)?;
    let citizen = input.citizenship.unwrap_or_else(|| "UNKNOWN".into());
    if !["EU_EEA", "SWISS", "OTHER", "UNKNOWN"].contains(&citizen.as_str()) {
        return Err(Problem::bad_request(
            "Choose EU/EEA, Swiss, another citizenship, or prefer not to say.",
        ));
    }
    let mut countries = clean(input.target_countries, 30, 2)?;
    for c in &mut countries {
        *c = c.to_uppercase();
        if c.len() != 2 || !c.bytes().all(|b| b.is_ascii_uppercase()) {
            return Err(Problem::bad_request("Use two-letter country codes such as DK or CH."));
        }
    }
    let remote = input.remote_preference.unwrap_or_else(|| "ANY".into());
    if !["ANY", "REMOTE_ONLY", "ONSITE"].contains(&remote.as_str()) {
        return Err(Problem::bad_request("Choose any, remote only, or on-site."));
    }
    sqlx::query(
        "insert into harbor_profiles(headline,summary,skills,years_experience,languages,citizenship,target_countries,\
         remote_preference,cv_file_name,account_id) values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10) \
         on conflict (account_id) do update set headline=excluded.headline,summary=excluded.summary,skills=excluded.skills,\
         years_experience=excluded.years_experience,languages=excluded.languages,citizenship=excluded.citizenship,\
         target_countries=excluded.target_countries,remote_preference=excluded.remote_preference,\
         cv_file_name=excluded.cv_file_name,updated_at=current_timestamp",
    )
    .bind(headline)
    .bind(summary)
    .bind(skills.join(","))
    .bind(input.years_experience)
    .bind(languages.join(","))
    .bind(&citizen)
    .bind(countries.join(","))
    .bind(&remote)
    .bind(current.cv_file_name)
    .bind(&me.id)
    .execute(&s.db)
    .await?;
    Ok(json(&load_profile(&s.db, &me.id).await?))
}
