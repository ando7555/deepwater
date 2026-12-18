//! The skill catalog: which skills a text mentions, with word edges respected ("Java" is not "JavaScript").
//! Rust's `regex` crate, like Go's RE2, has no lookbehind, so neighbours are matched as "start of text or one
//! character that is not a letter, digit, '+' or '#'". Java used `(?<![\p{L}\p{N}+#.])`.

use once_cell::sync::Lazy;
use regex::Regex;

pub struct Skill {
    pub name: &'static str,
    aliases: Vec<&'static str>,
    patterns: Vec<Regex>,
}

const RAW: &[&[&str]] = &[
    &["Java", "java"],
    &["Spring", "spring boot", "spring framework", "spring", "springboot"],
    &["Kotlin", "kotlin"],
    &["Scala", "scala"],
    &["Python", "python"],
    &["Django", "django"],
    &["FastAPI", "fastapi"],
    &["JavaScript", "javascript", "ecmascript"],
    &["TypeScript", "typescript"],
    &["React", "react", "react.js", "reactjs"],
    &["Angular", "angular"],
    &["Vue", "vue", "vue.js", "vuejs"],
    &["Node.js", "node.js", "nodejs"],
    &["C#", "c#", "csharp"],
    &[".NET", ".net", "dotnet", "asp.net"],
    &["C++", "c++", "cpp"],
    &["Go", "golang"],
    &["Rust", "rust"],
    &["PHP", "php"],
    &["Ruby", "ruby", "ruby on rails", "rails"],
    &["Swift", "swiftui", "swift programming", "swift/ios"],
    &["Android", "android"],
    &["iOS", "ios"],
    &["SQL", "sql"],
    &["PostgreSQL", "postgresql", "postgres"],
    &["MySQL", "mysql"],
    &["Oracle", "oracle"],
    &["MongoDB", "mongodb", "mongo"],
    &["Redis", "redis"],
    &["Cosmos DB", "cosmos db", "cosmosdb"],
    &["Elasticsearch", "elasticsearch", "opensearch"],
    &["Kafka", "kafka"],
    &["RabbitMQ", "rabbitmq"],
    &["GraphQL", "graphql"],
    &["REST", "rest api", "rest apis", "restful", "rest services"],
    &["Microservices", "microservices", "microservice"],
    &["Hibernate", "hibernate", "jpa"],
    &["Maven", "maven"],
    &["Gradle", "gradle"],
    &["JUnit", "junit"],
    &["Docker", "docker"],
    &["Kubernetes", "kubernetes", "k8s"],
    &["Terraform", "terraform"],
    &["AWS", "aws", "amazon web services"],
    &["Azure", "azure"],
    &["GCP", "gcp", "google cloud"],
    &["CI/CD", "ci/cd", "continuous integration", "continuous delivery"],
    &["Jenkins", "jenkins"],
    &["GitHub Actions", "github actions"],
    &["GitLab", "gitlab"],
    &["Git", "git"],
    &["Linux", "linux"],
    &["Machine learning", "machine learning", "ml"],
    &[
        "LLM",
        "llm",
        "llms",
        "large language model",
        "large language models",
        "generative ai",
        "genai",
    ],
    &["Spring AI", "spring ai"],
    &["Data engineering", "data engineering", "data engineer", "etl"],
    &["Spark", "spark", "apache spark"],
    &["Airflow", "airflow"],
    &["Power BI", "power bi"],
    &["Tableau", "tableau"],
    &["Excel", "microsoft excel", "ms excel", "excel spreadsheets"],
    &["Figma", "figma"],
    &["UX design", "ux", "user experience", "ux design"],
    &[
        "Product management",
        "product management",
        "product manager",
        "product owner",
    ],
    &["Agile", "agile", "scrum", "kanban"],
    &["Project management", "project management", "project manager"],
    &["Security", "cybersecurity", "security", "owasp"],
    &["Testing", "test automation", "qa", "quality assurance", "testing"],
    &["Selenium", "selenium"],
    &["Playwright", "playwright"],
    &["HTML", "html"],
    &["CSS", "css"],
    &[
        "Observability",
        "observability",
        "prometheus",
        "grafana",
        "opentelemetry",
    ],
    &["Sales", "sales", "business development"],
    &["Marketing", "marketing", "seo"],
    &["Finance", "finance", "accounting"],
    &["Customer support", "customer support", "customer service"],
    &[
        "Leadership",
        "team lead",
        "tech lead",
        "leadership",
        "engineering manager",
    ],
];

pub static CATALOG: Lazy<Vec<Skill>> = Lazy::new(|| {
    RAW.iter()
        .map(|r| Skill {
            name: r[0],
            aliases: r[1..].to_vec(),
            patterns: r[1..].iter().map(|a| word_pattern(a)).collect(),
        })
        .collect()
});

pub fn word_pattern(alias: &str) -> Regex {
    Regex::new(&format!(
        r"(?i)(?:^|[^\p{{L}}\p{{N}}+#.]){}(?:$|[^\p{{L}}\p{{N}}+#])",
        regex::escape(alias)
    ))
    .unwrap()
}

/// The catalog skills a text mentions, in catalog order.
pub fn find(text: &str) -> Vec<String> {
    if text.trim().is_empty() {
        return vec![];
    }
    CATALOG
        .iter()
        .filter(|s| s.patterns.iter().any(|p| p.is_match(text)))
        .map(|s| s.name.to_owned())
        .collect()
}

/// A skill the person typed that is not in the catalog is matched by its own spelling.
pub fn mentions(text: &str, name: &str) -> bool {
    if name.trim().is_empty() {
        return false;
    }
    let c = canonical(name);
    match CATALOG.iter().find(|s| s.name == c) {
        Some(s) => s.patterns.iter().any(|p| p.is_match(text)),
        None => word_pattern(name.trim()).is_match(text),
    }
}

/// The catalog's spelling of a skill, or the person's own.
pub fn canonical(name: &str) -> String {
    let clean = name.trim();
    // Java's equalsIgnoreCase, without building lowercase copies.
    let same = |a: &str| {
        a.chars()
            .flat_map(char::to_lowercase)
            .eq(clean.chars().flat_map(char::to_lowercase))
    };
    for s in CATALOG.iter() {
        if same(s.name) || s.aliases.iter().any(|a| same(a)) {
            return s.name.to_owned();
        }
    }
    clean.to_owned()
}

/// The catalog spelling of each skill, at most 60 characters, without duplicates (any case).
pub fn normalise(skills: &[String]) -> Vec<String> {
    let mut seen = std::collections::HashSet::new();
    skills
        .iter()
        .filter(|s| !s.trim().is_empty())
        .map(|s| crate::text::truncate(&canonical(s), 60).to_owned())
        .filter(|n| seen.insert(n.to_lowercase()))
        .collect()
}

/// Whether the catalog knows this skill by name or alias (then `mentions` uses the catalog's patterns).
pub fn known(name: &str) -> bool {
    !name.trim().is_empty() && {
        let c = canonical(name);
        CATALOG.iter().any(|s| s.name == c)
    }
}
