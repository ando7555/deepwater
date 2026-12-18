//! Google sign-in: the OAuth authorization-code flow. Java: GoogleAuthService. Go: internal/platform/google.go.
//! Google sends the browser back to /callback; the frontend then trades a one-minute code for a session, so a
//! session token never appears in a URL.

use std::time::Duration;

use axum::{
    body::Bytes,
    extract::{Query, State},
    http::{HeaderMap, HeaderValue, StatusCode, header},
    response::{IntoResponse, Response},
};
use chrono::Utc;
use serde::Deserialize;

use crate::{
    AppState, platform,
    web::{self, Problem},
};

const STATE_COOKIE: &str = "dw_oauth_state";

pub struct Google {
    pub client_id: String,
    pub client_secret: String,
    pub redirect_uri: String,
    pub frontend_url: String,
    pub cookie_path: String,
    http: reqwest::Client,
}

impl Google {
    pub fn new(
        client_id: String,
        client_secret: String,
        redirect_uri: String,
        frontend_url: String,
        cookie_path: String,
    ) -> Self {
        let http = reqwest::Client::builder()
            .timeout(Duration::from_secs(10))
            .build()
            .expect("http client");
        Self {
            client_id,
            client_secret,
            redirect_uri,
            frontend_url,
            cookie_path,
            http,
        }
    }

    fn authorization_url(&self, state: &str) -> String {
        format!(
            "https://accounts.google.com/o/oauth2/v2/auth?client_id={}&redirect_uri={}&response_type=code&scope={}&state={}&prompt=select_account",
            enc(&self.client_id),
            enc(&self.redirect_uri),
            enc("openid email profile"),
            enc(state)
        )
    }

    fn cookie(&self, value: &str, max_age: i64) -> HeaderValue {
        let secure = if self.redirect_uri.starts_with("https://") {
            "; Secure"
        } else {
            ""
        };
        let age = if max_age == 0 {
            "Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT".to_owned()
        } else {
            format!("Max-Age={max_age}")
        };
        HeaderValue::from_str(&format!(
            "{STATE_COOKIE}={value}; Path={}; {age}; HttpOnly{secure}; SameSite=Lax",
            self.cookie_path
        ))
        .expect("cookie")
    }

    fn redirect_to_frontend(&self, param: &str, value: &str) -> Response {
        let url = format!("{}/?{param}={}", self.frontend_url.trim_end_matches('/'), enc(value));
        (StatusCode::FOUND, [(header::LOCATION, url)]).into_response()
    }

    async fn fetch_user(&self, code: &str) -> Result<GoogleUser, reqwest::Error> {
        #[derive(Deserialize)]
        struct Token {
            #[serde(default)]
            access_token: String,
        }
        let token: Token = self
            .http
            .post("https://oauth2.googleapis.com/token")
            .form(&[
                ("code", code),
                ("client_id", &self.client_id),
                ("client_secret", &self.client_secret),
                ("redirect_uri", &self.redirect_uri),
                ("grant_type", "authorization_code"),
            ])
            .send()
            .await?
            .error_for_status()?
            .json()
            .await?;
        self.http
            .get("https://openidconnect.googleapis.com/v1/userinfo")
            .bearer_auth(token.access_token)
            .send()
            .await?
            .error_for_status()?
            .json()
            .await
    }
}

#[derive(Deserialize)]
struct GoogleUser {
    #[serde(default)]
    sub: String,
    #[serde(default)]
    email: String,
    #[serde(default)]
    name: String,
    #[serde(default)]
    email_verified: bool,
}

/// Like Java's URLEncoder: spaces become `+`.
fn enc(v: &str) -> String {
    let mut out = String::new();
    for b in v.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => out.push(b as char),
            b' ' => out.push('+'),
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

/// GET /api/v1/auth/google: a fresh state in a cookie, then off to Google.
pub async fn start(State(s): State<AppState>) -> Response {
    let state = uuid::Uuid::new_v4().to_string();
    let mut res = (
        StatusCode::FOUND,
        [(header::LOCATION, s.google.authorization_url(&state))],
    )
        .into_response();
    res.headers_mut()
        .append(header::SET_COOKIE, s.google.cookie(&state, 600));
    res
}

fn state_matches(state: &str, headers: &HeaderMap) -> bool {
    !state.is_empty()
        && headers
            .get_all(header::COOKIE)
            .iter()
            .filter_map(|v| v.to_str().ok())
            .flat_map(|v| v.split(';'))
            .any(|c| {
                c.trim()
                    .strip_prefix(&format!("{STATE_COOKIE}="))
                    .is_some_and(|v| constant_eq(v.as_bytes(), state.as_bytes()))
            })
}

fn constant_eq(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && a.iter().zip(b).fold(0u8, |acc, (x, y)| acc | (x ^ y)) == 0
}

/// GET /api/v1/auth/google/callback: Google sends the person back here.
pub async fn callback(
    State(s): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<std::collections::HashMap<String, String>>,
) -> Response {
    let mut res = finish_callback(&s, &headers, &q).await;
    res.headers_mut().append(header::SET_COOKIE, s.google.cookie("", 0));
    res
}

async fn finish_callback(s: &AppState, headers: &HeaderMap, q: &std::collections::HashMap<String, String>) -> Response {
    let g = &s.google;
    let code = q.get("code").map(String::as_str).unwrap_or("");
    let state = q.get("state").map(String::as_str).unwrap_or("");
    if q.contains_key("error") || code.is_empty() || !state_matches(state, headers) {
        let reason = if q.contains_key("error") { "cancelled" } else { "failed" };
        return g.redirect_to_frontend("login_error", reason);
    }
    let user = match g.fetch_user(code).await {
        Ok(u) => u,
        Err(e) => {
            tracing::warn!(error = %e, "Google sign-in failed");
            return g.redirect_to_frontend("login_error", "failed");
        }
    };
    if !user.email_verified || user.sub.is_empty() || user.email.is_empty() {
        return g.redirect_to_frontend("login_error", "unverified");
    }
    match login_or_register(s, &user).await {
        Ok(id) => match issue_login_code(s, &id).await {
            Ok(code) => g.redirect_to_frontend("login_code", &code),
            Err(e) => {
                tracing::warn!(error = %e, "Google sign-in failed");
                g.redirect_to_frontend("login_error", "failed")
            }
        },
        Err(e) => {
            tracing::warn!(error = %e, "Google sign-in failed");
            g.redirect_to_frontend("login_error", "failed")
        }
    }
}

/// Finds the account for a verified Google identity, linking it by email or creating it, in one transaction.
async fn login_or_register(s: &AppState, user: &GoogleUser) -> Result<String, sqlx::Error> {
    let mut tx = s.db.begin().await?;
    if let Some(id) = sqlx::query_scalar::<_, String>("select id from accounts where google_sub=$1")
        .bind(&user.sub)
        .fetch_optional(&mut *tx)
        .await?
    {
        tx.commit().await?;
        return Ok(id);
    }
    let email = user.email.trim().to_lowercase();
    let existing: Option<String> = sqlx::query_scalar("select id from accounts where email=$1")
        .bind(&email)
        .fetch_optional(&mut *tx)
        .await?;
    let id = match existing {
        Some(id) => {
            // Google verified this email. If the password account never confirmed it, whoever set that password may
            // not own the address: linking removes the password and ends its sessions.
            let taken_over = sqlx::query(
                "update accounts set google_sub=$1, password_hash=null, email_verified=true \
                 where id=$2 and google_sub is null and email_verified=false",
            )
            .bind(&user.sub)
            .bind(&id)
            .execute(&mut *tx)
            .await?
            .rows_affected()
                == 1;
            if taken_over {
                sqlx::query("delete from user_sessions where account_id=$1")
                    .bind(&id)
                    .execute(&mut *tx)
                    .await?;
            } else {
                sqlx::query("update accounts set google_sub=$1 where id=$2 and google_sub is null")
                    .bind(&user.sub)
                    .bind(&id)
                    .execute(&mut *tx)
                    .await?;
            }
            id
        }
        None => {
            let name = user.name.trim();
            let display = if name.is_empty() {
                email.split('@').next().unwrap_or("").to_owned()
            } else {
                name.chars().take(160).collect()
            };
            let id = uuid::Uuid::new_v4().to_string();
            sqlx::query("insert into accounts(id,name,email,google_sub,email_verified) values($1,$2,$3,$4,true)")
                .bind(&id)
                .bind(&display)
                .bind(&email)
                .bind(&user.sub)
                .execute(&mut *tx)
                .await?;
            id
        }
    };
    tx.commit().await?;
    Ok(id)
}

async fn issue_login_code(s: &AppState, account_id: &str) -> Result<String, sqlx::Error> {
    sqlx::query("delete from oauth_login_codes where expires_at<$1")
        .bind(Utc::now())
        .execute(&s.db)
        .await?;
    let code = uuid::Uuid::new_v4().to_string();
    sqlx::query("insert into oauth_login_codes(code,account_id,expires_at) values($1,$2,$3)")
        .bind(&code)
        .bind(account_id)
        .bind(Utc::now() + chrono::Duration::minutes(1))
        .execute(&s.db)
        .await?;
    Ok(code)
}

#[derive(Deserialize)]
struct Exchange {
    code: Option<String>,
}

/// POST /api/v1/auth/google/exchange: the frontend trades the one-time code for a session.
pub async fn exchange(State(s): State<AppState>, body: Bytes) -> Result<Response, Problem> {
    let Exchange { code } = web::decode(&body)?;
    let code = code.ok_or_else(Problem::unauthorized)?;
    let account: Option<String> =
        sqlx::query_scalar("select account_id from oauth_login_codes where code=$1 and expires_at>$2")
            .bind(&code)
            .bind(Utc::now())
            .fetch_optional(&s.db)
            .await?;
    let account = account.ok_or_else(Problem::unauthorized)?;
    let deleted = sqlx::query("delete from oauth_login_codes where code=$1")
        .bind(&code)
        .execute(&s.db)
        .await?
        .rows_affected();
    if deleted != 1 {
        return Err(Problem::unauthorized());
    }
    let (name, email): (String, String) = sqlx::query_as("select name,email from accounts where id=$1")
        .bind(&account)
        .fetch_one(&s.db)
        .await?;
    Ok(web::json(&platform::session(&s, &account, &name, &email).await?))
}
