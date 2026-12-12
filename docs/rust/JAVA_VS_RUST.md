# Java and Rust compared, with Deepwater's own code and measurements

This report goes with the Rust benchmark slice in `backend-rust/` and the live Java backend in `backend/`. It explains
what Rust is, shows the same Deepwater code in both languages, and gives every number we measured: start-up, memory,
speed, CPU per request, code size, and what that means for cost and maintenance.

Status: an experiment on a draft pull request. The Java backend stays live, and nothing here changes production. The
Rust code is a **benchmark slice**, not a full backend: sign-up, sign-in (email and Google), pricing, the Harbor talent
profile and the ranked Harbor job search, with the same HTTP contract as Java. Echo, Amber, exams, the assistant, MCP
and the AI workspace exist in Java only.

## 1. The short answer

| | Java 25 + Spring Boot 4.1 | Rust 1.97 + axum | Who wins |
|---|---|---|---|
| Start-up (first healthy answer) | 5.75 s default, **3.2 s tuned** | **0.02 to 0.06 s** | Rust, about 50 times |
| Memory when idle | 299 to 307 MB | **6 to 10 MB** | Rust, about 30 times |
| Peak memory under load | 735 MB default, **375 MB tuned** | **54 to 60 MB** | Rust, about 7 times |
| Live on Railway today (hourly average, 2026-12-11/12) | 853 MB (full backend, real users) | 6 MB (slice, test copy) | Rust (not the same amount of code) |
| Job search, before the shared fix | 10 req/s, p50 429 ms | 30 req/s, p50 128 ms | Rust, 3 times |
| **Job search, after the shared fix** | **176 req/s, p50 22 ms** | 150 req/s, p50 24 ms | **Java, by 15%** |
| Simple JSON (pricing) | 16,000 to 18,000 req/s | 49,000 to 111,000 req/s | Rust, 3 to 6 times |
| Database read (Harbor profile) | 8,265 req/s | 12,066 req/s | Rust, 1.5 times |
| Sign-in (bcrypt) | 32 req/s | 34 req/s | Same: bcrypt is slow on purpose |
| Answers the same? | | 16 of 16 requests byte-identical | Same |
| Lines of code for the same rules | 921 | 1,176 | Java, 22% shorter |
| What a user feels on the live site | about 150 to 180 ms per request | about 140 to 180 ms per request | Same: the network dominates |
| Owner's experience | Years | New | Java |

**Recommendation: keep Java live.** The one place Rust was clearly faster (job search) was fixed by an algorithm change
that made Java 18 times faster and now slightly faster than Rust. Rust's lasting advantages are memory and start-up,
which at Deepwater's size are worth a few dollars a month. Turn on the JVM tuning (section 6) to halve Java's memory.

## 2. What Rust is

Rust is a programming language that started at Mozilla and reached 1.0 in 2015, made for software that must be fast
and must not crash or leak memory.

- **No garbage collector.** Memory is freed when the value that owns it goes out of scope. The compiler's *borrow
  checker* allows either many readers or one writer of a value, never both at once.
- **Data races are compile errors.** Shared state must be wrapped in a type that is safe across threads
  (`Arc<Mutex<T>>`). Forgetting a lock does not compile; in Java it runs and fails under load.
- **No null and no exceptions.** A missing value is `Option<T>`, a failing call returns `Result<T, E>`, and `?` passes
  the error up.
- **No JIT and no warm-up.** The first request is as fast as the millionth.
- **Async needs a runtime library**, almost always **Tokio**.
- **The price:** a slow compiler, a steep learning curve, and more time spent satisfying the compiler.

| Step | Java (live) | Rust (`backend-rust/`) |
|---|---|---|
| Build | Gradle, bytecode, Spring Boot jar | `cargo build --release`, one native binary |
| Start | JVM loads classes, Spring builds beans, JIT warms up | OS starts binary, `main()` runs |
| Memory | Garbage collector, heap sized by the JVM | Ownership frees memory |
| Concurrency | Platform and virtual threads | `async` tasks on Tokio, threads for blocking work |
| Errors | Exceptions + `@RestControllerAdvice` | `Result<T, E>` and `?` |
| Missing values | `null`, `@Nullable` | `Option<T>` |
| HTTP | Spring Web MVC on Tomcat | `axum` 0.8 on `tokio` |
| Database | `JdbcTemplate`, HikariCP | `sqlx` 0.9 |
| JSON | Jackson | `serde`, `serde_json` |
| Password hashing | Spring Security BCrypt | `bcrypt` crate |
| Google sign-in calls | Spring `RestClient` | `reqwest` |
| Formatting | Spotless + Palantir | `rustfmt` |

## 3. The same Deepwater code in both languages

### 3.1 Signing in

Same rules in both: normalise the email, refuse after 5 failures in 15 minutes, check the bcrypt hash, open a session.

**Java** (`platform/PlatformService.java`):

```java
public Session login(String email, String password) {
    if (email == null || password == null) throw unauthorized();
    String normalizedEmail = email.strip().toLowerCase();
    if (throttle.isBlocked(normalizedEmail))
        throw new ResponseStatusException(
                HttpStatus.TOO_MANY_REQUESTS, "Too many sign-in attempts. Wait 15 minutes and try again.");
    var found = db.query("select id,name,email,password_hash from accounts where email=?",
            (rs, row) -> new String[] {rs.getString("id"), rs.getString("name"), rs.getString(EMAIL), rs.getString("password_hash")},
            normalizedEmail);
    if (found.isEmpty() || !passwords.matches(password, found.getFirst()[3])) {
        throttle.recordFailure(normalizedEmail);
        throw unauthorized();
    }
    throttle.recordSuccess(normalizedEmail);
    var account = found.getFirst();
    return session(account[0], account[1], account[2]);
}
```

**Rust** (`backend-rust/src/platform.rs`):

```rust
pub async fn login(State(s): State<AppState>, body: Bytes) -> Result<Response, Problem> {
    let l: Login = web::decode(&body)?;
    let (Some(email), Some(password)) = (l.email, l.password) else {
        return Err(Problem::unauthorized());
    };
    let normalized = email.trim().to_lowercase();
    if s.throttle.blocked(&normalized) {
        return Err(Problem::new(StatusCode::TOO_MANY_REQUESTS, "Too many sign-in attempts. Wait 15 minutes and try again."));
    }
    let row: Option<(String, String, String, Option<String>)> =
        sqlx::query_as("select id,name,email,password_hash from accounts where email=$1")
            .bind(&normalized)
            .fetch_optional(&s.db)
            .await?;                                   // a database error becomes a 500 problem here
    let ok = match &row {
        Some((_, _, _, Some(hash))) => {
            let hash = hash.clone();
            // bcrypt takes ~50 ms of CPU: run it off the async workers so other requests keep flowing.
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
```

What to notice:

- Java throws; Rust returns `Result` and uses `?`. Both are short, but Rust's signature says the function can fail.
- A Google-only account has no password hash: `null` in Java, `Option<String>` in Rust. Only Rust refuses to compile
  if that case is forgotten.
- **Rust's trap:** slow CPU work inside `async` code blocks one of Tokio's few worker threads, so bcrypt must go to
  `spawn_blocking`. Java's thread per request handles this for you.

### 3.2 Errors as problem details

Java has one global `@RestControllerAdvice`. In Rust the error type itself becomes the response, and `From` tells `?`
how to convert a database error, so a raw database message can never reach a user:

```rust
impl From<sqlx::Error> for Problem {
    fn from(err: sqlx::Error) -> Self {
        tracing::error!(error = %err, "database error");
        Self::new(StatusCode::INTERNAL_SERVER_ERROR,
            "Something went wrong on our side. Try again, and quote the request id if it keeps happening.")
    }
}
```

### 3.3 Shared state: the sign-in throttle

Java: `ConcurrentHashMap<String, Deque<Instant>>` plus `synchronized` around each deque. Rust puts the map *inside*
the mutex, so it cannot be reached without locking, and the lock is released automatically:

```rust
pub struct LoginThrottle { failures: Mutex<HashMap<String, Vec<Instant>>> }

pub fn failure(&self, email: &str) {
    let mut map = self.failures.lock().unwrap();     // the only way to reach the map
    Self::recent(&mut map, email);
    map.entry(email.to_owned()).or_default().push(Instant::now());
}                                                     // lock released here
```

### 3.4 The request id: ThreadLocal vs task-local

Java's `RequestIdFilter` puts the id into SLF4J's `MDC`, a `ThreadLocal`, which works because one request runs on one
thread. Rust's async tasks move between threads, so the slice uses a Tokio *task-local* instead
(`CURRENT.scope(RequestId(id), next.run(req))`).

### 3.5 Regular expressions

Harbor finds skills with word-edge rules ("Java" must not match "JavaScript"). Java uses a lookbehind,
`(?<![\p{L}\p{N}+#.])`. Rust's `regex` crate refuses lookaround (it can take exponential time), so the slice matches
the neighbouring character instead. One more trap: Rust's `\b` is a Unicode word edge, Java's is ASCII; the slice
writes `(?-u:\b)` so Polish and Danish letters behave as in Java.

### 3.6 JSON that matches byte for byte

| Detail | Java (Jackson) | Rust (serde) |
|---|---|---|
| Field order | Declaration order | Struct order (`preserve_order` for maps) |
| Sorted map keys | `TreeMap` | `BTreeMap` |
| Absent value | `null` | `Option::None` |
| Camel case | Getter names | `#[serde(rename_all = "camelCase")]` |

## 4. How we measured

- One cloud machine, 4 cores, 15 GB RAM. Each backend pinned to **2 cores** (like a 2 vCPU container), PostgreSQL 16 to
  a third core, the load tool [oha](https://github.com/hatoo/oha) to the fourth.
- Each backend had its own copy of the same database: 18 sample jobs plus 1,200 generated postings (1,218).
- The same fresh account on both: "Senior Java Backend Engineer", six skills, target countries Denmark and Sweden.
- Each endpoint: 10 s warm-up, 20 s measured. 32 parallel clients for light endpoints, 4 for ranking and bcrypt.
- Java 25, Rust 1.97 release build, both with a pool of 10 database connections.
- **Answers checked first:** 16 of 16 requests (health, pricing, sign-up errors, sign-in, profile, six job searches
  with filters, a bad number) gave byte-identical JSON, apart from random ids and times. Two extra profiles with skills
  outside the catalog and 200 postings each were also identical.

## 5. Round one: as written (2026-12-10)

| | Java (default JVM) | Rust |
|---|---|---|
| Time to first healthy answer | 5.75 s | 0.02 s |
| Memory when idle | 307 MB | 6 MB |
| Peak memory under load | 735 MB | 60 MB |
| OS threads | 68 | 8 |
| Program size | 116 MB jar + 330 MB JDK (full backend) | 7 MB binary (slice; 15 MB with Google sign-in) |

| Endpoint | What it does | Java | Rust |
|---|---|---|---|
| `GET /api/v1/pricing` | Small JSON, no database | 17,506 req/s, p99 5.0 ms | 111,235 req/s, p99 0.8 ms |
| `GET /actuator/health` | Pings the database | 2,439 req/s, p99 53.7 ms | 27,664 req/s, p99 1.8 ms |
| `GET /api/v1/harbor/profile` | Token lookup + one query | 7,359 req/s, p99 17.6 ms | 12,557 req/s, p99 4.8 ms |
| `GET /api/v1/harbor/jobs` | Rank 1,218 postings, 140 KB JSON | 10 req/s, p50 429 ms | 30 req/s, p50 128 ms |
| `POST /api/v1/auth/login` | bcrypt (cost 10) + session | 30 req/s, p50 132 ms | 34 req/s, p50 120 ms |

CPU time per request: pricing 0.11 vs 0.02 ms, profile 0.27 vs 0.13 ms, **job search 209 vs 63 ms**, sign-in 66 vs
59 ms.

## 6. Round two: making Java faster (2026-12-11)

Java Flight Recorder showed **75% of job search time in regular expressions**: every search re-read all 1,218 postings.

**Change 1 (code, both languages):** a posting's skills, job family, language need and hiring steps depend only on its
text, so `JobFacts` reads them once and `JobSearchService` keeps them until the posting changes. The score rule did not
change. Answers are still identical.

**Change 2 (Java settings, tested here, not applied live):**

| Setting | What it does |
|---|---|
| `-XX:AOTCache=app.aot` | Java 25 ahead-of-time cache: classes Spring loads at start are stored once in a training run and mapped at start |
| `-XX:+UseSerialGC` | One-thread garbage collector: less memory and fewer threads on 1 to 2 CPUs |
| `-Xmx256m` | Caps the heap; otherwise the JVM takes up to a quarter of the machine's RAM |
| `-Xss512k` | Smaller thread stacks |

| | Java before | Java, change 1 | **Java, changes 1 + 2** | Rust, change 1 |
|---|---|---|---|---|
| Start-up | 5.75 s | 6.6 s | **3.2 s** | 0.06 s |
| Idle memory | 307 MB | 303 MB | 299 MB | 10 MB |
| Peak memory under load | 735 MB | 1,105 MB | **375 MB** | 54 MB |
| Job search, req/s | 10 | 177 | **176** | 150 |
| Job search, p50 / p99 | 429 / 556 ms | 22 / 45 ms | **22 / 45 ms** | 24 / 61 ms |
| Job search, CPU per request | 209 ms | 9.4 ms | **8.5 ms** | 10 ms |
| Job search, first 15 s after start | 8 req/s | 119 req/s | 97 req/s | 164 req/s |
| Pricing, req/s | 17,506 | 17,954 | 16,091 | 49,000 to 111,000 * |
| Health, req/s | 2,439 | | 4,113 | 23,889 |
| Harbor profile, req/s | 7,359 | | 8,265 | 12,066 |
| Sign-in, req/s | 30 | 31 | 32 | 34 |

\* Tiny endpoints vary a lot on a shared cloud machine; Rust also gained a CORS layer for its test deploy (about 20% on
this endpoint). Database-bound and CPU-bound rows are stable within about 10%.

What it says:

1. **Job search: Java got 18 times faster** from one algorithm change, more than switching to Rust gave. Java is now
   slightly faster than Rust here, because the JIT is very good at long-running hot loops.
2. **Memory:** tuning halves Java's peak (735 → 375 MB). Rust still uses 7 times less under load and 30 times less idle.
3. **Start-up:** the AOT cache nearly halves Java's start (5.75 → 3.2 s). Rust still starts about 50 times faster.
4. **Framework overhead** (pricing, health, profile) stays 1.5 to 6 times in Rust's favour; sign-in is bcrypt and costs
   the same.

## 7. On Railway, as users see it (2026-12-12)

Railway metrics, hourly average over the last day: the live Java backend (all products, real traffic) uses **0.82 to
0.88 GB** of memory and about 0.002 vCPU; the Rust test copy (slice only, almost no traffic) uses **4 to 43 MB** and
almost no CPU. That is not a like-for-like size comparison, because Java holds every product, but it shows what an
untuned JVM takes in a container: more than double the 375 MB the tuned settings needed under load.

Twenty sequential requests from the cloud machine to each public URL: pricing took a median **176 ms on both**, health
**149 ms on Java and 141 ms on Rust**. Almost all of that is the network and TLS; the server's own 0.1 ms vs 0.02 ms is
invisible to a person. No load test was run against production.

## 8. Code size

Code lines without blanks, comments, imports and tests, for the rules that exist in both (`backend-rust/bench/loc.py`):

| Part | Java | Rust |
|---|---|---|
| Job match score | 79 | 120 |
| Hiring steps reader | 200 | 360 |
| Skill catalog | 135 | 175 |
| Job families and language need | 74 | 93 |
| Countries and work permits | 72 | 91 |
| Job search and filters (Rust includes the HTTP handler) | 269 | 219 |
| Pricing | 53 | 81 |
| Sign-in throttle | 39 | 37 |
| **Total** | **921** | **1,176** |

Rust needs about 28% more lines for the same rules, partly because `rustfmt` breaks long chains over more lines. Java
also wins on plumbing: Spring gives security, error handling and JSON for free, which Rust writes by hand. The whole
Rust slice is about 2,500 lines; the full Java backend about 12,500.

## 9. Impact on Deepwater

### Cost

Railway charges about $10 per GB of memory and $20 per vCPU per month ([pricing](https://railway.com/pricing), checked
2026-12-10).

| | Java | Rust |
|---|---|---|
| Memory today, per month | ~$8.50 (live, untuned, 0.85 GB) | ~$0.06 (slice) |
| Memory if tuned, per month | ~$3 to $3.75 | ~$0.10 to $0.55 |
| CPU for 10,000 job searches a day, after the fix | ~$0.02 | ~$0.02 |

At Deepwater's size the language changes the bill by a few dollars a month. It matters with many copies of the backend
(test copies, previews) or with scaling to zero, where Rust's start-up and memory win.

### Maintenance

| | Java | Rust |
|---|---|---|
| Owner's experience | Strong | New |
| Learning time for a Java developer | None | Weeks to months (ownership, lifetimes, async) |
| Framework | Spring: security, validation, scheduling, GraphQL, AI clients | Small libraries you assemble yourself |
| Bugs the compiler stops | Types | Types, null, data races, unhandled errors |
| AI model SDKs | Official Anthropic Java SDK, Spring AI | No official Anthropic SDK; plain HTTP |
| Feedback loop | Fast incremental | Slowest (about 8 s incremental, 1 min clean for the slice) |
| Hiring and help | Largest pool | Smaller, growing |

### Recommendation

1. **Keep Java live.** It has every feature and the owner knows it; the measured differences cost a few dollars today.
2. **Bring the job-search fix (`JobFacts`) to live Java** as its own pull request: 18 times faster search, no rule change.
3. **Turn on the JVM tuning on Railway:** half the memory and a 45% faster start. Railway builds Java without a
   Dockerfile today, so this needs a start command or Dockerfile that extracts the jar, runs the training run once at
   build time, and starts with `java -XX:AOTCache=app.aot -XX:+UseSerialGC -Xmx256m -Xss512k -jar app.jar`.
4. **Use Rust only for a separate CPU-heavy or always-small service** if one appears (embeddings, text processing,
   a tiny edge service). Round two showed the algorithm matters more than the language.

Items 2 and 3 change production and wait for the owner's go-ahead.

## 10. What the Rust slice does and does not do

Does: sign-up, sign-in, Google sign-in, sign-out, pricing, Harbor sources, profile read and save, ranked job search;
creates its own schema and sample jobs on an empty database; runs on Railway as a test copy
(https://frontend-rust-test-production.up.railway.app).

Does not: Echo (GraphQL), Amber, exams, the Harbor moving guide, companies, applications and CV upload, the assistant,
MCP, the AI workspace, email and Signal. Those answer 404 on the test copy.

## 11. How to run it

```bash
cd backend-rust
DB_URL=postgres://localhost:5432/deepwater DB_USER=postgres DB_PASSWORD=... PORT=8093 cargo run --release
cargo test
# benchmark and parity scripts: backend-rust/bench/ (bench.py java|rust, parity.py)
```
