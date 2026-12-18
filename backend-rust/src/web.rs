//! Errors as RFC 9457 problem details, the request id, and the signed-in account. In Java these are
//! ProblemDetailsAdvice, RequestIdFilter and Spring Security; in Go, web.WriteError, WithRequestID and WithAccount.

use axum::{
    extract::{FromRequestParts, Request, State},
    http::{HeaderMap, HeaderValue, StatusCode, request::Parts},
    middleware::Next,
    response::{IntoResponse, Response},
};
use once_cell::sync::Lazy;
use regex::Regex;
use serde::Serialize;

use crate::AppState;

/// An error that becomes a problem detail. `?` converts database errors into a 500 that reveals nothing.
#[derive(Debug)]
pub struct Problem {
    pub status: StatusCode,
    pub detail: String,
}

impl Problem {
    pub fn new(status: StatusCode, detail: impl Into<String>) -> Self {
        Self {
            status,
            detail: detail.into(),
        }
    }
    pub fn bad_request(detail: impl Into<String>) -> Self {
        Self::new(StatusCode::BAD_REQUEST, detail)
    }
    pub fn unauthorized() -> Self {
        Self::new(StatusCode::UNAUTHORIZED, "Sign in to continue.")
    }
}

impl From<sqlx::Error> for Problem {
    fn from(err: sqlx::Error) -> Self {
        tracing::error!(error = %err, "database error");
        Self::new(
            StatusCode::INTERNAL_SERVER_ERROR,
            "Something went wrong on our side. Try again, and quote the request id if it keeps happening.",
        )
    }
}

/// The request id of the current call, set by `request_id` and read when an error is written.
#[derive(Clone)]
pub struct RequestId(pub String);

tokio::task_local! {
    static CURRENT: RequestId;
    static PATH: String;
}

/// Java's ProblemDetailsAdvice: alphabetical field order, no default `type`.
#[derive(Serialize)]
struct AdviceProblem<'a> {
    detail: &'a str,
    instance: String,
    status: u16,
    title: &'a str,
    #[serde(rename = "requestId", skip_serializing_if = "Option::is_none")]
    request_id: Option<String>,
}

/// The security entry point's 401: type first, Spring's order.
#[derive(Serialize)]
struct EntryProblem<'a> {
    r#type: &'a str,
    title: &'a str,
    status: u16,
    detail: &'a str,
    instance: String,
    #[serde(rename = "requestId")]
    request_id: String,
}

fn title(status: StatusCode) -> &'static str {
    status.canonical_reason().unwrap_or("Error")
}

fn problem_json(body: impl Serialize, status: StatusCode) -> Response {
    let mut res = (status, serde_json::to_string(&body).unwrap_or_default()).into_response();
    res.headers_mut()
        .insert("content-type", HeaderValue::from_static("application/problem+json"));
    res
}

impl IntoResponse for Problem {
    fn into_response(self) -> Response {
        let request_id = CURRENT.try_with(|r| r.0.clone()).ok();
        let instance = PATH.try_with(|p| p.clone()).unwrap_or_default();
        problem_json(
            AdviceProblem {
                detail: &self.detail,
                instance,
                status: self.status.as_u16(),
                title: title(self.status),
                request_id,
            },
            self.status,
        )
    }
}

static SAFE_ID: Lazy<Regex> = Lazy::new(|| Regex::new(r"^[A-Za-z0-9._-]{8,64}$").unwrap());

/// Gives every call one id (a caller's safe X-Request-Id is kept), in the response header and every problem.
pub async fn request_id(req: Request, next: Next) -> Response {
    let id = req
        .headers()
        .get("x-request-id")
        .and_then(|v| v.to_str().ok())
        .filter(|v| SAFE_ID.is_match(v))
        .map(str::to_owned)
        .unwrap_or_else(|| uuid::Uuid::new_v4().to_string());
    let path = req.uri().path().to_owned();
    let mut res = CURRENT
        .scope(RequestId(id.clone()), PATH.scope(path, next.run(req)))
        .await;
    if let Ok(v) = HeaderValue::from_str(&id) {
        res.headers_mut().insert("x-request-id", v);
    }
    res
}

/// The signed-in person. Resolved once per request by `with_account` and read by handlers that need it.
#[derive(Clone, Debug)]
pub struct Account {
    pub id: String,
}

pub fn bearer(headers: &HeaderMap) -> Option<&str> {
    headers
        .get("authorization")?
        .to_str()
        .ok()?
        .strip_prefix("Bearer ")
        .map(str::trim)
        .filter(|t| !t.is_empty())
}

fn needs_sign_in(path: &str) -> bool {
    if path.starts_with("/api/v1/auth/") || path == "/api/v1/pricing" || path.starts_with("/actuator/health") {
        return false;
    }
    path.starts_with("/api/") || path.starts_with("/actuator/")
}

/// SessionTokenFilter + SecurityConfiguration: resolves the token, and answers 401 on /api/** without one.
pub async fn with_account(State(state): State<AppState>, mut req: Request, next: Next) -> Response {
    let account = match bearer(req.headers()) {
        Some(token) => crate::platform::account_id(&state.db, token).await.ok().flatten(),
        None => None,
    };
    match account {
        Some(id) => {
            req.extensions_mut().insert(Account { id });
        }
        None if req.method() != "OPTIONS" && needs_sign_in(req.uri().path()) => {
            let request_id = CURRENT.try_with(|r| r.0.clone()).unwrap_or_default();
            let status = StatusCode::UNAUTHORIZED;
            return problem_json(
                EntryProblem {
                    r#type: "about:blank",
                    title: title(status),
                    status: status.as_u16(),
                    detail: "Sign in to continue.",
                    instance: req.uri().path().to_owned(),
                    request_id,
                },
                status,
            );
        }
        None => {}
    }
    next.run(req).await
}

impl<S: Send + Sync> FromRequestParts<S> for Account {
    type Rejection = Problem;
    async fn from_request_parts(parts: &mut Parts, _: &S) -> Result<Self, Self::Rejection> {
        parts
            .extensions
            .get::<Account>()
            .cloned()
            .ok_or_else(Problem::unauthorized)
    }
}

/// Reads a JSON body like Spring does: anything unreadable is "Failed to read request".
pub fn decode<T: serde::de::DeserializeOwned>(body: &[u8]) -> Result<T, Problem> {
    if body.iter().all(u8::is_ascii_whitespace) {
        return Err(Problem::bad_request("Failed to read request"));
    }
    serde_json::from_slice(body).map_err(|_| Problem::bad_request("Failed to read request"))
}

/// JSON with Jackson's escaping: serde_json already leaves `&` alone (Go needed SetEscapeHTML(false)).
pub fn json<T: Serialize>(v: &T) -> Response {
    let mut res = serde_json::to_string(v).unwrap_or_default().into_response();
    res.headers_mut()
        .insert("content-type", HeaderValue::from_static("application/json"));
    res
}

/// CORS for the allowed origins: any method and header, preflight answered here, other origins refused.
pub async fn cors(State(allowed): State<std::sync::Arc<Vec<String>>>, req: Request, next: Next) -> Response {
    let origin = req
        .headers()
        .get("origin")
        .and_then(|v| v.to_str().ok())
        .map(str::to_owned);
    let preflight = req.method() == "OPTIONS" && req.headers().contains_key("access-control-request-method");
    let Some(origin) = origin else {
        return next.run(req).await;
    };
    if !allowed.contains(&origin) {
        if preflight {
            return (StatusCode::FORBIDDEN, "Invalid CORS request").into_response();
        }
        return next.run(req).await;
    }
    let mut res = if preflight {
        let mut res = StatusCode::OK.into_response();
        let h = res.headers_mut();
        if let Some(m) = req.headers().get("access-control-request-method") {
            h.insert("access-control-allow-methods", m.clone());
        }
        if let Some(hd) = req.headers().get("access-control-request-headers") {
            h.insert("access-control-allow-headers", hd.clone());
        }
        h.insert("access-control-max-age", HeaderValue::from_static("1800"));
        res
    } else {
        next.run(req).await
    };
    if let Ok(v) = HeaderValue::from_str(&origin) {
        res.headers_mut().insert("access-control-allow-origin", v);
        res.headers_mut().append("vary", HeaderValue::from_static("Origin"));
    }
    res
}
