package com.deepwater.harbor;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Career moves in job search and the "Why this score" explanation, over HTTP, with no AI model configured. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class HarborExplanationApiTest {
    @Autowired
    TestRestTemplate http;

    @Test
    void aCareerMoveShowsOnlyThatMovesRolesAndTranslatesTheSkills() {
        String token = register();
        send(
                HttpMethod.PUT,
                "/api/v1/harbor/profile",
                token,
                Map.of(
                        "headline",
                        "Senior Backend Engineer",
                        "skills",
                        List.of("Java", "Spring", "Kafka", "Agile"),
                        "targetCountries",
                        List.of("DK", "CH")));

        JsonNode standard = json(get("/api/v1/harbor/jobs", token));
        assertThat(standard.path("pivot").isNull()).isTrue();
        assertThat(standard.path("jobs").get(0).path("match").path("parts")).hasSize(3);
        assertThat(standard.path("jobs")
                        .get(0)
                        .path("job")
                        .path("workStyle")
                        .path("lean")
                        .asString())
                .isNotBlank();

        JsonNode architecture = json(get("/api/v1/harbor/jobs?pivot=ARCHITECTURE", token));
        assertThat(architecture.path("pivot").path("label").asString()).isEqualTo("Architecture");
        assertThat(architecture.path("pivot").path("translated").toString())
                .contains("has designed event flows between services");
        List<String> titles = architecture
                .path("jobs")
                .valueStream()
                .map(j -> j.path("job").path("title").asString())
                .toList();
        assertThat(titles)
                .contains("Senior Cloud Architect")
                .allMatch(t -> CareerPivot.track("ARCHITECTURE").titleMatch(t) != null);

        JsonNode product = json(get("/api/v1/harbor/jobs?pivot=PRODUCT", token));
        assertThat(product.path("jobs")
                        .valueStream()
                        .map(j -> j.path("job").path("id").asString())
                        .toList())
                .contains("sample-dk-04");

        // An unknown move is no move: the standard search.
        assertThat(json(get("/api/v1/harbor/jobs?pivot=ASTRONAUT", token))
                        .path("totalJobs")
                        .asInt())
                .isEqualTo(standard.path("totalJobs").asInt());
        assertThat(get("/api/v1/harbor/pivots", token)).contains("\"PRODUCT\"", "\"ARCHITECTURE\"", "\"ENGINEERING\"");
    }

    @Test
    void theExplanationShowsRuleEvidenceRawRequirementsAndSaysWhenAiIsOff() {
        String token = register();
        send(
                HttpMethod.PUT,
                "/api/v1/harbor/profile",
                token,
                Map.of(
                        "headline",
                        "Senior Backend Engineer",
                        "skills",
                        List.of("Java", "Spring", "Kafka"),
                        "targetCountries",
                        List.of("DK")));

        JsonNode rules = json(get("/api/v1/harbor/jobs/sample-dk-01/explanation", token));
        assertThat(rules.path("source").asString()).isEqualTo("RULES");
        assertThat(rules.path("parts")
                        .valueStream()
                        .mapToInt(p -> p.path("points").asInt())
                        .sum())
                .isEqualTo(rules.path("score").asInt());
        assertThat(rules.path("matchedSkills").toString()).contains("Java");
        assertThat(rules.path("requirements").isArray()).isTrue();
        assertThat(rules.path("ai").path("used").asBoolean()).isFalse();
        assertThat(rules.path("ai").path("available").asBoolean()).isFalse();

        JsonNode askedAi = json(get("/api/v1/harbor/jobs/sample-dk-01/explanation?ai=true&pivot=PRODUCT", token));
        assertThat(askedAi.path("ai").path("used").asBoolean()).isFalse();
        assertThat(askedAi.path("ai").path("note").asString()).contains("only the rules are shown");
        assertThat(askedAi.path("careerMove").asString()).isEqualTo("Product");

        assertThat(send(HttpMethod.GET, "/api/v1/harbor/jobs/nope/explanation", token, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(404);
    }

    private String register() {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of(
                        "name",
                        "Harbor Tester",
                        "email",
                        "harbor-explain-" + UUID.randomUUID() + "@example.test",
                        "password",
                        "A-good-demo-password-2026"),
                Map.class);
        return (String) body.get("token");
    }

    private static JsonNode json(String body) {
        return new ObjectMapper().readTree(body);
    }

    private String get(String path, String token) {
        return send(HttpMethod.GET, path, token, null).getBody();
    }

    private org.springframework.http.ResponseEntity<String> send(
            HttpMethod method, String path, String token, Object body) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }
}
