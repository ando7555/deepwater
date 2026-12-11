// Package config reads every setting from environment variables, with the same names and defaults as the Java
// backend's application.properties, so one Railway service can run either backend without new variables.
//
// Java: Spring injects @Value("${deepwater.teacher.email:}") into fields at start-up.
// Go:   main calls config.Load() once and passes the struct (or the part a package needs) to its constructor.
package config

import (
	"os"
	"strconv"
	"strings"
)

// Config holds all settings. It is plain data: no annotations, no reflection, no container.
type Config struct {
	Address string // SERVER_ADDRESS + PORT
	DBURL   string // DB_URL (jdbc:postgresql://... is accepted and converted), or DATABASE_URL
	DBUser  string
	DBPass  string
	// Folder with schema.sql and the course, exam, Harbor and assistant files (shared with the Java backend).
	ResourcesDir string

	TeacherEmail      string
	OwnerEmail        string
	CORSOrigins       []string
	FrontendBaseURL   string
	GoogleClientID    string
	GoogleSecret      string
	GoogleRedirectURI string
	StateCookiePath   string

	MailProvider        string
	MailFrom            string
	PostmarkToken       string
	PostmarkURL         string
	SMTPHost            string
	SMTPPort            int
	SMTPUser            string
	SMTPPassword        string
	SMTPStartTLS        bool
	NotifyChannel       string
	NotifyEvents        []string
	SignalAPIURL        string
	SignalSender        string
	SignalRecips        []string
	ArbeitnowOn         bool
	ArbeitnowURL        string
	CompanyJobsOn       bool
	AnthropicKey        string
	ExamAIModel         string
	ExamPassPct         int
	PaymentLinks        map[string]string
	AssistantProv       string
	AssistantModel      string
	AssistantEffort     string
	AssistantTimeoutSec int
	OllamaURL           string
	OllamaModel         string
	CompatURL           string
	CompatKey           string
	CompatModel         string
	CompatCompany       string
	WritingModel        string
	MaxSteps            int
	MaxHistory          int
	MaxMessageChars     int
	RunsPerHour         int
	SystemPrompt        string
	Suggestions         []string
	ToolsEnabled        []string
	MCPVersion          string
	WorkspaceRoles      string // DEEPWATER_WORKSPACE_ROLES: the AI roles' contracts (Java read them from the classpath)
}

// Load reads the environment. Defaults match application.properties.
func Load() Config {
	teacher := env("DEEPWATER_TEACHER_EMAIL", "")
	c := Config{
		Address:           env("SERVER_ADDRESS", "127.0.0.1") + ":" + env("PORT", "8081"),
		DBURL:             env("DB_URL", env("DATABASE_URL", "postgres://postgres@localhost:5432/deepwater")),
		DBUser:            env("DB_USER", env("PGUSER", "")),
		DBPass:            env("DB_PASSWORD", env("PGPASSWORD", "")),
		ResourcesDir:      env("DEEPWATER_RESOURCES", "../backend/src/main/resources"),
		TeacherEmail:      teacher,
		OwnerEmail:        env("DEEPWATER_WORKSPACE_OWNER_EMAIL", teacher),
		CORSOrigins:       List(env("DEEPWATER_CORS_ALLOWEDORIGINS", env("DEEPWATER_CORS_ALLOWED_ORIGINS", ""))),
		FrontendBaseURL:   env("FRONTEND_BASE_URL", "http://localhost:5173"),
		GoogleClientID:    env("GOOGLE_CLIENT_ID", ""),
		GoogleSecret:      env("GOOGLE_CLIENT_SECRET", ""),
		GoogleRedirectURI: env("GOOGLE_REDIRECT_URI", "http://localhost:8081/api/v1/auth/google/callback"),
		StateCookiePath:   env("DEEPWATER_AUTH_STATE_COOKIE_PATH", "/api/v1/auth/google"),
		MailProvider:      env("MAIL_PROVIDER", "postmark"),
		MailFrom:          env("MAIL_FROM", ""),
		PostmarkToken:     env("POSTMARK_SERVER_TOKEN", ""),
		PostmarkURL:       env("POSTMARK_API_URL", "https://api.postmarkapp.com/email"),
		SMTPHost:          env("SMTP_HOST", "smtp.protonmail.ch"),
		SMTPPort:          envInt("SMTP_PORT", 587),
		SMTPUser:          env("SMTP_USERNAME", ""),
		SMTPPassword:      env("SMTP_PASSWORD", ""),
		SMTPStartTLS:      envBool("SMTP_STARTTLS", true),
		NotifyChannel:     env("NOTIFY_CHANNEL", "none"),
		NotifyEvents:      List(env("NOTIFY_EVENTS", "signup,amber-report")),
		SignalAPIURL:      env("SIGNAL_API_URL", ""),
		SignalSender:      env("SIGNAL_SENDER", ""),
		SignalRecips:      List(env("SIGNAL_RECIPIENTS", "")),
		ArbeitnowOn:       envBool("HARBOR_ARBEITNOW_ENABLED", false),
		ArbeitnowURL:      env("HARBOR_ARBEITNOW_URL", "https://www.arbeitnow.com/api/job-board-api"),
		CompanyJobsOn:     envBool("HARBOR_COMPANY_JOBS_ENABLED", true),
		AnthropicKey:      env("ANTHROPIC_API_KEY", ""),
		ExamAIModel:       env("EXAM_AI_MODEL", "claude-opus-5-5"),
		ExamPassPct:       envInt("EXAM_PASS_PERCENT", 60),
		PaymentLinks: map[string]string{
			"exam-pl":   env("PAYMENT_LINK_EXAM_PL", ""),
			"exam-da":   env("PAYMENT_LINK_EXAM_DA", ""),
			"exam-de":   env("PAYMENT_LINK_EXAM_DE", ""),
			"course-da": env("PAYMENT_LINK_COURSE_DA", ""),
			"course-de": env("PAYMENT_LINK_COURSE_DE", ""),
		},
		AssistantProv:       env("ASSISTANT_PROVIDER", "auto"),
		AssistantModel:      env("ASSISTANT_AI_MODEL", "claude-opus-5-5"),
		AssistantEffort:     env("ASSISTANT_EFFORT", "medium"),
		AssistantTimeoutSec: envInt("ASSISTANT_TIMEOUT_SECONDS", 120),
		OllamaURL:           env("OLLAMA_BASE_URL", "http://localhost:11434"),
		OllamaModel:         env("OLLAMA_MODEL", "hermes3"),
		CompatURL:           env("OPENAI_COMPAT_BASE_URL", ""),
		CompatKey:           env("OPENAI_COMPAT_API_KEY", ""),
		CompatModel:         env("OPENAI_COMPAT_MODEL", ""),
		CompatCompany:       env("OPENAI_COMPAT_COMPANY", ""),
		WritingModel:        env("WRITING_CHECK_MODEL", ""),
		MaxSteps:            envInt("ASSISTANT_MAX_STEPS", 6),
		MaxHistory:          envInt("ASSISTANT_MAX_HISTORY", 20),
		MaxMessageChars:     envInt("ASSISTANT_MAX_MESSAGE_CHARS", 2000),
		RunsPerHour:         envInt("ASSISTANT_RUNS_PER_HOUR", 30),
		SystemPrompt:        env("ASSISTANT_SYSTEM_PROMPT", "classpath:assistant/system-prompt.md"),
		Suggestions:         List(env("ASSISTANT_SUGGESTIONS", "Which cards should I review today?,Find jobs in Denmark that are open to me,Am I ready for Polish B1?")),
		ToolsEnabled:        List(env("DEEPWATER_TOOLS_ENABLED", "")),
		MCPVersion:          env("MCP_SERVER_VERSION", "0.2.0"),
		WorkspaceRoles:      env("DEEPWATER_WORKSPACE_ROLES", "../ai-workspace/roles.json"),
	}
	return c
}

func env(key, fallback string) string {
	if v, ok := os.LookupEnv(key); ok {
		return v
	}
	return fallback
}

func envInt(key string, fallback int) int {
	if n, err := strconv.Atoi(strings.TrimSpace(env(key, ""))); err == nil {
		return n
	}
	return fallback
}

func envBool(key string, fallback bool) bool {
	if b, err := strconv.ParseBool(strings.TrimSpace(env(key, ""))); err == nil {
		return b
	}
	return fallback
}

// List splits a comma-separated setting, trimming spaces and dropping empty parts.
func List(value string) []string {
	out := []string{}
	for _, part := range strings.Split(value, ",") {
		if p := strings.TrimSpace(part); p != "" {
			out = append(out, p)
		}
	}
	return out
}
