//! Accounts and sessions: sign-up, password sign-in with a throttle, and resolving a bearer token.
//! Java: PlatformService and LoginThrottle. Go: internal/platform.

use std::{
    collections::HashMap,
    sync::Mutex,
    time::{Duration, Instant},
};

use axum::{body::Bytes, extract::State, http::StatusCode, response::Response};
use chrono::Utc;
use once_cell::sync::Lazy;
use regex::Regex;
use serde::{Deserialize, Serialize};
use sqlx::PgPool;

use crate::{
    AppState, text,
    web::{self, Problem},
};

const SESSION_TTL_DAYS: i64 = 7;
const BCRYPT_COST: u32 = 10; // Spring's BCryptPasswordEncoder default

static EMAIL: Lazy<Regex> = Lazy::new(|| Regex::new(r"^[^\s@]+@(?:[^\s@.]+\.)+[^\s@.]+$").unwrap());

/// What sign-up and sign-in return. `emailVerified` stays the text "true"/"false": the web app's contract.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Session {
    token: String,
    name: String,
    email: String,
    account_id: String,
    role: String,
    email_verified: String,
}

#[derive(Deserialize)]
pub struct Credentials {
    name: Option<String>,
    email: Option<String>,
    password: Option<String>,
}

/// POST /api/v1/auth/register
pub async fn register(State(s): State<AppState>, body: Bytes) -> Result<Response, Problem> {
    let c: Credentials = web::decode(&body)?;
    let (name, email, password) = (
        c.name.unwrap_or_default(),
        c.email.unwrap_or_default(),
        c.password.unwrap_or_default(),
    );
    if name.trim().is_empty()
        || text::len(&name) > 160
        || !EMAIL.is_match(&email)
        || email.len() > 320
        || text::len(&password) < 12
        || text::len(&password) > 72
    {
        return Err(Problem::bad_request(
            "Enter a name, valid email, and password of 12 to 72 characters.",
        ));
    }
    // bcrypt is slow on purpose; run it off the async workers so other requests keep flowing.
    let hash = tokio::task::spawn_blocking(move || bcrypt::hash(password, BCRYPT_COST))
        .await
        .expect("bcrypt task")
        .expect("bcrypt hash");
    let id = uuid::Uuid::new_v4().to_string();
    let (name, email) = (name.trim().to_owned(), email.trim().to_lowercase());
    let inserted = sqlx::query("insert into accounts(id,name,email,password_hash) values($1,$2,$3,$4)")
        .bind(&id)
        .bind(&name)
        .bind(&email)
        .bind(&hash)
        .execute(&s.db)
        .await;
    if let Err(sqlx::Error::Database(e)) = &inserted
        && e.code().as_deref() == Some("23505")
    {
        return Err(Problem::new(StatusCode::CONFLICT, "Email is already registered."));
    }
    inserted?;
    Ok(web::json(&session(&s, &id, &name, &email).await?))
}

#[derive(Deserialize)]
pub struct Login {
    email: Option<String>,
    password: Option<String>,
}

/// POST /api/v1/auth/login, with at most 5 failures per email in 15 minutes.
pub async fn login(State(s): State<AppState>, body: Bytes) -> Result<Response, Problem> {
    let l: Login = web::decode(&body)?;
    let (Some(email), Some(password)) = (l.email, l.password) else {
        return Err(Problem::unauthorized());
    };
    let normalized = email.trim().to_lowercase();
    if s.throttle.blocked(&normalized) {
        return Err(Problem::new(
            StatusCode::TOO_MANY_REQUESTS,
            "Too many sign-in attempts. Wait 15 minutes and try again.",
        ));
    }
    let row: Option<(String, String, String, Option<String>)> =
        sqlx::query_as("select id,name,email,password_hash from accounts where email=$1")
            .bind(&normalized)
            .fetch_optional(&s.db)
            .await?;
    let ok = match &row {
        Some((_, _, _, Some(hash))) => {
            let hash = hash.clone();
            tokio::task::spawn_blocking(move || bcrypt::verify(password, &hash).unwrap_or(false))
                .await
                .unwrap_or(false)
        }
        _ => false,
    };
    let Some((id, name, mail, _)) = row.filter(|_| ok) else {
        s.throttle.failure(&normalized);
        return Err(Problem::unauthorized());
    };
    s.throttle.success(&normalized);
    Ok(web::json(&session(&s, &id, &name, &mail).await?))
}

pub async fn session(s: &AppState, id: &str, name: &str, email: &str) -> Result<Session, Problem> {
    let token = uuid::Uuid::new_v4().to_string();
    sqlx::query("insert into user_sessions(token,account_id,expires_at) values($1,$2,$3)")
        .bind(&token)
        .bind(id)
        .bind(Utc::now() + chrono::Duration::days(SESSION_TTL_DAYS))
        .execute(&s.db)
        .await?;
    let verified: bool = sqlx::query_scalar("select email_verified from accounts where id=$1")
        .bind(id)
        .fetch_one(&s.db)
        .await?;
    let teacher = s.teacher_email.trim();
    let role = if !teacher.is_empty() && teacher.eq_ignore_ascii_case(email) {
        "TEACHER"
    } else {
        "LEARNER"
    };
    Ok(Session {
        token,
        name: name.to_owned(),
        email: email.to_owned(),
        account_id: id.to_owned(),
        role: role.to_owned(),
        email_verified: verified.to_string(),
    })
}

/// The account of a valid, unexpired session token.
pub async fn account_id(db: &PgPool, token: &str) -> Result<Option<String>, sqlx::Error> {
    sqlx::query_scalar("select account_id from user_sessions where token=$1 and expires_at>$2")
        .bind(token)
        .bind(Utc::now())
        .fetch_optional(db)
        .await
}

/// Failed password sign-ins per email, in memory: 5 in 15 minutes. One mutex, like the Go version.
#[derive(Default)]
pub struct LoginThrottle {
    failures: Mutex<HashMap<String, Vec<Instant>>>,
}

const MAX_FAILURES: usize = 5;
const MAX_TRACKED: usize = 10_000;
const SPAN: Duration = Duration::from_secs(15 * 60);

impl LoginThrottle {
    fn recent(map: &mut HashMap<String, Vec<Instant>>, email: &str) -> usize {
        let now = Instant::now();
        if let Some(list) = map.get_mut(email) {
            list.retain(|t| now.duration_since(*t) < SPAN);
            if list.is_empty() {
                map.remove(email);
                return 0;
            }
            return list.len();
        }
        0
    }
    pub fn blocked(&self, email: &str) -> bool {
        Self::recent(&mut self.failures.lock().unwrap(), email) >= MAX_FAILURES
    }
    pub fn failure(&self, email: &str) {
        let mut map = self.failures.lock().unwrap();
        if map.len() >= MAX_TRACKED {
            let now = Instant::now();
            map.retain(|_, list| list.iter().any(|t| now.duration_since(*t) < SPAN));
        }
        Self::recent(&mut map, email);
        map.entry(email.to_owned()).or_default().push(Instant::now());
    }
    pub fn success(&self, email: &str) {
        self.failures.lock().unwrap().remove(email);
    }
}
