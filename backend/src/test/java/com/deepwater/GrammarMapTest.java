package com.deepwater;

import static org.assertj.core.api.Assertions.assertThat;

import com.deepwater.echo.GrammarMap;
import com.deepwater.echo.GrammarSearch;
import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The grammar maps: one shape for every language, every link points at a real lesson or exam part, search works. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:grammar-map;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")
@AutoConfigureTestRestTemplate
class GrammarMapTest {
    @Autowired
    GrammarMap map;

    @Autowired
    GrammarSearch search;

    @Autowired
    ObjectMapper json;

    @Autowired
    TestRestTemplate http;

    @Test
    void everyLanguageHasAMapAndEveryLinkIsReal() throws IOException {
        assertThat(map.languages()).contains("da", "pl", "de", "es");
        Set<String> lessons = new HashSet<>();
        var resolver = new PathMatchingResourcePatternResolver();
        for (var file : resolver.getResources("classpath:echo/catalog/*.json"))
            lessons.add(json.readTree(file.getInputStream().readAllBytes())
                    .path("id")
                    .asString());
        Set<String> examParts = new HashSet<>();
        for (var file : resolver.getResources("classpath:exam/*.json")) {
            JsonNode exam = json.readTree(file.getInputStream().readAllBytes());
            exam.path("parts")
                    .forEach(part -> examParts.add(
                            exam.path("id").asString() + ":" + part.path("id").asString()));
        }
        Set<String> ids = new HashSet<>();
        for (String language : map.languages()) {
            assertThat(map.points(language)).as(language).hasSizeGreaterThanOrEqualTo(10);
            for (GrammarMap.Point point : map.points(language)) {
                assertThat(ids.add(point.id())).as("unique id " + point.id()).isTrue();
                assertThat(point.id()).startsWith(language + ".");
                assertThat(GrammarMap.CATEGORIES).as(point.id()).contains(point.category());
                assertThat(point.rule()).as(point.id()).isNotBlank();
                assertThat(point.examples()).as(point.id()).isNotEmpty();
                assertThat(point.keywords()).as(point.id()).isNotEmpty();
                assertThat(point.lessons()).as(point.id()).isNotEmpty();
                assertThat(lessons).as("lessons of " + point.id()).containsAll(point.lessons());
                assertThat(examParts).as("exam parts of " + point.id()).containsAll(point.examParts());
            }
        }
    }

    @Test
    void typicalMistakesFindTheirGrammarPoint() {
        Map<String, String[]> cases = Map.of(
                "de.word-order.verb-final",
                        new String[] {
                            "de", "weil ich bin krank", "weil ich krank bin", "verb goes to the end after weil"
                        },
                "de.cases.dative", new String[] {"de", "mit den Bus", "mit dem Bus", "mit takes the dative"},
                "da.negation.ikke-main",
                        new String[] {"da", "Jeg ikke har tid", "Jeg har ikke tid", "ikke comes after the verb"},
                "da.word-order.v2", new String[] {"da", "I dag jeg går", "I dag går jeg", "the verb must be second"},
                "pl.negation.genitive",
                        new String[] {"pl", "nie mam czas", "nie mam czasu", "after nie use the genitive"},
                "pl.tense.past-gender", new String[] {"pl", "ona był", "ona była", "past tense for a woman"},
                "es.verbs.ser-estar", new String[] {"es", "soy cansada", "estoy cansada", "use estar for a state"},
                "es.mood.opinion",
                        new String[] {"es", "no creo que es", "no creo que sea", "subjunctive after no creo que"});
        cases.forEach((expected, mistake) -> {
            GrammarSearch.Hint hint = search.hintFor(mistake[0], mistake[1], mistake[2], mistake[3]);
            assertThat(hint).as(expected).isNotNull();
            assertThat(hint.pointId()).as(String.join(" | ", mistake)).isEqualTo(expected);
            assertThat(hint.lessonId()).isNotBlank();
        });
        assertThat(search.search("de", "zzz qqq", 3)).isEmpty();
        assertThat(search.search("sv", "weil", 3)).isEmpty();
    }

    @Test
    void signedInLearnerCanSearchTheMap() {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of(
                        "name", "grammar",
                        "email", "grammar-" + UUID.randomUUID() + "@example.test",
                        "password", "A-good-demo-password-2026"),
                Map.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth((String) body.get("token"));
        String result = http.exchange(
                        "/api/v1/echo/grammar/de/search?q=wann als oder wenn",
                        HttpMethod.GET,
                        new HttpEntity<>(headers),
                        String.class)
                .getBody();
        assertThat(result).contains("\"how\":\"KEYWORDS\"", "de.tense.praeteritum");
        assertThat(http.getForEntity("/api/v1/echo/grammar/de", String.class)
                        .getStatusCode()
                        .value())
                .isEqualTo(401);
    }
}
