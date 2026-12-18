package com.deepwater.news;

import java.io.StringReader;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Reading public news feeds (RSS 2.0 and Atom) and sorting each item into the Deepwater products it touches.
 * Pure functions, so they are tested without the network. Feed text is data from the internet: the parser refuses
 * DTDs and external entities, strips HTML, and clips every field.
 */
public final class NewsFeeds {
    private NewsFeeds() {}

    /** One news item as read from a feed. */
    record Item(
            String source,
            String title,
            String url,
            String summary,
            Instant publishedAt,
            String topic,
            List<String> products) {}

    /** A configured feed: "Name|https://url". */
    record Feed(String name, String url) {
        static Feed parse(String spec) {
            String s = spec == null ? "" : spec.strip();
            int bar = s.indexOf('|');
            String name = bar > 0 ? s.substring(0, bar).strip() : s;
            String url = bar > 0 ? s.substring(bar + 1).strip() : s;
            if (!url.startsWith("https://") && !url.startsWith("http://")) return null;
            return new Feed(clip(name, 80), url);
        }
    }

    private static final Pattern TAGS = Pattern.compile("<[^>]*>");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    /**
     * Keyword rules, in product order. An item can touch several products; an item that matches none is general AI
     * news for the PLATFORM (the shared AI layer: models, agents, MCP). Words are matched as whole words.
     */
    static final Map<String, List<String>> RULES = new java.util.LinkedHashMap<>();

    static {
        RULES.put(
                "ECHO",
                List.of(
                        "language learning",
                        "learn a language",
                        "duolingo",
                        "babbel",
                        "tutor",
                        "tutoring",
                        "education",
                        "edtech",
                        "students",
                        "student",
                        "teacher",
                        "teachers",
                        "classroom",
                        "exam",
                        "exams",
                        "pronunciation",
                        "speech recognition",
                        "translation",
                        "translate",
                        "flashcards",
                        "spaced repetition"));
        RULES.put(
                "HARBOR",
                List.of(
                        "jobs",
                        "job",
                        "hiring",
                        "recruiting",
                        "recruiter",
                        "recruitment",
                        "career",
                        "careers",
                        "resume",
                        "cv",
                        "workforce",
                        "employers",
                        "employer",
                        "layoffs",
                        "visa",
                        "immigration",
                        "relocation",
                        "labor market",
                        "talent"));
        RULES.put(
                "AMBER",
                List.of(
                        "dating",
                        "tinder",
                        "hinge",
                        "bumble",
                        "match group",
                        "relationships",
                        "romance",
                        "loneliness",
                        "friendship",
                        "social app",
                        "matchmaking"));
        RULES.put(
                "AI_FASHION",
                List.of(
                        "fashion",
                        "apparel",
                        "clothing",
                        "outfit",
                        "outfits",
                        "stylist",
                        "styling",
                        "retail",
                        "e-commerce",
                        "ecommerce",
                        "shopping",
                        "virtual try-on",
                        "try-on",
                        "luxury",
                        "wardrobe"));
        RULES.put(
                "ASK_DEEPWATER",
                List.of(
                        "assistant",
                        "assistants",
                        "chatbot",
                        "chatbots",
                        "agent",
                        "agents",
                        "agentic",
                        "mcp",
                        "model context protocol",
                        "voice mode",
                        "tool use",
                        "function calling",
                        "rag",
                        "retrieval"));
    }

    /**
     * What kind of AI news it is, for software engineers reading the Home page: the first topic whose words appear.
     * GENERAL when none does.
     */
    public static final Map<String, List<String>> TOPICS = new java.util.LinkedHashMap<>();

    static {
        TOPICS.put(
                "CODING",
                List.of(
                        "coding",
                        "code",
                        "developer",
                        "developers",
                        "programming",
                        "software engineering",
                        "software engineer",
                        "github",
                        "copilot",
                        "ide",
                        "pull request",
                        "code review",
                        "java",
                        "spring",
                        "python",
                        "typescript",
                        "react",
                        "devtools",
                        "refactoring",
                        "testing"));
        TOPICS.put(
                "AGENTS",
                List.of(
                        "agent",
                        "agents",
                        "agentic",
                        "mcp",
                        "model context protocol",
                        "tool use",
                        "function calling",
                        "workflow",
                        "workflows",
                        "automation",
                        "a2a"));
        TOPICS.put(
                "MODELS",
                List.of(
                        "model",
                        "models",
                        "llm",
                        "llms",
                        "gemini",
                        "claude",
                        "gpt",
                        "llama",
                        "mistral",
                        "open-weight",
                        "open weights",
                        "benchmark",
                        "benchmarks",
                        "reasoning",
                        "fine-tuning",
                        "fine-tune"));
        TOPICS.put(
                "INFRA",
                List.of(
                        "gpu",
                        "gpus",
                        "inference",
                        "kubernetes",
                        "cloud",
                        "datacenter",
                        "data center",
                        "latency",
                        "serving",
                        "observability",
                        "database",
                        "vector database"));
        TOPICS.put(
                "SECURITY",
                List.of(
                        "security",
                        "vulnerability",
                        "vulnerabilities",
                        "prompt injection",
                        "jailbreak",
                        "privacy",
                        "breach",
                        "malware",
                        "regulation",
                        "ai act"));
    }

    /** The topic of an item (see {@link #TOPICS}). */
    static String topic(String title, String summary) {
        String text = words(title, summary);
        for (var entry : TOPICS.entrySet()) {
            for (String word : entry.getValue()) if (text.contains(" " + word + " ")) return entry.getKey();
        }
        return "GENERAL";
    }

    private static String words(String title, String summary) {
        return " "
                + SPACES.matcher(((title == null ? "" : title) + " " + (summary == null ? "" : summary))
                                .toLowerCase(Locale.ROOT)
                                .replaceAll("[^\\p{L}\\p{N}+\\-]", " "))
                        .replaceAll(" ")
                + " ";
    }

    /** The products an item touches, from its title and summary; PLATFORM when nothing more specific matches. */
    static List<String> classify(String title, String summary) {
        String text = words(title, summary);
        Set<String> out = new LinkedHashSet<>();
        RULES.forEach((product, words) -> {
            for (String word : words) {
                if (text.contains(" " + word + " ")) {
                    out.add(product);
                    break;
                }
            }
        });
        if (out.isEmpty()) out.add("PLATFORM");
        return List.copyOf(out);
    }

    /** Items of one RSS or Atom document, newest first as the feed gives them; malformed entries are skipped. */
    static List<Item> parse(String source, String xml) {
        Document doc = read(xml);
        List<Item> items = new ArrayList<>();
        Element root = doc.getDocumentElement();
        boolean atom = "feed".equals(local(root));
        NodeList entries = root.getElementsByTagNameNS("*", atom ? "entry" : "item");
        for (int i = 0; i < entries.getLength(); i++) {
            Element e = (Element) entries.item(i);
            String title = clean(child(e, "title"), 300);
            String url = atom ? atomLink(e) : clean(child(e, "link"), 1000);
            if (url == null || url.isBlank()) url = clean(child(e, "guid"), 1000);
            if (title == null || url == null || !(url.startsWith("https://") || url.startsWith("http://"))) continue;
            String summary = clean(first(e, "description", "summary", "content", "encoded"), 1000);
            Instant at = date(first(e, "pubDate", "published", "updated", "date"));
            items.add(new Item(
                    clip(source, 80), title, url, summary, at, topic(title, summary), classify(title, summary)));
        }
        return items;
    }

    private static Document read(String xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            var builder = f.newDocumentBuilder();
            builder.setErrorHandler(null);
            return builder.parse(new InputSource(new StringReader(xml == null ? "" : xml.strip())));
        } catch (Exception ex) {
            throw new IllegalArgumentException("Not a readable RSS or Atom feed: " + ex.getMessage(), ex);
        }
    }

    private static String atomLink(Element entry) {
        String fallback = null;
        NodeList links = entry.getElementsByTagNameNS("*", "link");
        for (int i = 0; i < links.getLength(); i++) {
            Element link = (Element) links.item(i);
            if (link.getParentNode() != entry) continue;
            String rel = link.getAttribute("rel");
            String href = link.getAttribute("href");
            if (rel.isEmpty() || "alternate".equals(rel)) return clip(href.strip(), 1000);
            if (fallback == null) fallback = href;
        }
        return fallback == null ? null : clip(fallback.strip(), 1000);
    }

    private static String first(Element e, String... names) {
        for (String name : names) {
            String value = child(e, name);
            if (value != null && !value.isBlank()) return value;
        }
        return null;
    }

    /** The text of a direct child element by local name, or null. */
    private static String child(Element e, String name) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c && name.equals(local(c))) return c.getTextContent();
        }
        return null;
    }

    private static String local(Element e) {
        return e.getLocalName() != null ? e.getLocalName() : e.getTagName();
    }

    /** HTML removed, common entities decoded, whitespace collapsed, clipped. */
    static String clean(String raw, int max) {
        if (raw == null) return null;
        String text = TAGS.matcher(raw)
                .replaceAll(" ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#8217;", "’")
                .replace("&#8216;", "‘")
                .replace("&#8220;", "“")
                .replace("&#8221;", "”")
                .replace("&#8211;", "–")
                .replace("&#8212;", "—");
        text = SPACES.matcher(text).replaceAll(" ").strip();
        return text.isEmpty() ? null : clip(text, max);
    }

    private static String clip(String text, int max) {
        if (text == null) return null;
        return text.length() <= max ? text : text.substring(0, max - 1).strip() + "…";
    }

    /** RFC 1123 (RSS) or ISO 8601 (Atom, Dublin Core); now when missing or unreadable. */
    static Instant date(String raw) {
        if (raw == null || raw.isBlank()) return Instant.now();
        String s = raw.strip();
        try {
            return ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeParseException ignored) {
            // try ISO next
        }
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException ignored) {
            return Instant.now();
        }
    }
}
