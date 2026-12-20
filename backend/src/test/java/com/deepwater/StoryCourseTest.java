package com.deepwater;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Story-based course: every lesson opens with an episode of one running story per language. Own database. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:story-course;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "deepwater.teacher.email=story-owner@deepwater.test"
        })
@AutoConfigureTestRestTemplate
class StoryCourseTest {
    private static final String IMPORT = "mutation($c:String!){importEchoLessonFile(content:$c){saved titles}}";

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate db;

    @Autowired
    ObjectMapper json;

    @Test
    void everyCatalogLessonOpensWithAStoryEpisode() throws IOException {
        Map<String, Set<String>> titlesPerLanguage = new HashMap<>();
        List<String> missing = new ArrayList<>();
        for (var resource : new PathMatchingResourcePatternResolver().getResources("classpath:echo/catalog/*.json")) {
            JsonNode lesson = json.readTree(resource.getInputStream().readAllBytes());
            JsonNode story = lesson.get("story");
            if (story == null
                    || story.path("title").asString("").isBlank()
                    || story.path("text").asString("").isBlank()
                    || story.path("translation").asString("").isBlank()) {
                missing.add(resource.getFilename());
                continue;
            }
            assertThat(story.path("text").asString().length())
                    .as(resource.getFilename())
                    .isLessThanOrEqualTo(2000);
            assertThat(titlesPerLanguage
                            .computeIfAbsent(lesson.path("languageCode").asString(), _ -> new HashSet<>())
                            .add(story.path("title").asString()))
                    .as("episode titles are unique within a language: " + resource.getFilename())
                    .isTrue();
        }
        assertThat(missing).as("lessons without a story episode").isEmpty();
        assertThat(titlesPerLanguage).containsKeys("da", "de", "pl", "es");
    }

    @Test
    void catalogStoryReachesTheLearner() {
        String id = "da-01-hello";
        assertThat(db.queryForObject("select story_text from echo_lessons where id=?", String.class, id))
                .isNotBlank();
        // A teacher's own story is what the learner sees.
        db.update(
                "update echo_lessons set story_title='Mine',story_text='Min egen.',story_translation='My own.' where id=?",
                id);
        db.update("update echo_lessons set review_status='PUBLISHED' where id=?", id);
        String learner = register("story-learner");
        graph(
                "mutation{startEcho(goal:\"Live in Denmark\",languageCode:\"da\",selfReportedLevel:\"new\"){onboarded}}",
                Map.of(),
                learner);
        assertThat(graph("query{echoHome{lessons{id story{title text translation}}}}", Map.of(), learner))
                .contains("\"title\":\"Mine\"", "\"text\":\"Min egen.\"", "\"translation\":\"My own.\"");
    }

    @Test
    void lessonFileCarriesItsStoryAndChecksIt() {
        String owner = ownerToken();
        String title = "Story upload " + UUID.randomUUID();
        String file = """
            {"languageCode":"de","title":"%s","level":"A2 · uploaded","topic":"Uploads","objective":"Check uploads.",
              "explanation":"A lesson from a file.",
              "story":{"title":"Lea packt","text":"Lea packt ihren Koffer.","translation":"Lea packs her suitcase."},
              "exercises":[{"taskType":"TEXT","prompt":"Type ja","expectedAnswer":"ja"}]}""".formatted(title);
        assertThat(graph(IMPORT, Map.of("c", file), owner)).contains("\"saved\":1");
        assertThat(db.queryForObject("select story_text from echo_lessons where title=?", String.class, title))
                .isEqualTo("Lea packt ihren Koffer.");

        String bad = """
            {"languageCode":"de","title":"Bad story","level":"A2 · x","topic":"t","objective":"o","explanation":"e",
              "story":{"title":"Only a title"},
              "exercises":[{"taskType":"TEXT","prompt":"p","expectedAnswer":"x"}]}""";
        assertThat(post(IMPORT, Map.of("c", bad), owner))
                .contains("Nothing was saved", "story has no text", "story has no translation");
    }

    private String register(String name) {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of(
                        "name",
                        name,
                        "email",
                        name + "-" + UUID.randomUUID() + "@example.test",
                        "password",
                        "A-good-demo-password-2026"),
                Map.class);
        return (String) body.get("token");
    }

    private String ownerToken() {
        var ids = db.query(
                "select id from accounts where email=?", (rs, row) -> rs.getString(1), "story-owner@deepwater.test");
        if (ids.isEmpty()) {
            var body = http.postForObject(
                    "/api/v1/auth/register",
                    Map.of(
                            "name",
                            "Owner",
                            "email",
                            "story-owner@deepwater.test",
                            "password",
                            "A-good-demo-password-2026"),
                    Map.class);
            return (String) body.get("token");
        }
        String token = UUID.randomUUID().toString();
        db.update(
                "insert into user_sessions(token,account_id,expires_at) values(?,?,?)",
                token,
                ids.getFirst(),
                java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(3600)));
        return token;
    }

    private String graph(String query, Map<String, Object> variables, String token) {
        String body = post(query, variables, token);
        assertThat(body).doesNotContain("\"errors\"");
        return body;
    }

    private String post(String query, Map<String, Object> variables, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return http.postForObject(
                "/graphql", new HttpEntity<>(Map.of("query", query, "variables", variables), headers), String.class);
    }
}
