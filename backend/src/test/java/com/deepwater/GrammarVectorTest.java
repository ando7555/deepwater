package com.deepwater;

import static org.assertj.core.api.Assertions.assertThat;

import com.deepwater.echo.GrammarLookup;
import com.deepwater.echo.GrammarMap;
import com.deepwater.echo.GrammarSearch;
import com.deepwater.echo.GrammarVectorIndex;
import com.deepwater.echo.TextEmbedder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Grammar vector search (ADR-0003 §6) with a fake embedder: indexing only re-embeds changed points, the vector path
 * answers when ready, the keyword match answers when the model fails, and the labelled mistake set is scored.
 */
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:grammar-vectors;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "deepwater.echo.grammar.min-similarity=0.1"
        })
class GrammarVectorTest {
    static final AtomicBoolean FAIL = new AtomicBoolean();
    static final AtomicInteger TEXTS = new AtomicInteger();

    /** A stand-in model: hashed bag of words, so similar wording gives similar vectors. No network. */
    @TestConfiguration
    static class FakeModel {
        @Bean
        @Primary
        TextEmbedder fakeEmbedder() {
            return new TextEmbedder() {
                @Override
                public boolean available() {
                    return true;
                }

                @Override
                public String model() {
                    return "fake-bag-of-words";
                }

                @Override
                public List<float[]> embed(List<String> texts) {
                    if (FAIL.get()) throw new IllegalStateException("model down");
                    TEXTS.addAndGet(texts.size());
                    List<float[]> vectors = new ArrayList<>();
                    for (String text : texts) {
                        float[] vector = new float[512];
                        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}]+"))
                            if (word.length() > 1) vector[Math.floorMod(word.hashCode(), 512)] += 1;
                        vectors.add(vector);
                    }
                    return vectors;
                }
            };
        }
    }

    @Autowired
    GrammarVectorIndex index;

    @Autowired
    GrammarLookup lookup;

    @Autowired
    GrammarSearch keywords;

    @Autowired
    GrammarMap map;

    @Autowired
    JdbcTemplate db;

    @Autowired
    ObjectMapper json;

    @Test
    void indexesOnceThenAnswersByVectorAndFallsBackWhenTheModelFails() {
        FAIL.set(false);
        index.refresh();
        int total = map.languages().stream().mapToInt(l -> map.points(l).size()).sum();
        assertThat(db.queryForObject("select count(*) from echo_grammar_vectors", Integer.class))
                .isEqualTo(total);
        int before = TEXTS.get();
        assertThat(index.refresh()).as("nothing changed, nothing re-embedded").isZero();
        assertThat(TEXTS.get()).isEqualTo(before);
        assertThat(index.ready("de")).isTrue();

        GrammarLookup.Result byVector = lookup.find("de", "weil ich bin krank, verb at the end after weil", 3);
        assertThat(byVector.how()).isEqualTo(GrammarLookup.VECTOR);
        assertThat(byVector.matches()).isNotEmpty();

        FAIL.set(true);
        try {
            GrammarLookup.Result fallback = lookup.find("de", "weil ich bin krank", 3);
            assertThat(fallback.how()).isEqualTo(GrammarLookup.KEYWORDS);
            assertThat(fallback.matches().getFirst().point().id()).isEqualTo("de.word-order.verb-final");
            List<GrammarSearch.Hint> hints = lookup.hints("pl", List.of("nie mam czas nie mam czasu genitive"));
            assertThat(hints.getFirst().how()).isEqualTo(GrammarLookup.KEYWORDS);
            assertThat(hints.getFirst().pointId()).isEqualTo("pl.negation.genitive");
        } finally {
            FAIL.set(false);
        }
    }

    @Test
    void labelledMistakesAreScoredForBothSearches() throws Exception {
        FAIL.set(false);
        index.refresh();
        JsonNode items = json.readTree(new ClassPathResource("echo/grammar-eval.json")
                        .getInputStream()
                        .readAllBytes())
                .path("items");
        int keywordHits = 0;
        int vectorHits = 0;
        for (JsonNode item : items) {
            String language = item.path("language").asString();
            String expected = item.path("expected").asString();
            assertThat(map.point(expected)).as(expected).isPresent();
            String query = GrammarSearch.markText(
                    item.path("original").asString(),
                    item.path("corrected").asString(),
                    item.path("explanation").asString());
            if (keywords.search(language, query, 3).stream()
                    .anyMatch(m -> m.point().id().equals(expected))) keywordHits++;
            GrammarLookup.Result byVector = lookup.find(language, query, 3);
            if (byVector.matches().stream().anyMatch(m -> m.point().id().equals(expected))) vectorHits++;
        }
        double keywordRate = (double) keywordHits / items.size();
        System.out.printf(
                "Grammar eval: %d items, keyword top-3 %.0f%%, fake-vector top-3 %.0f%%%n",
                items.size(), keywordRate * 100, 100.0 * vectorHits / items.size());
        // The keyword match is the fallback, so it must stay good on its own.
        assertThat(keywordRate).isGreaterThanOrEqualTo(0.8);
    }
}
