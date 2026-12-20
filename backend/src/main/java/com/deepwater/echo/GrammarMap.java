package com.deepwater.echo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The grammar map of every Echo language, read from echo/grammar/*.json. Every language uses the same shape: grammar
 * points with a shared category, a CEFR band, a short rule, examples, typical mistakes, search keywords, and the
 * lessons and exam parts that teach or test the point. Languages fill in only the categories they have.
 */
@Component
public class GrammarMap {
    /** The shared categories; a point outside them is a data error caught by the tests. */
    public static final List<String> CATEGORIES = List.of(
            "WORD_ORDER",
            "VERB_FORMS",
            "TENSE_ASPECT",
            "MOOD",
            "CASES_AGREEMENT",
            "ARTICLES_GENDER",
            "PRONOUNS",
            "NEGATION",
            "PREPOSITIONS",
            "CLAUSES_LINKING",
            "WORD_FORMATION",
            "REGISTER");

    private final Map<String, List<Point>> byLanguage = new LinkedHashMap<>();

    public GrammarMap(ObjectMapper json) throws IOException {
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath:echo/grammar/*.json");
        for (Resource file : files) {
            LanguageMap map = json.readValue(file.getInputStream().readAllBytes(), LanguageMap.class);
            byLanguage.put(map.language(), List.copyOf(map.points()));
        }
    }

    public List<String> languages() {
        return List.copyOf(byLanguage.keySet());
    }

    public List<Point> points(String language) {
        return byLanguage.getOrDefault(language, List.of());
    }

    public Optional<Point> point(String id) {
        return byLanguage.values().stream()
                .flatMap(List::stream)
                .filter(point -> point.id().equals(id))
                .findFirst();
    }

    /** All the text of a point that search may match on, with how much each part counts. */
    List<Weighted> searchableText(Point point) {
        List<Weighted> parts = new ArrayList<>();
        point.keywords().forEach(keyword -> parts.add(new Weighted(keyword, 3)));
        parts.add(new Weighted(point.name(), 2));
        point.mistakes().forEach(mistake -> parts.add(new Weighted(mistake, 2)));
        point.examples().forEach(example -> parts.add(new Weighted(example, 1)));
        parts.add(new Weighted(point.rule(), 1));
        return parts;
    }

    record Weighted(String text, int weight) {}

    record LanguageMap(String language, List<Point> points) {}

    /**
     * One grammar point. examParts are "examId:partId", for example "german-b1:writing".
     */
    public record Point(
            String id,
            String category,
            String band,
            String name,
            String rule,
            List<String> examples,
            List<String> mistakes,
            List<String> keywords,
            List<String> lessons,
            List<String> examParts) {}
}
