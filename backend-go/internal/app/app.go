// Package app wires the modules together: the Go version of Spring's component scan and @Bean methods, written by
// hand. Every dependency is visible here, in one file, in the order it is built.
package app

import (
	"context"
	"net/http"
	"path/filepath"
	"strings"
	"time"

	"github.com/99designs/gqlgen/graphql/playground"

	"github.com/ando7555/deepwater/backend-go/internal/ai"
	"github.com/ando7555/deepwater/backend-go/internal/amber"
	"github.com/ando7555/deepwater/backend-go/internal/assistant"
	"github.com/ando7555/deepwater/backend-go/internal/config"
	"github.com/ando7555/deepwater/backend-go/internal/echo"
	"github.com/ando7555/deepwater/backend-go/internal/exam"
	"github.com/ando7555/deepwater/backend-go/internal/graph"
	"github.com/ando7555/deepwater/backend-go/internal/harbor"
	"github.com/ando7555/deepwater/backend-go/internal/mail"
	"github.com/ando7555/deepwater/backend-go/internal/mcp"
	"github.com/ando7555/deepwater/backend-go/internal/notify"
	"github.com/ando7555/deepwater/backend-go/internal/platform"
	"github.com/ando7555/deepwater/backend-go/internal/pricing"
	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/tools"
	"github.com/ando7555/deepwater/backend-go/internal/web"
	"github.com/ando7555/deepwater/backend-go/internal/workspace"
	"github.com/ando7555/deepwater/backend-go/internal/writing"
)

// App is the running backend.
type App struct {
	Config   config.Config
	DB       *store.DB
	Handler  http.Handler
	Platform *platform.Service
	stop     []func()
}

// New connects to the database, runs schema.sql and builds every module.
func New(ctx context.Context, c config.Config) (*App, error) {
	db, err := store.Open(ctx, c.DBURL, c.DBUser, c.DBPass)
	if err != nil {
		return nil, err
	}
	if err := db.Migrate(ctx, filepath.Join(c.ResourcesDir, "schema.sql")); err != nil {
		db.Close()
		return nil, err
	}
	return Build(ctx, c, db)
}

// Build creates the modules on an open, migrated database (tests call it directly).
func Build(ctx context.Context, c config.Config, db *store.DB) (*App, error) {
	mailer, err := mail.New(c)
	if err != nil {
		return nil, err
	}
	owner, err := notify.New(c)
	if err != nil {
		return nil, err
	}
	a := &App{Config: c, DB: db}
	mux := http.NewServeMux()

	// platform
	photos := &platform.Photos{DB: db}
	profiles := &platform.Profiles{DB: db, Photos: photos}
	plat := &platform.Service{DB: db, TeacherEmail: c.TeacherEmail, OwnerEmail: c.OwnerEmail,
		Throttle: platform.NewLoginThrottle(), OnRegistered: owner.AccountRegistered}
	a.Platform = plat
	(&platform.Handlers{Platform: plat, Google: platform.NewGoogle(c.GoogleClientID, c.GoogleSecret, c.GoogleRedirectURI),
		Verification: &platform.Verification{DB: db, Mail: mailer, FrontendURL: c.FrontendBaseURL},
		Profiles:     profiles, Photos: photos, Accounts: &platform.Accounts{DB: db},
		FrontendURL: c.FrontendBaseURL, StateCookiePath: c.StateCookiePath}).Routes(mux)

	// Echo, served over GraphQL with the Java backend's schema file
	echoService := &echo.Service{DB: db}
	if err := echo.ImportCatalog(ctx, db, filepath.Join(c.ResourcesDir, "echo", "catalog")); err != nil {
		return nil, err
	}
	gql := graph.Handler(&graph.Resolver{Echo: echoService, Cards: &echo.Cards{DB: db},
		Course: &echo.Course{DB: db, Echo: echoService}, Platform: plat, Profiles: profiles})
	mux.Handle("/graphql", gql)
	mux.Handle("GET /graphiql", playground.Handler("Deepwater GraphQL", "/graphql"))

	// exams: Claude marks open answers when ANTHROPIC_API_KEY is set, otherwise the fixed rubric does
	content, err := exam.LoadContent(filepath.Join(c.ResourcesDir, "exam"))
	if err != nil {
		return nil, err
	}
	var assessor exam.Assessor = exam.Rules{}
	if c.AnthropicKey != "" {
		assessor = exam.NewClaude(c.AnthropicKey, c.ExamAIModel)
	}
	exams := &exam.Service{Content: content, Assessor: assessor, DB: db, PassPercent: c.ExamPassPct}
	exams.Routes(mux)

	// handwriting check
	tasks, err := writing.LoadTasks(filepath.Join(c.ResourcesDir, "writing", "tasks.json"))
	if err != nil {
		return nil, err
	}
	(&writing.Service{DB: db, Tasks: tasks, Checker: writingChecker(c)}).Routes(mux)

	// Amber: reports reach the owner; exam estimates feed "what I learn" when the member shows it
	amberService := &amber.Service{DB: db, Profiles: profiles, Photos: photos, OnReport: owner.AmberReport,
		ExamLanguage: func(id string) string {
			if e, err := content.Exam(id); err == nil {
				return e.Language
			}
			return ""
		}}
	conns := &amber.Connections{DB: db, Amber: amberService}
	(&amber.Handlers{Amber: amberService, Connections: conns,
		Meetings: &amber.Meetings{DB: db, Amber: amberService, Connections: conns}}).Routes(mux)

	// Harbor: sample postings at start, company job boards refreshed in the background
	jobs, applications, err := harborModule(ctx, a, c, db, mux)
	if err != nil {
		return nil, err
	}

	// shared tools, the MCP server, Ask Deepwater and the owner's AI workspace
	if err := aiModules(c, db, mux, tools.Modules{Echo: echoService, Cards: &echo.Cards{DB: db}, Jobs: jobs,
		Applications: applications, Exams: exams, Amber: amberService}); err != nil {
		return nil, err
	}

	// pricing
	(&pricing.Handler{Links: c.PaymentLinks}).Routes(mux)

	mux.Handle("GET /actuator/health", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		if err := db.Ping(r.Context()); err != nil {
			return web.JSONStatus(w, http.StatusServiceUnavailable, map[string]string{"status": "DOWN"})
		}
		return web.JSON(w, map[string]any{"groups": []string{"liveness", "readiness"}, "status": "UP"})
	}))
	mux.Handle("/", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		// The catch-all also gets known paths called with the wrong method; Spring answers those with 405.
		var allowed []string
		for _, m := range []string{"GET", "POST", "PUT", "DELETE", "PATCH"} {
			probe := r.Clone(r.Context())
			probe.Method = m
			if _, pattern := mux.Handler(probe); pattern != "/" && pattern != "" {
				allowed = append(allowed, m)
			}
		}
		if len(allowed) > 0 {
			w.Header().Set("Allow", strings.Join(allowed, ", "))
			return web.Errorf(http.StatusMethodNotAllowed, "Method '%s' is not supported.", r.Method)
		}
		return web.NotFound("No static resource " + r.URL.Path[1:] + ".")
	}))

	// Outermost first: request id, then CORS, then the sign-in check, then the routes.
	a.Handler = web.WithRequestID(web.WithCORS(c.CORSOrigins, web.WithAccount(plat.Resolve, mux)))
	return a, nil
}

// Close stops background work and the database pool.
func (a *App) Close() {
	for _, f := range a.stop {
		f()
	}
	a.DB.Close()
}

// writingChecker mirrors WritingConfiguration: the AI check is on only with a Gemini or OpenAI-compatible provider
// and a key; otherwise submissions wait for a teacher.
func writingChecker(c config.Config) writing.Checker {
	gemini := c.AssistantProv == "gemini"
	if (!gemini && c.AssistantProv != "openai-compatible") || c.CompatKey == "" {
		return nil
	}
	url, model, company := c.CompatURL, c.WritingModel, c.CompatCompany
	if url == "" && gemini {
		url = ai.GeminiURL
	}
	if model == "" {
		model = c.CompatModel
	}
	if model == "" {
		model = ai.GeminiModel
	}
	if company == "" {
		company = "the AI provider"
		if gemini {
			company = "Google"
		}
	}
	return &writing.Vision{Client: ai.NewCompat(url, c.CompatKey, model, company, 120*time.Second)}
}

func harborModule(ctx context.Context, a *App, c config.Config, db *store.DB, mux *http.ServeMux) (*harbor.Search, *harbor.Applications, error) {
	dir := filepath.Join(c.ResourcesDir, "harbor")
	catalog := &harbor.Catalog{DB: db}
	if err := catalog.LoadSamples(ctx, filepath.Join(dir, "sample-jobs.json")); err != nil {
		return nil, nil, err
	}
	companies, err := harbor.LoadCompanies(filepath.Join(dir, "companies.json"))
	if err != nil {
		return nil, nil, err
	}
	guide, err := harbor.LoadGuide(filepath.Join(dir, "move-denmark.json"))
	if err != nil {
		return nil, nil, err
	}
	client := &http.Client{Timeout: 30 * time.Second}
	profiles := &harbor.Profiles{DB: db}
	apps := &harbor.Applications{DB: db, Catalog: catalog}
	boards := &harbor.CompanyJobs{Enabled: c.CompanyJobsOn, Registry: companies, Catalog: catalog, HTTP: client}
	bg, cancel := context.WithCancel(context.Background())
	a.stop = append(a.stop, cancel)
	boards.Schedule(bg)
	search := &harbor.Search{Catalog: catalog, Profiles: profiles, Applications: apps}
	(&harbor.Handlers{Profiles: profiles, Applications: apps, Catalog: catalog, Companies: companies, CompanyJobs: boards,
		Search:    search,
		Arbeitnow: &harbor.Arbeitnow{Enabled: c.ArbeitnowOn, BaseURL: c.ArbeitnowURL, Catalog: catalog, HTTP: client},
		Logos:     &harbor.Logos{Registry: companies, IconURL: "https://www.google.com/s2/favicons?sz=128&domain=", HTTP: client},
		Move:      &harbor.Move{DB: db, Guide: guide, Profiles: profiles, Applications: apps}}).Routes(mux)
	return search, apps, nil
}

// aiModules builds the tool registry (member tools plus the workspace's), then the MCP server, the assistant and the
// workspace. Java wired the same graph with @Component scanning and the ToolProvider SPI.
func aiModules(c config.Config, db *store.DB, mux *http.ServeMux, m tools.Modules) error {
	roles, err := workspace.LoadRoles(c.WorkspaceRoles)
	if err != nil {
		return err
	}
	ws := &workspace.Service{DB: db, Roles: roles, OwnerEmail: c.OwnerEmail}
	registry, err := tools.NewRegistry(tools.BuiltIn(m), []tools.Provider{workspace.NewTools(ws)}, c.ToolsEnabled)
	if err != nil {
		return err
	}
	(&mcp.Server{Tools: registry, Version: c.MCPVersion}).Routes(mux)

	model, err := assistant.ChooseModel(assistant.ModelSettings{Provider: c.AssistantProv, AnthropicKey: c.AnthropicKey,
		Model: c.AssistantModel, Effort: c.AssistantEffort, OllamaURL: c.OllamaURL, OllamaModel: c.OllamaModel,
		CompatURL: c.CompatURL, CompatKey: c.CompatKey, CompatModel: c.CompatModel, Company: c.CompatCompany,
		Timeout: time.Duration(c.AssistantTimeoutSec) * time.Second})
	if err != nil {
		return err
	}
	ask, err := assistant.NewService(model, registry, assistant.Settings{MaxSteps: c.MaxSteps, MaxHistory: c.MaxHistory,
		MaxMessageChars: c.MaxMessageChars, RunsPerHour: c.RunsPerHour, SystemPrompt: c.SystemPrompt,
		Suggestions: c.Suggestions}, c.ResourcesDir)
	if err != nil {
		return err
	}
	(assistant.Handler{Assistant: ask, Consent: assistant.Consent{DB: db}}).Routes(mux)
	(workspace.Handler{Workspace: ws, Voice: &workspace.Voice{Workspace: ws, Assistant: ask, Tools: registry}}).Routes(mux)
	return nil
}
