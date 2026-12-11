# Java, Go and Rust compared, with Deepwater's own code and measurements

This report goes with the Rust benchmark slice in `backend-rust/`, the Go backend in `backend-go/` and the live Java backend in `backend/`. It follows the [Go for Java developers](../go/GO_FOR_JAVA_DEVELOPERS.md) guide and adds Rust: what Rust is, how the same Deepwater code looks in all three languages, how many lines each needs, what we measured on the same machine, and what each choice would mean for Deepwater's cost, maintenance and roadmap.

Status: an experiment on a draft pull request. Section 7 adds a second round (2026-12-11) in which Java was optimised and everything was measured again. The Java backend stays live, and nothing here changes production. The Rust code is a **benchmark slice**, not a full backend: it has sign-up, sign-in, pricing, the Harbor talent profile and the ranked Harbor job search, with the same HTTP contract as Java and Go. Everything else (Echo, Amber, exams, the assistant, MCP, the AI workspace) exists in Java and Go only.

## 1. What Rust is

Rust is a programming language that started at Mozilla and reached 1.0 in 2015. It was made for software that must be fast and must not crash or leak memory: browsers, operating systems, databases, and more and more network services.

What makes Rust different from Java and Go:

- **No garbage collector.** Memory is freed at a known point, when the value that owns it goes out of scope. The compiler checks this with the *borrow checker*: every value has one owner, and you can lend it out either to many readers or to one writer, never both at once.
- **Data races are compile errors.** A value can only be shared between threads if its type says it is safe (`Send` and `Sync`). Forgetting a lock around shared state does not compile, where Java and Go would let it run and fail under load.
- **No null and no exceptions.** A value that may be missing is `Option<T>`; an operation that may fail returns `Result<T, E>`. The `?` operator returns the error to the caller, so error paths are short but still visible in the signature.
- **Zero-cost abstractions.** Iterators, generics and closures compile to the same machine code you would write by hand. There is no JIT and no warm-up: the first request is as fast as the millionth.
- **Async needs a runtime library.** The language has `async`/`await`, but the scheduler comes from a library. Almost everyone uses **Tokio**, and so does this slice.
- **Slow compiler, strict rules.** The price for all of the above is a long compile, a steep learning curve and more time spent satisfying the compiler before the code runs.

## 2. How the three compare in one table

| Step | Java (live) | Go (`backend-go/`) | Rust (`backend-rust/`) |
|---|---|---|---|
| Build | Gradle compiles to bytecode, Spring Boot jar | `go build` to one native binary | `cargo build --release` to one native binary |
| Start | JVM loads classes, Spring builds beans, JIT warms up | OS starts binary, `main()` runs | OS starts binary, `main()` runs |
| Memory | Garbage collector, heap sized by the JVM | Garbage collector, one knob (`GOMEMLIMIT`) | No garbage collector: ownership frees memory |
| Concurrency | Platform and virtual threads | Goroutines | `async` tasks on Tokio, threads for blocking work |
| Errors | Exceptions + `@RestControllerAdvice` | `(value, error)` and `if err != nil` | `Result<T, E>` and `?` |
| Missing values | `null`, `@Nullable` | `nil` pointers (`*string`) | `Option<T>` |
| Shared state | `ConcurrentHashMap`, `synchronized` | `sync.Mutex` | `Arc<Mutex<T>>`, checked by the compiler |
| Formatting | Spotless + Palantir | `gofmt` | `rustfmt` |
| Packages | Maven Central | Go modules | crates.io via Cargo |

## 3. Which libraries the Rust slice uses

| Job | Java | Go | Rust crate |
|---|---|---|---|
| HTTP server and routing | Spring Web MVC on Tomcat | `net/http` (standard library) | `axum` 0.8 on `tokio` |
| Database | `JdbcTemplate`, HikariCP | `pgx` v5 pool | `sqlx` 0.9 (Postgres, runtime queries) |
| JSON | Jackson | `encoding/json` | `serde`, `serde_json` |
| Password hashing | Spring Security `BCryptPasswordEncoder` | `golang.org/x/crypto/bcrypt` | `bcrypt` |
| Regular expressions | `java.util.regex` | `regexp` (RE2) | `regex` |
| Logging | SLF4J + Logback | `log/slog` | `tracing` |
| Ids, time | `UUID`, `Instant` | `google/uuid`, `time` | `uuid`, `chrono` |

## 4. Side by side: the same Deepwater code in three languages

### 4.1 Signing in

The rules are the same in all three: normalise the email, refuse after 5 failures in 15 minutes, check the bcrypt hash, open a session.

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

**Go** (`internal/platform/platform.go`):

```go
func (s *Service) Login(ctx context.Context, email, password *string) (*Session, error) {
	if email == nil || password == nil {
		return nil, web.Unauthorized()
	}
	normalized := strings.ToLower(strings.TrimSpace(*email))
	if s.Throttle.Blocked(normalized) {
		return nil, web.TooMany("Too many sign-in attempts. Wait 15 minutes and try again.")
	}
	var id, name, mail string
	var hash *string
	err := s.DB.QueryRow(ctx, "select id,name,email,password_hash from accounts where email=$1", normalized).
		Scan(&id, &name, &mail, &hash)
	if errors.Is(err, pgx.ErrNoRows) || (err == nil && (hash == nil || bcrypt.CompareHashAndPassword([]byte(*hash), []byte(*password)) != nil)) {
		s.Throttle.Failure(normalized)
		return nil, web.Unauthorized()
	}
	if err != nil {
		return nil, err
	}
	s.Throttle.Success(normalized)
	return s.session(ctx, id, name, mail)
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

- Java throws, Go returns `error`, Rust returns `Result` and uses `?`. Rust's `?` is as short as Java's exceptions, but the signature says the function can fail, like Go.
- The missing password hash (a Google-only account) is `null` in Java, a `nil` pointer in Go and `Option<String>` in Rust. Only Rust refuses to compile if you forget that case.
- **Rust has one trap the others do not:** slow CPU work inside an `async` function blocks one of Tokio's few worker threads. bcrypt must go to `spawn_blocking`. Go's scheduler and Java's thread-per-request model handle this for you.

### 4.2 Errors as problem details

Java has one global `@RestControllerAdvice` that turns exceptions into RFC 9457 problem details. Go has `web.WriteError`. In Rust, the error type itself knows how to become a response, and `From` tells `?` how to convert a database error:

```rust
impl From<sqlx::Error> for Problem {
    fn from(err: sqlx::Error) -> Self {
        tracing::error!(error = %err, "database error");
        Self::new(StatusCode::INTERNAL_SERVER_ERROR,
            "Something went wrong on our side. Try again, and quote the request id if it keeps happening.")
    }
}

impl IntoResponse for Problem {
    fn into_response(self) -> Response { /* writes {detail, instance, status, title, requestId} */ }
}
```

Every handler then returns `Result<Response, Problem>`, and nothing can leak a raw database message to a user, because there is no other way for an error to leave a handler.

### 4.3 Shared state: the sign-in throttle

**Java** keeps a `ConcurrentHashMap<String, Deque<Instant>>` and `synchronized` blocks around each deque. **Go** keeps a plain map behind one `sync.Mutex`; nothing stops a future change from reading the map without the lock. **Rust**:

```rust
#[derive(Default)]
pub struct LoginThrottle {
    failures: Mutex<HashMap<String, Vec<Instant>>>,
}

pub fn failure(&self, email: &str) {
    let mut map = self.failures.lock().unwrap();     // the only way to reach the map
    Self::recent(&mut map, email);
    map.entry(email.to_owned()).or_default().push(Instant::now());
}                                                     // lock released here, automatically
```

The map lives *inside* the mutex, so it cannot be touched without locking, and the lock is released when `map` goes out of scope. The app state is shared as `Arc<LoginThrottle>`; if it were not thread-safe, `axum` would refuse to compile the router.

### 4.4 The request id: ThreadLocal, context, task-local

The request id must reach every log line and every error.

- **Java:** `RequestIdFilter` puts it into SLF4J's `MDC`, which is a `ThreadLocal`. This works because one request runs on one thread.
- **Go:** the id goes into `context.Context`, which every function takes as its first parameter.
- **Rust:** async tasks move between threads, so a thread-local would be wrong. The slice uses a Tokio *task-local*:

```rust
tokio::task_local! { static CURRENT: RequestId; }

pub async fn request_id(req: Request, next: Next) -> Response {
    let id = /* the caller's safe X-Request-Id, or a new UUID */;
    let mut res = CURRENT.scope(RequestId(id.clone()), next.run(req)).await;
    res.headers_mut().insert("x-request-id", HeaderValue::from_str(&id).unwrap());
    res
}
```

### 4.5 Regular expressions: the biggest performance difference in our code

Harbor finds skills with word-edge rules: "Java" must not match "JavaScript". Java uses a lookbehind:

```java
Pattern.compile("(?<![\\p{L}\\p{N}+#.])" + Pattern.quote(alias) + "(?![\\p{L}\\p{N}+#])", CASE_INSENSITIVE | UNICODE_CASE)
```

Go's RE2 and Rust's `regex` crate both refuse lookaround (it can make a regex take exponential time), so both match the neighbouring character instead:

```rust
Regex::new(&format!(r"(?i)(?:^|[^\p{{L}}\p{{N}}+#.]){}(?:$|[^\p{{L}}\p{{N}}+#])", regex::escape(alias)))
```

The same rules then run at very different speeds (section 6): Rust's `regex` crate compiles patterns to fast automata, Java's engine is JIT-compiled backtracking, and Go's RE2 implementation is known to be slow on case-insensitive Unicode patterns like these.

One more trap: in Rust, `\b` means a *Unicode* word edge, while in Java and Go it means an *ASCII* one. The slice writes `(?-u:\b)` to keep Java's meaning; without it, Polish and Danish letters would change which job family a posting falls into.

### 4.6 JSON that matches byte for byte

| Detail | Java (Jackson) | Go | Rust (serde) |
|---|---|---|---|
| Field order | Declaration order | Struct order | Struct order (`preserve_order` for maps) |
| `&` in strings | Written as `&` | Escaped as `\u0026` unless turned off | Written as `&` |
| Sorted map keys (`TreeMap`) | `TreeMap` | Go maps marshal sorted | `BTreeMap` |
| Absent value | `null` | `nil` pointer | `Option::None` |
| Camel case | Getter names | `json:"..."` tags | `#[serde(rename_all = "camelCase")]` |

## 5. How much code

Lines of code without blank lines, comments, imports and tests, for the rules that exist in all three languages:

| Part | Java | Go | Rust |
|---|---|---|---|
| Hiring steps reader | 200 | 297 | 249 |
| Skill catalog | 127 | 115 | 74 |
| Job families and language need | 74 | 101 | 57 |
| Job search and filters (Rust includes the HTTP handler) | 121 | 174 | 177 |
| Pricing | 53 | 75 | 66 |
| Sign-in throttle | 39 | 53 | 32 |
| **Total** | **614** | **815** | **655** |

(The match score and the country rules are left out: their files hold different amounts of code in each language. `backend-rust/bench/loc.py` prints all rows.)

Rust needs about 7% more lines than Java and about 20% fewer than Go for the same rules. Go is longer because of `if err != nil` and explicit loops; Rust's iterators and `?` keep it close to Java. Java still wins on plumbing: Spring gives the security filter, error advice and JSON for free, which Rust and Go write by hand (`web.rs` is 156 lines in Rust).

The whole Rust slice is 1,308 code lines in 12 files. For scale, the full backends are 12,491 lines (Java, 112 files) and 15,071 lines (Go, 71 files).

## 6. Measured on this project

### How we measured

- One cloud machine with 4 CPU cores and 15 GB RAM. Each backend was pinned to **2 cores** (like a 2 vCPU container), PostgreSQL 16 to a third core and the load tool ([oha](https://github.com/hatoo/oha)) to the fourth.
- Each backend had its own copy of the same database: the 18 sample jobs plus 1,200 generated postings (1,218 in total), a quarter with a written hiring process.
- A fresh account with the same profile on each server: headline "Senior Java Backend Engineer", six skills, target countries Denmark and Sweden.
- For each endpoint: 10 seconds warm-up, then 20 seconds measured. 32 parallel clients for light endpoints, 4 for the heavy ones (ranking and bcrypt).
- Java 25 with default JVM settings, Go 1.26, Rust 1.97 release build. Pool sizes as configured: Java HikariCP 10, Go pgx default (4 on 2 cores), Rust 10.
- **Before measuring, the answers were checked:** 16 of 16 requests (health, pricing, sign-up errors, sign-in, profile, six job searches with filters, a bad number) gave byte-identical JSON in all three, apart from random ids and timestamps.

### Start, memory, size

| | Java | Go | Rust |
|---|---|---|---|
| Time to first healthy answer | 5.75 s | 0.08 s | 0.02 s |
| Memory when idle | 307 MB | 32 MB | 6 MB |
| Peak memory under load | 735 MB | 53 MB | 60 MB |
| OS threads at the end | 68 | 9 | 8 |
| Program size | 116 MB jar + 330 MB JDK | 42 MB binary (whole backend) | 7.2 MB binary (slice only) |
| Clean release build | not timed here | 43 s (whole backend) | 48 s (slice only) |

Java's peak memory is high because the JVM takes up to a quarter of the machine's RAM for its heap when nobody sets `-Xmx`; on Railway it was 349 MB. Rust's peak comes from the memory allocator keeping freed memory for reuse; it holds steady at about 60 MB.

### Throughput and latency (after warm-up)

| Endpoint | What it does | Java | Go | Rust |
|---|---|---|---|---|
| `GET /api/v1/pricing` | Small JSON, no database | 17,506 req/s, p99 5.0 ms | 70,509 req/s, p99 2.7 ms | 111,235 req/s, p99 0.8 ms |
| `GET /actuator/health` | Checks the database | 2,439 req/s, p99 53.7 ms | 26,688 req/s, p99 3.6 ms | 27,664 req/s, p99 1.8 ms |
| `GET /api/v1/harbor/profile` | Token lookup + one query | 7,359 req/s, p99 17.6 ms | 10,404 req/s, p99 6.3 ms | 12,557 req/s, p99 4.8 ms |
| `GET /api/v1/harbor/jobs` | Rank 1,218 postings, 140 KB JSON | 10 req/s, p50 429 ms | 3 req/s, p50 1,152 ms | 30 req/s, p50 128 ms |
| `POST /api/v1/auth/login` | bcrypt (cost 10) + session | 30 req/s, p50 132 ms | 36 req/s, p50 111 ms | 34 req/s, p50 120 ms |

CPU time per request:

| Endpoint | Java | Go | Rust |
|---|---|---|---|
| Pricing | 0.11 ms | 0.02 ms | 0.02 ms |
| Harbor profile | 0.27 ms | 0.12 ms | 0.13 ms |
| Harbor job search | 209 ms | 605 ms | 63 ms |
| Sign-in | 66 ms | 56 ms | 59 ms |

Cold start, job search in the first 15 seconds after start: Java 8 req/s with p99 1,249 ms (the JIT is still compiling), Go 3 req/s, Rust 31 req/s, the same as warm.

### What the numbers say

1. **Simple endpoints:** Rust and Go are 4 to 6 times faster than Java on pricing, and as soon as the database is involved (profile), the gap shrinks to 1.4 to 1.7 times, because PostgreSQL does most of the work. Java's health check is slow because Spring Actuator's health endpoint does much more than a ping.
2. **Heavy endpoint, job search:** Rust is 3 times faster than Java and 10 times faster than Go. Almost all of that time is the regular expression rules (about 150 skill patterns and the language rules checked against every posting). Go is slowest here despite being fast elsewhere: its regex engine, not the language, is the bottleneck.
3. **Sign-in:** about the same in all three (Java 10% slower), because bcrypt is deliberately slow and costs the same in any language.
4. **The biggest win does not need a new language.** Ranking re-reads every posting on every request. Reading each posting's skills, family and language need once, when it is imported, and storing the result, would make job search faster in Java, Go and Rust alike, likely by more than the language switch.

## 7. Round two: making Java faster (2026-12-11)

The owner asked to improve Java and measure again. Two changes, both on the draft branch only; live Java is untouched.

### What was slow

Java Flight Recorder during job search showed where the time went: **about 75% in regular expressions**, mostly Harbor's
skill catalog and language rules re-reading all 1,218 postings on every search. Half of that was the lookbehind
`(?<![\p{L}\p{N}+#.])`, which Java tries at every character of every description.

### Change 1: read each posting once (code)

The skills, job family, language need and hiring steps of a posting depend only on its text, not on who searches. A new
`JobFacts` record holds them, and `JobSearchService` keeps one per posting until the posting changes (same id with new
text is read again; postings that leave the catalog are dropped). The person's skills are looked up in the catalog once
per search instead of once per posting. The score rule did not change, and a skill the catalog does not know still uses
its own regular expression.

The same change went into Go and Rust, so the comparison stays fair. Answers are still identical in all three (16 of 16
requests, plus two profiles with skills outside the catalog, 200 postings each).

### Change 2: tune the JVM for a small container (settings)

| Setting | What it does |
|---|---|
| `-XX:AOTCache=app.aot` | Java 25's ahead-of-time cache: classes Spring loads at start-up are stored once in a training run and mapped at start. Needs the jar extracted with `java -Djarmode=tools -jar app.jar extract` and one training run with `-XX:AOTCacheOutput=app.aot -Dspring.context.exit=onRefresh`. |
| `-XX:+UseSerialGC` | One-thread garbage collector: less memory and fewer threads than the default G1, the right choice for 1 to 2 CPUs. |
| `-Xmx256m` | Caps the heap; without it the JVM takes up to a quarter of the machine's RAM. |
| `-Xss512k` | Smaller thread stacks. |

### Results, same machine and method as section 6

| | Java before | Java, change 1 | Java, changes 1 + 2 | Go, change 1 | Rust, change 1 |
|---|---|---|---|---|---|
| Start-up | 5.75 s | 6.6 s | **3.2 s** | 0.07 s | 0.06 s |
| Idle memory | 307 MB | 303 MB | 299 MB | 32 MB | 10 MB |
| Peak memory under load | 735 MB | 1,105 MB | **375 MB** | 59 MB | 54 MB |
| Job search, req/s | 10 | 177 | **176** | 122 | 150 |
| Job search, p50 / p99 | 429 / 556 ms | 22 / 45 ms | **22 / 45 ms** | 32 / 58 ms | 24 / 61 ms |
| Job search, CPU per request | 209 ms | 9.4 ms | **8.5 ms** | 15 ms | 10 ms |
| Job search, first 15 s after start | 8 req/s | 119 req/s | 97 req/s | 85 req/s | 164 req/s |
| Pricing, req/s | 17,506 | 17,954 | 16,091 | 80,350 | 49,000 to 111,000 * |
| Sign-in, req/s | 30 | 31 | 32 | 36 | 34 |

\* Small, very fast endpoints vary a lot between runs on this shared cloud machine; Rust also gained a CORS layer for the
test deploy since the first run (about 20% on this endpoint). The database-bound and CPU-bound rows are stable to within
about 10% across repeated runs.

### What round two says

1. **Job search got 18 times faster in Java** (10 → 176 requests per second, 429 → 22 ms), from one algorithm change.
   That is far more than switching language gave: before the change, Rust was 3 times faster than Java; after the change
   in all three, Java, Go and Rust are within 1.5 times of each other, and **Java is now the fastest of the three** on
   this endpoint, because its JIT and Jackson are very good at long-running hot loops.
2. **Memory: tuning halves Java's footprint under load** (735 → 375 MB) at no cost in speed. Without a cap, the cache
   change let the JVM grow to 1.1 GB, which on Railway is paid memory. Go and Rust still use 6 to 7 times less.
3. **Start-up: the AOT cache cuts Java's start nearly in half** (5.75 → 3.2 s). Go and Rust still start 50 times faster.
4. **What did not change:** sign-in is bcrypt and costs the same everywhere; pricing and profile are framework and
   database overhead, where Go and Rust stay ahead.

### How to turn the tuning on for live Java (not done)

Railway builds the Java backend without a Dockerfile today. To use the tuning, the start command (or a Dockerfile) would
extract the jar, run the training run once at build time, and start with
`java -XX:AOTCache=app.aot -XX:+UseSerialGC -Xmx256m -Xss512k -jar app.jar`. The AOT cache file (about 100 MB) must be
built with the same JDK and the same jar it is used with. This needs the owner's go-ahead because it changes how
production starts.

## 8. Impact on Deepwater

### Cost

Railway charges for what a service uses: about $10 per GB of memory per month and $20 per vCPU per month ([Railway pricing](https://railway.com/pricing), checked 2026-12-10).

| | Java | Go | Rust |
|---|---|---|---|
| Idle memory cost per month | ~$3.00 to $3.50 | ~$0.30 | ~$0.06 |
| CPU for 10,000 job searches a day, per month (first run) | ~$0.50 | ~$1.40 | ~$0.15 |
| The same after round two (section 7) | ~$0.02 | ~$0.04 | ~$0.02 |
| Memory under load after round two, per month | ~$3.75 (tuned) | ~$0.60 | ~$0.55 |

At Deepwater's size the language changes the bill by a few dollars a month. It would start to matter with many thousands of active users, or with several copies of the backend (test environments, the Go test copy, previews), where Java's idle memory is multiplied.

### Performance users can feel

- **Restarts and deploys:** Java needs about 6 seconds to start and another minute to warm up; Go and Rust answer in a fraction of a second at full speed. This matters for scaling to zero and for fast deploys.
- **Job search:** in the first run a person waited about 0.4 s on Java, 1.2 s on Go and 0.13 s on Rust. After round two (section 7) it is about 0.02 s in all three.
- **Everything else** (lessons, Amber, exams, the assistant) waits on the database or on the AI model, where the language makes no visible difference.

### Maintenance

| | Java | Go | Rust |
|---|---|---|---|
| Owner's experience | Strong (years of Java and Spring) | New | New |
| Time to learn for a Java developer | None | Days to weeks | Weeks to months (ownership, lifetimes, async) |
| Ready-made framework | Spring: security, validation, scheduling, GraphQL, AI clients | Standard library + small libraries | Small libraries you assemble yourself |
| Bugs the compiler stops | Types | Types | Types, null, data races, unhandled errors |
| AI model SDKs | Official Anthropic Java SDK, Spring AI | Official Anthropic Go SDK | No official Anthropic SDK; plain HTTP |
| Compile and feedback loop | Slow start, fast incremental | Fastest | Slowest (8 s incremental, ~1 min clean for 1,300 lines) |
| Hiring and help | Largest pool | Large | Smaller, growing |

### For the project

- **Keep Java live.** It is what the owner knows best, it has every feature, and the measured differences cost a few dollars at today's scale. The owner also chose Java/Spring for the AI workspace (2026-11-19).
- **Use the numbers where they matter.** If one part becomes CPU-heavy (Harbor matching, future text or embedding work), it can move into its own small service. Round two showed that the algorithm matters more than the language there; Rust's lasting advantages are memory and start-up.
- **Fix the algorithm first.** Done in round two: reading each posting once made Java job search 18 times faster, more than any rewrite.
- **Tune the JVM before thinking about a rewrite.** The AOT cache, Serial GC and a heap cap give Java half the memory and a 45% faster start (section 7).
- **Go stays the middle option:** easy to learn and fast to start, but slow on our regex-heavy rules unless they are rewritten.

## 9. What the Rust slice does not do yet

- Only sign-up, sign-in, pricing, Harbor profile and job search. Echo phrase cards (GraphQL) were left out of the slice to keep the benchmark on REST; everything else stays Java and Go only.
- It does not run `schema.sql`; it expects a database that Java or Go has set up.
- No Google sign-in, email verification, phone or e-mail sending on sign-up.
- The Docker image (`backend-rust/Dockerfile`) was written but not built, because the cloud sandbox has no Docker daemon.
- Not deployed anywhere.

## 10. How to run it

```bash
# A database set up by the Java or Go backend, then:
cd backend-rust
DB_URL=postgres://localhost:5432/deepwater DB_USER=postgres DB_PASSWORD=... PORT=8093 cargo run --release
cargo test            # the hiring-steps reader tests
```

The benchmark scripts used for section 6 are in `backend-rust/bench/`.
