//! Deepwater backend in Rust: a benchmark slice of the Java (Spring Boot) and Go backends with the same HTTP
//! contract: health, sign-up, sign-in, pricing, the Harbor profile and the ranked Harbor job search.
//! Reads the same environment variables and the same PostgreSQL schema.

mod google;
mod harbor;
mod platform;
mod pricing;
mod text;
mod web;

use std::{collections::HashMap, env, sync::Arc, time::Instant};

use axum::{
    Router,
    extract::State,
    http::StatusCode,
    middleware,
    response::{IntoResponse, Response},
    routing::{get, post},
};
use sqlx::{PgPool, postgres::PgPoolOptions};

/// Everything a handler can reach. Cloned per request: every field is a cheap handle.
#[derive(Clone)]
pub struct AppState {
    pub db: PgPool,
    pub throttle: Arc<platform::LoginThrottle>,
    pub teacher_email: Arc<str>,
    pub payment_links: Arc<HashMap<String, String>>,
    pub google: Arc<google::Google>,
    pub job_facts: Arc<harbor::facts::FactsCache>,
}

fn var(key: &str, fallback: &str) -> String {
    env::var(key)
        .ok()
        .filter(|v| !v.is_empty())
        .unwrap_or_else(|| fallback.to_owned())
}

/// DB_URL as Spring takes it (jdbc:postgresql://host/db) or as a plain postgres:// URL; DB_USER/DB_PASSWORD apply.
fn database_url() -> String {
    let raw = var(
        "DB_URL",
        &var("DATABASE_URL", "postgres://postgres@localhost:5432/deepwater"),
    );
    let url = raw
        .strip_prefix("jdbc:")
        .unwrap_or(&raw)
        .replacen("postgresql://", "postgres://", 1);
    let (user, password) = (var("DB_USER", ""), var("DB_PASSWORD", ""));
    if user.is_empty() || url.contains('@') {
        return url;
    }
    let rest = url.strip_prefix("postgres://").unwrap_or(&url);
    let auth = if password.is_empty() {
        user
    } else {
        format!("{user}:{password}")
    };
    format!("postgres://{auth}@{rest}")
}

/// Up only when the database answers, like Spring's DataSourceHealthIndicator and the Go version's ping.
async fn health(State(s): State<AppState>) -> Response {
    match sqlx::query("select 1").execute(&s.db).await {
        Ok(_) => web::json(&serde_json::json!({"groups": ["liveness", "readiness"], "status": "UP"})),
        Err(_) => (
            StatusCode::SERVICE_UNAVAILABLE,
            web::json(&serde_json::json!({"status": "DOWN"})),
        )
            .into_response(),
    }
}

/// The local Vite dev servers plus DEEPWATER_CORS_ALLOWED_ORIGINS (comma-separated), like Java and Go.
fn cors_origins() -> Arc<Vec<String>> {
    let mut list: Vec<String> = [
        "http://127.0.0.1:5173",
        "http://localhost:5173",
        "http://127.0.0.1:5174",
        "http://localhost:5174",
    ]
    .map(String::from)
    .to_vec();
    let extra = var(
        "DEEPWATER_CORS_ALLOWEDORIGINS",
        &var("DEEPWATER_CORS_ALLOWED_ORIGINS", ""),
    );
    list.extend(
        extra
            .split(',')
            .map(str::trim)
            .filter(|o| !o.is_empty())
            .map(String::from),
    );
    Arc::new(list)
}

#[tokio::main]
async fn main() {
    let started = Instant::now();
    tracing_subscriber::fmt().with_target(false).init();

    let db = PgPoolOptions::new()
        .max_connections(var("DB_POOL_SIZE", "10").parse().unwrap_or(10))
        .connect(&database_url())
        .await
        .expect("cannot reach PostgreSQL");

    // With DEEPWATER_RESOURCES set (the Java resources folder), set up an empty database like Java and Go do:
    // run the shared, idempotent schema.sql and store the sample job postings.
    if let Ok(dir) = env::var("DEEPWATER_RESOURCES") {
        let dir = std::path::Path::new(&dir);
        let schema = std::fs::read_to_string(dir.join("schema.sql")).expect("cannot read schema.sql");
        sqlx::raw_sql(sqlx::AssertSqlSafe(schema))
            .execute(&db)
            .await
            .expect("schema.sql failed");
        let n = harbor::load_samples(&db, &dir.join("harbor/sample-jobs.json"))
            .await
            .expect("sample jobs failed");
        tracing::info!("schema ready, {n} sample jobs stored");
    }

    let links = [
        ("exam-pl", "EXAM_PL"),
        ("exam-da", "EXAM_DA"),
        ("exam-de", "EXAM_DE"),
        ("course-da", "COURSE_DA"),
        ("course-de", "COURSE_DE"),
    ]
    .into_iter()
    .map(|(k, v)| (k.to_owned(), var(&format!("PAYMENT_LINK_{v}"), "")))
    .collect();
    let state = AppState {
        db,
        throttle: Arc::default(),
        teacher_email: var("DEEPWATER_TEACHER_EMAIL", "").into(),
        payment_links: Arc::new(links),
        job_facts: Arc::default(),
        google: Arc::new(google::Google::new(
            var("GOOGLE_CLIENT_ID", ""),
            var("GOOGLE_CLIENT_SECRET", ""),
            var(
                "GOOGLE_REDIRECT_URI",
                "http://localhost:8081/api/v1/auth/google/callback",
            ),
            var("FRONTEND_BASE_URL", "http://localhost:5173"),
            var("DEEPWATER_AUTH_STATE_COOKIE_PATH", "/api/v1/auth/google"),
        )),
    };

    let app = Router::new()
        .route("/actuator/health", get(health))
        .route("/api/v1/auth/register", post(platform::register))
        .route("/api/v1/auth/login", post(platform::login))
        .route("/api/v1/auth/google", get(google::start))
        .route("/api/v1/auth/google/callback", get(google::callback))
        .route("/api/v1/auth/google/exchange", post(google::exchange))
        .route("/api/v1/pricing", get(pricing::pricing))
        .merge(harbor::routes())
        .layer(middleware::from_fn_with_state(state.clone(), web::with_account))
        .layer(middleware::from_fn(web::request_id))
        .layer(middleware::from_fn_with_state(cors_origins(), web::cors))
        .with_state(state);

    let address = format!("{}:{}", var("SERVER_ADDRESS", "127.0.0.1"), var("PORT", "8081"));
    let listener = tokio::net::TcpListener::bind(&address).await.expect("cannot listen");
    tracing::info!(
        "Deepwater (Rust) listening on {address}, started in {:?}",
        started.elapsed()
    );
    axum::serve(listener, app).await.unwrap();
}
