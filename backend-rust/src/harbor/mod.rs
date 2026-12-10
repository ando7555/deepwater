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
        .route("/api/v1/harbor/profile", get(profile))
        .route("/api/v1/harbor/jobs", get(search::jobs))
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
