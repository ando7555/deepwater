package com.deepwater.savour;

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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class SavourApiTest {
    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate db;

    @Autowired
    ObjectMapper json;

    @Test
    void aNewPersonGetsAnEmptyClosetWithChoicesAndNoAi() {
        assertThat(send(HttpMethod.GET, "/api/v1/savour", "not-a-token", null)
                        .getStatusCode()
                        .value())
                .isEqualTo(401);
        JsonNode closet = ok(send(HttpMethod.GET, "/api/v1/savour", register(), null));
        assertThat(closet.get("items").size()).isZero();
        assertThat(closet.get("ai").get("available").asBoolean()).isFalse();
        assertThat(closet.get("options").get("occasions").toString()).contains("Job interview", "Date");
    }

    @Test
    void wardrobeTasteLooksAndFeedbackWorkEndToEnd() {
        String token = register();
        String shirt = add(token, "White linen shirt", "TOP", "White", "CLASSIC", "LIGHT");
        add(token, "Navy chinos", "BOTTOM", "navy", "CLASSIC", "MEDIUM");
        add(token, "Red trainers", "SHOES", "red", "SPORTY", null);
        add(token, "Brown loafers", "SHOES", "brown", "CLASSIC", null);
        assertThat(send(HttpMethod.POST, "/api/v1/savour/items", token, Map.of("name", "", "category", "TOP"))
                        .getStatusCode()
                        .value())
                .isEqualTo(400);

        JsonNode prefs = ok(send(
                HttpMethod.PUT,
                "/api/v1/savour/preferences",
                token,
                Map.of("styles", List.of("CLASSIC"), "avoidColours", List.of("Red"))));
        assertThat(prefs.get("avoidColours").get(0).asString()).isEqualTo("red");

        // Asking for AI where none is configured falls back to rules and says so.
        JsonNode result = ok(send(
                HttpMethod.POST,
                "/api/v1/savour/looks",
                token,
                Map.of("occasion", "DATE", "weather", "WARM", "mood", "ELEGANT", "useAi", true)));
        assertThat(result.get("source").asString()).isEqualTo("RULES");
        assertThat(result.get("notice").asString()).contains("not switched on");
        JsonNode look = result.get("looks").get(0);
        assertThat(look.toString())
                .contains("White linen shirt", "Brown loafers")
                .doesNotContain("Red trainers");

        JsonNode saved = ok(send(
                HttpMethod.POST,
                "/api/v1/savour/looks/feedback",
                token,
                Map.of("look", look, "occasion", "DATE", "verdict", "LOVE")));
        assertThat(saved.size()).isEqualTo(1);
        assertThat(saved.get(0).get("look").get("title").asString())
                .isEqualTo(look.get("title").asString());

        // A piece that is gone cannot be deleted twice, and a stranger cannot touch it.
        String other = register();
        assertThat(send(HttpMethod.DELETE, "/api/v1/savour/items/" + shirt, other, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(404);
        assertThat(send(
                                HttpMethod.DELETE,
                                "/api/v1/savour/looks/" + saved.get(0).get("id").asString(),
                                token,
                                null)
                        .getStatusCode()
                        .value())
                .isEqualTo(204);
        assertThat(send(HttpMethod.DELETE, "/api/v1/savour/items/" + shirt, token, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(204);
    }

    @Test
    void everythingIsDeletedWithTheAccount() {
        String email = "savour-" + UUID.randomUUID() + "@example.test";
        String token = register(email);
        String itemId = add(token, "Grey coat", "OUTERWEAR", "grey", "MINIMAL", "WARM");
        String accountId = db.queryForObject("select account_id from savour_items where id=?", String.class, itemId);
        ok(send(HttpMethod.PUT, "/api/v1/savour/preferences", token, Map.of("styles", List.of("MINIMAL"))));
        assertThat(send(HttpMethod.DELETE, "/api/v1/auth/account", token, Map.of("confirmEmail", email))
                        .getStatusCode()
                        .value())
                .isEqualTo(204);
        for (String table : List.of("savour_items", "savour_preferences", "savour_looks"))
            assertThat(db.queryForObject(
                            "select count(*) from " + table + " where account_id=?", Integer.class, accountId))
                    .isZero();
    }

    private String add(String token, String name, String category, String colour, String style, String warmth) {
        var body = new java.util.HashMap<String, Object>();
        body.put("name", name);
        body.put("category", category);
        body.put("colour", colour);
        body.put("style", style);
        body.put("warmth", warmth);
        ResponseEntity<String> response = send(HttpMethod.POST, "/api/v1/savour/items", token, body);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
        return json.readTree(response.getBody()).get("id").asString();
    }

    private JsonNode ok(ResponseEntity<String> response) {
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        return json.readTree(response.getBody());
    }

    private String register() {
        return register("savour-" + UUID.randomUUID() + "@example.test");
    }

    private String register(String email) {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of("name", "Savour Tester", "email", email, "password", "A-good-demo-password-2026"),
                Map.class);
        return (String) body.get("token");
    }

    private ResponseEntity<String> send(HttpMethod method, String path, String token, Object body) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }
}
