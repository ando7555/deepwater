package com.deepwater.echo;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * The one entry point for grammar search (ADR-0003 §6): the vector search when it is on and ready, otherwise, or
 * when the model fails, the keyword match. Every answer says which one answered, so the screen can be honest.
 */
@Service
public class GrammarLookup {
    public static final String VECTOR = "VECTOR";
    public static final String KEYWORDS = "KEYWORDS";
    private static final Logger log = LoggerFactory.getLogger(GrammarLookup.class);

    private final GrammarSearch keywordSearch;
    private final GrammarVectorIndex vectors;
    private final TextEmbedder embedder;
    private final GrammarMap map;
    private final double minSimilarity;

    public GrammarLookup(
            GrammarSearch keywordSearch,
            GrammarVectorIndex vectors,
            TextEmbedder embedder,
            GrammarMap map,
            @Value("${deepwater.echo.grammar.min-similarity:0.6}") double minSimilarity) {
        this.keywordSearch = keywordSearch;
        this.vectors = vectors;
        this.embedder = embedder;
        this.map = map;
        this.minSimilarity = minSimilarity;
    }

    /** The best points for a mistake or a question, best first. */
    public Result find(String language, String text, int limit) {
        if (text == null || text.isBlank()) return new Result(KEYWORDS, List.of());
        String query = text.length() > GrammarSearch.MAX_QUERY ? text.substring(0, GrammarSearch.MAX_QUERY) : text;
        if (vectors.ready(language)) {
            try {
                float[] vector = embedder.embed(List.of(query)).getFirst();
                return new Result(VECTOR, matches(language, vector, limit));
            } catch (RuntimeException ex) {
                log.warn("Grammar vector search failed, keyword match answers: {}", ex.getMessage());
            }
        }
        return new Result(KEYWORDS, keywordSearch.search(language, query, limit));
    }

    /** One hint per query (null where nothing fits), with one model call for all of them. */
    public List<GrammarSearch.Hint> hints(String language, List<String> queries) {
        if (queries.isEmpty()) return List.of();
        if (vectors.ready(language)) {
            try {
                List<float[]> embedded = embedder.embed(queries.stream()
                        .map(q -> q.length() > GrammarSearch.MAX_QUERY ? q.substring(0, GrammarSearch.MAX_QUERY) : q)
                        .toList());
                List<GrammarSearch.Hint> hints = new ArrayList<>();
                for (float[] vector : embedded) {
                    List<GrammarSearch.Match> best = matches(language, vector, 1);
                    hints.add(
                            best.isEmpty()
                                    ? null
                                    : keywordSearch.hintOf(best.getFirst().point(), VECTOR));
                }
                return hints;
            } catch (RuntimeException ex) {
                log.warn("Grammar vector hints failed, keyword match answers: {}", ex.getMessage());
            }
        }
        List<GrammarSearch.Hint> hints = new ArrayList<>();
        for (String query : queries) {
            List<GrammarSearch.Match> best = keywordSearch.search(language, query, 1);
            hints.add(
                    best.isEmpty() ? null : keywordSearch.hintOf(best.getFirst().point(), KEYWORDS));
        }
        return hints;
    }

    private List<GrammarSearch.Match> matches(String language, float[] vector, int limit) {
        return vectors.nearest(language, vector, Math.clamp(limit, 1, 10)).stream()
                .filter(scored -> scored.similarity() >= minSimilarity)
                .map(scored -> map.point(scored.pointId())
                        .map(point -> new GrammarSearch.Match(point, Math.round(scored.similarity() * 1000) / 1000.0))
                        .orElse(null))
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    public record Result(String how, List<GrammarSearch.Match> matches) {}
}
