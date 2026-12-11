# Go for Java developers, explained with Deepwater's own code

This guide goes with the Go version of the backend in `backend-go/`. It sits next to the Java backend in `backend/` and does the same job. It explains what Go is, how it works, which libraries the Go backend uses, and how Go compares with the Java 25 and Spring Boot 4 code that runs Deepwater today. Every example comes from this repository.

Status: the Go backend is an experiment on a draft pull request. The Java backend stays live, and nothing here changes production.

## 1. What Go is

Go is a programming language that Google released in 2009. It was made for network services that a large team has to keep running: it is simple to read, compiles fast, starts fast and handles many requests at the same time.

What makes Go different from Java:

- **It compiles to one native program.** `go build` produces a single executable file with everything inside, so there is no JVM, no classpath and no fat jar. The Deepwater backend becomes one 42 MB file that runs on an empty Linux image.
- **It has a small language and a big standard library.** There are no classes, no inheritance, no annotations, no checked exceptions and no dependency injection container. HTTP servers, JSON, crypto, templates and testing all come with the language.
- **Concurrency is built in.** A *goroutine* is a very cheap thread (it starts with a few KB of stack), and a *channel* passes values between goroutines. Java 21+ virtual threads are the closest Java feature, and they were inspired by the same idea.
- **Errors are values.** A function returns `(result, error)` and the caller checks `if err != nil`. Nothing is thrown up the stack.
- **Formatting is decided for you.** `gofmt` formats every file the same way. That is the job Spotless and Palantir Java Format do for us in Java.

## 2. How Go works

| Step | Java (Deepwater today) | Go (`backend-go/`) |
|---|---|---|
| Build | Gradle compiles `.java` to bytecode and packs a Spring Boot jar | `go build` compiles straight to machine code |
| Run | The JVM loads classes, Spring scans components, builds beans, then the JIT warms up | The operating system starts the binary and `main()` runs |
| Memory | Garbage-collected heap, tuned with `-Xmx` and GC flags | Garbage-collected heap with one setting (`GOMEMLIMIT`), short pauses by design |
| Concurrency | Threads, virtual threads, `ExecutorService` | Goroutines and channels |
| Dependencies | Maven Central through Gradle | Go modules (`go.mod`, `go.sum`), downloaded from the module proxy |
| Tests | JUnit 5, AssertJ, Spring Boot Test, Testcontainers | `go test` with the standard `testing` package |

A Go program is made of **packages** (one folder = one package). A name that starts with a capital letter is public (`Register`), and a lowercase name is private to its package (`session`). That one rule replaces `public`, `private` and `protected`.

## 3. Which libraries the Go backend uses

Go projects usually pick a few small libraries instead of one big framework like Spring. These are the ones in `backend-go/go.mod`:

| Need | Java (Spring) | Go | Why this choice |
|---|---|---|---|
| HTTP server and routing | Spring MVC, `@RestController` | **`net/http`** from the standard library, with Go 1.22 route patterns such as `POST /api/v1/amber/meetings/{id}/accept` | The standard library is enough now; no framework needed |
| Database | `JdbcTemplate`, HikariCP | **`pgx/v5`** with its built-in pool `pgxpool` | The fastest and most complete PostgreSQL driver for Go |
| GraphQL | Spring for GraphQL | **`gqlgen`**, which generates Go code from the same `schema.graphqls` file | Schema-first like the Java side, so both backends use one schema file |
| Claude | Anthropic Java SDK | **`anthropic-sdk-go`** | The official SDK for Go |
| Gemini, Groq | `RestClient` against the OpenAI-compatible API | `net/http` plus `encoding/json` | A plain JSON call needs no library |
| PDF text (Harbor CV) | Apache PDFBox | **`ledongthuc/pdf`** | Small and pure Go |
| Passwords | Spring Security `BCryptPasswordEncoder` | **`golang.org/x/crypto/bcrypt`** | Same bcrypt hashes, so existing accounts still sign in |
| Logging | SLF4J and Logback with MDC | **`log/slog`** from the standard library | Structured logs without a dependency |
| Tests | JUnit, AssertJ, Testcontainers | **`testing`** plus `net/http/httptest` | Built in |

Neither backend uses an ORM. Java uses `JdbcTemplate` with plain SQL, and Go uses `pgx` with the same SQL. The only change is the placeholders: Java writes `?` and Go writes `$1`.

## 4. Side by side: Deepwater code in both languages

### 4.1 A service method: registering an account

Java, `backend/.../platform/PlatformService.java`:

```java
public Session register(String name, String email, String password) {
    if (name == null || name.isBlank() || name.length() > 160 || ...)
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Enter a name, valid email, and password of 12 to 72 characters.");
    String id = UUID.randomUUID().toString();
    try {
        db.update("insert into accounts(id,name,email,password_hash) values(?,?,?,?)",
                id, name.strip(), email.strip().toLowerCase(), passwords.encode(password));
    } catch (DuplicateKeyException _) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered.");
    }
    events.publishEvent(new AccountRegistered("password"));
    return session(id, name.strip(), email.strip().toLowerCase());
}
```

Go, `backend-go/internal/platform/platform.go`:

```go
func (s *Service) Register(ctx context.Context, name, email, password string) (*Session, error) {
	if strings.TrimSpace(name) == "" || text.Len(name) > 160 || ... {
		return nil, web.BadRequest("Enter a name, valid email, and password of 12 to 72 characters.")
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(password), 10)
	if err != nil {
		return nil, err
	}
	id := web.NewUUID()
	name, email = strings.TrimSpace(name), strings.ToLower(strings.TrimSpace(email))
	_, err = s.DB.Exec(ctx, "insert into accounts(id,name,email,password_hash) values($1,$2,$3,$4)", id, name, email, string(hash))
	if store.IsUniqueViolation(err) {
		return nil, web.Conflict("Email is already registered.")
	}
	if err != nil {
		return nil, err
	}
	if s.OnRegistered != nil {
		s.OnRegistered("password")
	}
	return s.session(ctx, id, name, email)
}
```

What to notice:

- **Errors.** Java throws `ResponseStatusException` and Spring turns it into a 400 or 409. Go returns a `*web.Error` value, and one function (`web.WriteError`) turns it into the same RFC 9457 problem detail. You can see every place a function can fail, at the cost of more lines.
- **`context.Context`.** Every Go call that does input or output takes a `ctx` first. It carries the request deadline, cancellation, the request id and the signed-in account. Java keeps those in thread-locals (`MDC`, `SecurityContextHolder`).
- **Events.** Java publishes an `AccountRegistered` event and a listener sends the owner a notification. Go has no event bus, so the service gets a plain function, `OnRegistered`, when it is built.

### 4.2 A filter: the request id

Java, `RequestIdFilter extends OncePerRequestFilter`:

```java
String id = incoming != null && SAFE.matcher(incoming).matches() ? incoming : UUID.randomUUID().toString();
MDC.put(MDC_KEY, id);
response.setHeader(HEADER, id);
try {
    chain.doFilter(request, response);
} finally {
    MDC.remove(MDC_KEY);
}
```

Go, `internal/web/web.go`:

```go
func WithRequestID(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		id := r.Header.Get("X-Request-Id")
		if !safeRequestID.MatchString(id) {
			id = NewUUID()
		}
		w.Header().Set("X-Request-Id", id)
		next.ServeHTTP(w, r.WithContext(context.WithValue(r.Context(), requestIDKey, id)))
	})
}
```

A Go "middleware" is a function that takes a handler and returns a handler. The whole Spring filter chain plus `SecurityConfiguration` becomes one line in `internal/app/app.go`:

```go
a.Handler = web.WithRequestID(web.WithCORS(c.CORSOrigins, web.WithAccount(plat.Resolve, mux)))
```

The request id goes into the context, not a thread-local, so there is nothing to clean up in a `finally` block.

### 4.3 Dependency injection: Spring beans versus one wiring file

Java finds `@Service`, `@Component` and `@Configuration` classes by scanning and builds them in an order Spring works out. Go has no container. `internal/app/app.go` builds every module by hand, in order:

```go
amberService := &amber.Service{DB: db, Profiles: profiles, Photos: photos, OnReport: owner.AmberReport, ...}
conns := &amber.Connections{DB: db, Amber: amberService}
(&amber.Handlers{Amber: amberService, Connections: conns,
	Meetings: &amber.Meetings{DB: db, Amber: amberService, Connections: conns}}).Routes(mux)
```

This means more typing, but the whole dependency graph sits in one file. A cycle is a compile error, not a start-up failure.

### 4.4 Transactions: `@Transactional` versus a function

Java marks a method `@Transactional`, and a Spring proxy opens and commits the transaction around it. Go passes the work as a function, `internal/store/store.go`:

```go
func (db *DB) Tx(ctx context.Context, fn func(q Q) error) error {
	return pgx.BeginFunc(ctx, db.Pool, func(tx pgx.Tx) error { return fn(tx) })
}
```

The workspace uses it like this (`internal/workspace/workspace.go`): if `fn` returns an error, everything rolls back. `Q` is an interface that both the pool and a transaction satisfy, so the same query code works inside or outside a transaction. There are no proxies, so the Java trap where a `@Transactional` method called from the same class runs without a transaction cannot happen here.

### 4.5 Interfaces: the ToolProvider plug-in point

Java, `tools/ToolProvider.java`. The workspace module implements it, and Spring collects every implementation:

```java
public interface ToolProvider {
    List<DeepwaterTools.Tool> tools();
    default boolean visibleTo(String accountId) { return true; }
    default boolean offeredToAssistant() { return true; }
}
```

Go, `internal/tools/tools.go`:

```go
type Provider interface {
	Tools() []*Tool
	VisibleTo(ctx context.Context, accountID string) bool
	OfferedToAssistant() bool
}
```

`workspace.Tools` never says `implements Provider`. It only has the three methods, and that is enough: Go interfaces are satisfied implicitly. Go interfaces have no default methods, so each implementation writes all three.

### 4.6 Sealed types: the assistant transcript

Java 17+ has sealed interfaces and records, `assistant/AssistantModel.java`:

```java
sealed interface Entry permits UserText, AssistantText, ModelStep, ToolResults {}
record UserText(String text) implements Entry {}
...
```

Go has neither, so `internal/assistant/model.go` uses one struct where exactly one field is set, and a `switch` on which:

```go
type Entry struct {
	UserText      *string
	AssistantText *string
	ModelStep     *Step
	ToolResults   []ToolResult
}
```

This is one place where Java is clearly better. The Java compiler checks that a `switch` covers every case, and Go does not.

### 4.7 Background work: virtual threads versus goroutines

Harbor refreshes company job boards every 6 hours. Java, `harbor/CompanyJobSource.java`:

```java
scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("harbor-company-jobs").factory());
scheduler.scheduleWithFixedDelay(this::refreshAll, 60, 6L * 60 * 60, TimeUnit.SECONDS);
```

Go, `internal/harbor/sources.go`:

```go
go func() {
	select {
	case <-ctx.Done():
		return
	case <-time.After(time.Minute):
	}
	ticker := time.NewTicker(6 * time.Hour)
	defer ticker.Stop()
	for {
		c.refreshAll(ctx)
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
		}
	}
}()
```

`go` starts a goroutine. `select` waits for whichever channel is ready first: shutdown or the next tick. Cancelling `ctx` at shutdown stops the loop. Java gets the same result with `scheduler.shutdown()` in a `@PreDestroy` method.

### 4.8 Streaming the assistant: SseEmitter versus writing to the response

Java answers on a separate virtual thread and has to copy the security context and the log ids to it (`DelegatingSecurityContextRunnable`). In Go, each request already runs on its own goroutine, so `internal/assistant/http.go` writes events straight to the response and flushes each one:

```go
fmt.Fprintf(s.w, "data:%s\n\n", b)
s.flush.Flush()
```

The context already holds the account and the request id, so there is nothing to copy.

### 4.9 Regular expressions: one real difference

Java's regex engine supports lookbehind and lookahead. Go's engine, RE2, does not, because it guarantees linear time: no input can make it hang. That protects against "ReDoS" attacks. Harbor's skill finder had to change, `harbor/SkillCatalog.java`:

```java
Pattern.compile("(?<![\\p{L}\\p{N}+#.])" + Pattern.quote(alias) + "(?![\\p{L}\\p{N}+#])", ...)
```

Go, `internal/harbor/skills.go`:

```go
regexp.MustCompile(`(?i)(?:^|[^\p{L}\p{N}+#.])` + regexp.QuoteMeta(alias) + `(?:$|[^\p{L}\p{N}+#])`)
```

The Go pattern matches "start of text, or one character that is not a letter" instead of looking behind. The ported Java tests (`skillsRespectWordEdges`: "JavaScript" is not "Java", "C#" and "C++" are found) pass unchanged.

### 4.10 Small differences that matter for an exact copy

- **String length.** Java's `String.length()` counts UTF-16 units, while Go's `len()` counts bytes. To keep the same limits ("160 characters"), `internal/text` has `text.Len`, which counts like Java.
- **Ordered maps.** Java's `LinkedHashMap` keeps insertion order in JSON. A Go `map` has no order, so `store.Ordered` keeps the keys in order where the screen depends on it (assistant events, problem details).
- **Rounding.** Java's `Math.round(2.5)` gives 3 and Go's `math.Round` also gives 3, but they differ for negative halves. The exam rubric uses `floor(x+0.5)` to match Java exactly.
- **Null.** Go has no `null` for strings. An empty string or a `*string` pointer stands in for Java's `null`.

## 5. Measured on this project

Both backends ran on the same cloud test machine on 2026-12-06, each with its own empty PostgreSQL 16 database:

| | Java backend (Spring Boot 4, Java 25) | Go backend (Go 1.26) |
|---|---|---|
| Start-up to the first healthy `/actuator/health` (includes `schema.sql` and the course import) | 5.7 s (Spring reports "Started in 4.8 s") | 0.13 s |
| Memory after start-up and 200 requests (resident set) | 349 MB | 32 MB |
| Deployable artifact | 116 MB jar, plus a JDK 25 runtime | 42 MB static binary, nothing else |
| Hand-written code (generated GraphQL code not counted) | 12,491 lines in 112 files | 15,071 lines in 71 files |
| Tests | 46 test classes | 37 test functions ported from the Java rule tests, plus one end-to-end test on PostgreSQL |

These are single runs with default JVM settings and no tuning, so read them as rough sizes, not a benchmark. The JVM can be made smaller (for example with a lower `-Xmx` or a GraalVM native image), at the cost of extra build work.

The Go code is about 20% longer. Most of the difference is `if err != nil` checks and the wiring that Spring does for us.

**Same answers.** The same 16 requests went to both backends with a fresh account: Harbor profile, CV import, matched jobs, tracker, move plan, Amber profile and suggestions, exam history, pricing, assistant status, a 404 and two GraphQL calls. After ids and timestamps were masked, 15 answers were byte-for-byte the same. The one difference was Amber suggestions, because the Go test database already held another member from earlier tests. That is a data difference, not a code difference. Fixing small gaps found by this check (problem-detail field order, `&` written as `\u0026`, and a 405 instead of a 404 for a known path called with the wrong method) is part of the pull request.

## 6. Go or Java for Deepwater: an honest comparison

**Where Go is better here**
- It starts about 40 times faster (0.13 s against 5.7 s) and used about a tenth of the memory (32 MB against 349 MB). That matters on Railway, where we pay for memory and a sleeping service has to wake up quickly.
- It is one binary with no JVM, so the Docker image is small and simple (`backend-go/Dockerfile`).
- There is less magic: no proxies, no component scan and no annotation processing. What runs is what you read.
- Concurrency for streaming, background jobs and outgoing AI calls is simple and cheap.

**Where Java is better here**
- Spring gives us security, validation, transactions, retries, metrics and GraphQL ready-made. In Go we wrote these by hand (`web.WithAccount`, `web.Require`, `store.Tx`).
- The type system is stronger in the places Deepwater uses: sealed interfaces, records, exhaustive `switch`, and generics that came earlier and do more.
- ArchUnit (`ModuleBoundariesTest`) enforces our module rules. Go only gets part of that from its package rules and import cycles.
- The owner's own experience is in Java and Spring, and the team knows it.
- Earlier decision: on 2026-11-19 the owner chose Java and Spring, not Go, for the AI workspace. Our architecture notes prefer one modular monolith in one language.

**Recommendation.** Both backends do the same job with the same API, so the React app works with either. Keep Java live. Treat the Go version as a learning project and a performance reference. Switch only if hosting cost or start-up time becomes a real problem, and only after the remaining checks in section 7 pass.

## 7. What is still open in the Go version

- Real AI calls (Claude, Gemini) have not been run here, because no API keys are set in the test machine. The code paths are covered with a scripted fake model.
- Google sign-in, Postmark/SMTP mail and Signal notifications were built, but not tested against the real services.
- The Docker image was written but not built here, because the cloud machine has no Docker daemon. The static binary it contains was built and run.
- About 20 Java API test classes (for example `AmberApiTest`, `HarborApiTest`, `ExamApiTest`) have not been ported yet. The same flows were checked by hand against a local PostgreSQL.

## 8. How to run it

```bash
# PostgreSQL must be running. The Go backend runs the Java schema.sql at start-up.
cd backend-go
DB_URL=postgres://localhost:5432/deepwater DB_USER=postgres DB_PASSWORD=postgres PORT=8081 go run ./cmd/deepwater

go test ./...                                                  # rule tests
TEST_DB_URL=postgres://localhost:5432/deepwater go test ./...  # plus the end-to-end test

docker build -f backend-go/Dockerfile -t deepwater-go .        # from the repository root
```

The environment variables are the same ones the Java backend reads (`ANTHROPIC_API_KEY`, `ASSISTANT_PROVIDER`, `OPENAI_COMPAT_API_KEY`, `DEEPWATER_WORKSPACE_OWNER_EMAIL`, and so on). See `backend-go/internal/config/config.go`.
