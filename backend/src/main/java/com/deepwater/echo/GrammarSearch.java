package com.deepwater.echo;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Finds the grammar points that fit a learner's mistake or question. This is the keyword search: words of the query
 * are matched against each point's keywords, name, typical mistakes, examples and rule, rarer words counting more.
 * It needs no AI model and is the fallback for the vector search planned in the grammar map design.
 */
@Service
public class GrammarSearch {
    static final int MAX_QUERY = 2000;
    private static final double MIN_SCORE = 2.5;

    private final GrammarMap map;
    private final JdbcTemplate db;
    private final Map<String, Map<String, Map<String, Integer>>> index = new HashMap<>();
    private final Map<String, Map<String, Double>> idf = new HashMap<>();

    public GrammarSearch(GrammarMap map, JdbcTemplate db) {
        this.map = map;
        this.db = db;
        for (String language : map.languages()) buildIndex(language);
    }

    /** The best matching points for the text, best first; an empty list when nothing fits well enough. */
    public List<Match> search(String language, String text, int limit) {
        if (text == null || text.isBlank() || !index.containsKey(language)) return List.of();
        Set<String> words = words(text.length() > MAX_QUERY ? text.substring(0, MAX_QUERY) : text);
        Map<String, Double> rarity = idf.get(language);
        return map.points(language).stream()
                .map(point -> {
                    Map<String, Integer> weights = index.get(language).get(point.id());
                    double score = words.stream()
                            .filter(weights::containsKey)
                            .mapToDouble(word -> weights.get(word) * rarity.getOrDefault(word, 0.0))
                            .sum();
                    return new Match(point, Math.round(score * 100) / 100.0);
                })
                .filter(match -> match.score() >= MIN_SCORE)
                .sorted(Comparator.comparingDouble(Match::score).reversed())
                .limit(Math.max(1, Math.min(limit, 10)))
                .toList();
    }

    /** The best grammar point for one marked mistake, with the first lesson that teaches it, or null. */
    public Hint hintFor(String language, String original, String corrected, String explanation) {
        List<Match> best = search(language, markText(original, corrected, explanation), 1);
        return best.isEmpty() ? null : hintOf(best.getFirst().point(), GrammarLookup.KEYWORDS);
    }

    /** The text searched for one marked mistake. */
    public static String markText(String original, String corrected, String explanation) {
        return String.join(" ", nonNull(original), nonNull(corrected), nonNull(explanation))
                .strip();
    }

    /** A point as the learner sees it beside a mistake, with the first lesson that teaches it. */
    public Hint hintOf(GrammarMap.Point point, String how) {
        String lessonId = point.lessons().isEmpty() ? null : point.lessons().getFirst();
        return new Hint(point.id(), point.name(), point.rule(), lessonId, lessonTitle(lessonId), how);
    }

    private String lessonTitle(String lessonId) {
        if (lessonId == null) return null;
        return db.query("select title from echo_lessons where id=?", (rs, row) -> rs.getString(1), lessonId).stream()
                .findFirst()
                .orElse(null);
    }

    private void buildIndex(String language) {
        Map<String, Map<String, Integer>> points = new HashMap<>();
        Map<String, Integer> documentCount = new HashMap<>();
        for (GrammarMap.Point point : map.points(language)) {
            Map<String, Integer> weights = new HashMap<>();
            for (GrammarMap.Weighted part : map.searchableText(point))
                for (String word : words(part.text())) weights.merge(word, part.weight(), Math::max);
            points.put(point.id(), weights);
            weights.keySet().forEach(word -> documentCount.merge(word, 1, Integer::sum));
        }
        int total = Math.max(1, points.size());
        index.put(language, points);
        idf.put(
                language,
                documentCount.entrySet().stream()
                        .collect(Collectors.toMap(
                                Map.Entry::getKey, entry -> Math.log(1.0 + (double) total / entry.getValue()))));
    }

    static Set<String> words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}-]+"))
                .map(GrammarSearch::trimDashes)
                .filter(word -> word.length() > 1 || word.equals("å"))
                .collect(Collectors.toCollection(HashSet::new));
    }

    private static String trimDashes(String word) {
        int start = 0;
        int end = word.length();
        while (start < end && word.charAt(start) == '-') start++;
        while (end > start && word.charAt(end - 1) == '-') end--;
        return word.substring(start, end);
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    public record Match(GrammarMap.Point point, double score) {}

    /** What a learner sees beside a marked mistake: the grammar point and a lesson to practise it. */
    public record Hint(String pointId, String name, String rule, String lessonId, String lessonTitle, String how) {}
}
