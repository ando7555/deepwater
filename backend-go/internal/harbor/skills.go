package harbor

import (
	"regexp"
	"strings"
)

type skill struct {
	name     string
	aliases  []string
	patterns []*regexp.Regexp
}

var skillCatalog = func() []skill {
	raw := [][]string{
		{"Java", "java"}, {"Spring", "spring boot", "spring framework", "spring", "springboot"}, {"Kotlin", "kotlin"},
		{"Scala", "scala"}, {"Python", "python"}, {"Django", "django"}, {"FastAPI", "fastapi"},
		{"JavaScript", "javascript", "ecmascript"}, {"TypeScript", "typescript"}, {"React", "react", "react.js", "reactjs"},
		{"Angular", "angular"}, {"Vue", "vue", "vue.js", "vuejs"}, {"Node.js", "node.js", "nodejs"}, {"C#", "c#", "csharp"},
		{".NET", ".net", "dotnet", "asp.net"}, {"C++", "c++", "cpp"}, {"Go", "golang"}, {"Rust", "rust"}, {"PHP", "php"},
		{"Ruby", "ruby", "ruby on rails", "rails"}, {"Swift", "swiftui", "swift programming", "swift/ios"},
		{"Android", "android"}, {"iOS", "ios"}, {"SQL", "sql"}, {"PostgreSQL", "postgresql", "postgres"}, {"MySQL", "mysql"},
		{"Oracle", "oracle"}, {"MongoDB", "mongodb", "mongo"}, {"Redis", "redis"}, {"Cosmos DB", "cosmos db", "cosmosdb"},
		{"Elasticsearch", "elasticsearch", "opensearch"}, {"Kafka", "kafka"}, {"RabbitMQ", "rabbitmq"}, {"GraphQL", "graphql"},
		{"REST", "rest api", "rest apis", "restful", "rest services"}, {"Microservices", "microservices", "microservice"},
		{"Hibernate", "hibernate", "jpa"}, {"Maven", "maven"}, {"Gradle", "gradle"}, {"JUnit", "junit"}, {"Docker", "docker"},
		{"Kubernetes", "kubernetes", "k8s"}, {"Terraform", "terraform"}, {"AWS", "aws", "amazon web services"},
		{"Azure", "azure"}, {"GCP", "gcp", "google cloud"}, {"CI/CD", "ci/cd", "continuous integration", "continuous delivery"},
		{"Jenkins", "jenkins"}, {"GitHub Actions", "github actions"}, {"GitLab", "gitlab"}, {"Git", "git"}, {"Linux", "linux"},
		{"Machine learning", "machine learning", "ml"},
		{"LLM", "llm", "llms", "large language model", "large language models", "generative ai", "genai"},
		{"Spring AI", "spring ai"}, {"Data engineering", "data engineering", "data engineer", "etl"},
		{"Spark", "spark", "apache spark"}, {"Airflow", "airflow"}, {"Power BI", "power bi"}, {"Tableau", "tableau"},
		{"Excel", "microsoft excel", "ms excel", "excel spreadsheets"}, {"Figma", "figma"},
		{"UX design", "ux", "user experience", "ux design"},
		{"Product management", "product management", "product manager", "product owner"},
		{"Agile", "agile", "scrum", "kanban"}, {"Project management", "project management", "project manager"},
		{"Security", "cybersecurity", "security", "owasp"},
		{"Testing", "test automation", "qa", "quality assurance", "testing"}, {"Selenium", "selenium"},
		{"Playwright", "playwright"}, {"HTML", "html"}, {"CSS", "css"},
		{"Observability", "observability", "prometheus", "grafana", "opentelemetry"},
		{"Sales", "sales", "business development"}, {"Marketing", "marketing", "seo"}, {"Finance", "finance", "accounting"},
		{"Customer support", "customer support", "customer service"},
		{"Leadership", "team lead", "tech lead", "leadership", "engineering manager"},
	}
	out := make([]skill, len(raw))
	for i, r := range raw {
		s := skill{name: r[0], aliases: r[1:]}
		for _, a := range s.aliases {
			s.patterns = append(s.patterns, wordPattern(a))
		}
		out[i] = s
	}
	return out
}()

// wordPattern matches an alias only when it is not glued to other letters, digits, '+' or '#'. RE2 has no
// lookaround, so the neighbours are matched as "start/end of text or a character that is not one of those".
func wordPattern(alias string) *regexp.Regexp {
	return regexp.MustCompile(`(?i)(?:^|[^\p{L}\p{N}+#.])` + regexp.QuoteMeta(alias) + `(?:$|[^\p{L}\p{N}+#])`)
}

func anyMatch(list []*regexp.Regexp, text string) bool {
	for _, p := range list {
		if p.MatchString(text) {
			return true
		}
	}
	return false
}

// findSkills returns the catalog skills mentioned in the text, in catalog order.
func findSkills(text string) []string {
	found := []string{}
	if strings.TrimSpace(text) == "" {
		return found
	}
	for _, s := range skillCatalog {
		if anyMatch(s.patterns, text) {
			found = append(found, s.name)
		}
	}
	return found
}

// mentionsSkill: skills the person typed that are not in the catalog are matched by their own spelling.
func mentionsSkill(text, name string) bool {
	if strings.TrimSpace(name) == "" {
		return false
	}
	c := canonical(name)
	for _, s := range skillCatalog {
		if s.name == c {
			return anyMatch(s.patterns, text)
		}
	}
	return wordPattern(strings.TrimSpace(name)).MatchString(text)
}

// canonical is the catalog's spelling of a skill, or the person's own spelling.
func canonical(name string) string {
	clean := strings.TrimSpace(name)
	for _, s := range skillCatalog {
		if strings.EqualFold(s.name, clean) {
			return s.name
		}
		for _, a := range s.aliases {
			if strings.EqualFold(a, clean) {
				return s.name
			}
		}
	}
	return clean
}

// normaliseSkills trims, uses catalog spellings, and drops blanks and duplicates.
func normaliseSkills(skills []string) []string {
	seen := map[string]bool{}
	out := []string{}
	for _, s := range skills {
		if strings.TrimSpace(s) == "" {
			continue
		}
		name := truncate(canonical(s), 60)
		if k := strings.ToLower(name); !seen[k] {
			seen[k] = true
			out = append(out, name)
		}
	}
	return out
}
