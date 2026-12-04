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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class MovePlanApiTest {
    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate db;

    @Autowired
    ObjectMapper json;

    @Test
    void withoutACitizenshipGroupThePlanAsksForATrack() {
        String token = register();
        JsonNode plan = plan(send(HttpMethod.GET, "/api/v1/harbor/move", token, null));
        assertThat(plan.get("track").isNull()).isTrue();
        assertThat(plan.get("steps").size()).isZero();
        assertThat(plan.get("country").asString()).isEqualTo("DK");
        assertThat(plan.get("disclaimer").asString()).contains("not legal advice");
    }

    @Test
    void theTrackFollowsTheTalentProfileAndStepsUnlockInOrder() {
        String token = register();
        send(
                HttpMethod.PUT,
                "/api/v1/harbor/profile",
                token,
                Map.of(
                        "skills",
                        List.of("Java"),
                        "citizenship",
                        "OTHER",
                        "targetCountries",
                        List.of("DK"),
                        "remotePreference",
                        "ANY"));
        JsonNode plan = plan(send(HttpMethod.GET, "/api/v1/harbor/move", token, null));
        assertThat(plan.get("track").asString()).isEqualTo("NON_EU");
        assertThat(plan.get("trackChosen").asBoolean()).isFalse();
        assertThat(ids(plan)).contains("permit-scheme", "permit-apply", "bank").doesNotContain("eu-residence");
        assertThat(plan.get("nextStepId").asString()).isEqualTo("job");
        assertThat(step(plan, "permit-apply").get("state").asString()).isEqualTo("WAITING");
        assertThat(step(plan, "cpr").get("waitingOn").toString())
                .contains("Find a home", "Apply for the residence and work permit");
        // Every step that states a rule links an official page.
        for (JsonNode step : plan.get("steps"))
            if (step.get("app").isNull())
                assertThat(step.get("source").get("url").asString()).startsWith("https://");

        plan = plan(send(
                HttpMethod.PUT,
                "/api/v1/harbor/move/steps/job",
                token,
                Map.of("status", "DONE", "note", "Offer from Pleo")));
        plan = plan(send(HttpMethod.PUT, "/api/v1/harbor/move/steps/permit-scheme", token, Map.of("status", "DONE")));
        assertThat(step(plan, "job").get("note").asString()).isEqualTo("Offer from Pleo");
        assertThat(step(plan, "permit-apply").get("state").asString()).isEqualTo("READY");
        assertThat(plan.get("done").asInt()).isEqualTo(2);
        assertThat(plan.get("nextStepId").asString()).isEqualTo("permit-apply");

        // A status change without a note keeps the note.
        plan = plan(send(HttpMethod.PUT, "/api/v1/harbor/move/steps/job", token, Map.of("status", "DONE")));
        assertThat(step(plan, "job").get("note").asString()).isEqualTo("Offer from Pleo");
    }

    @Test
    void theOwnerCanPickATrackAndAMoveDate() {
        String token = register();
        JsonNode plan = plan(
                send(HttpMethod.PUT, "/api/v1/harbor/move", token, Map.of("track", "EU", "moveDate", "2027-03-01")));
        assertThat(plan.get("track").asString()).isEqualTo("EU");
        assertThat(plan.get("trackChosen").asBoolean()).isTrue();
        assertThat(plan.get("moveDate").asString()).isEqualTo("2027-03-01");
        assertThat(plan.get("daysToMove").isNumber()).isTrue();
        assertThat(ids(plan)).contains("eu-residence", "cpr").doesNotContain("permit-apply", "bank");
        // On the EU track the CPR step waits for the home and the EU residence document only.
        assertThat(step(plan, "cpr").get("waitingOn").size()).isEqualTo(2);

        assertThat(send(HttpMethod.PUT, "/api/v1/harbor/move", token, Map.of("track", "MARS"))
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
        assertThat(send(HttpMethod.PUT, "/api/v1/harbor/move", token, Map.of("moveDate", "next week"))
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
        assertThat(send(HttpMethod.PUT, "/api/v1/harbor/move/steps/nope", token, Map.of("status", "DONE"))
                        .getStatusCode()
                        .value())
                .isEqualTo(404);
        assertThat(send(HttpMethod.PUT, "/api/v1/harbor/move/steps/cpr", token, Map.of("status", "MAYBE"))
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
    }

    @Test
    void anOfferInTheTrackerNudgesButNeverTicks() {
        String token = register();
        send(HttpMethod.PUT, "/api/v1/harbor/move", token, Map.of("track", "EU"));
        String jobId =
                db.queryForObject("select id from harbor_jobs order by id fetch first 1 rows only", String.class);
        send(HttpMethod.PUT, "/api/v1/harbor/applications/" + jobId, token, Map.of("status", "OFFER"));
        JsonNode job = step(plan(send(HttpMethod.GET, "/api/v1/harbor/move", token, null)), "job");
        assertThat(job.get("status").asString()).isEqualTo("TODO");
        assertThat(job.get("hint").asString()).contains("Offer");
    }

    @Test
    void thePlanIsPrivateAndDeletedWithTheAccount() {
        assertThat(send(HttpMethod.GET, "/api/v1/harbor/move", "not-a-token", null)
                        .getStatusCode()
                        .value())
                .isEqualTo(401);
        String email = "move-" + UUID.randomUUID() + "@example.test";
        String token = register(email);
        send(HttpMethod.PUT, "/api/v1/harbor/move", token, Map.of("track", "EU"));
        send(HttpMethod.PUT, "/api/v1/harbor/move/steps/home", token, Map.of("status", "DONE"));
        String accountId = db.queryForObject(
                "select account_id from harbor_move_plans order by updated_at desc fetch first 1 rows only",
                String.class);
        assertThat(db.queryForObject(
                        "select count(*) from harbor_move_steps where account_id=?", Integer.class, accountId))
                .isEqualTo(1);
        assertThat(send(HttpMethod.DELETE, "/api/v1/auth/account", token, Map.of("confirmEmail", email))
                        .getStatusCode()
                        .value())
                .isEqualTo(204);
        assertThat(db.queryForObject(
                        "select count(*) from harbor_move_steps where account_id=?", Integer.class, accountId))
                .isZero();
        assertThat(db.queryForObject(
                        "select count(*) from harbor_move_plans where account_id=?", Integer.class, accountId))
                .isZero();
    }

    private JsonNode plan(ResponseEntity<String> response) {
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        return json.readTree(response.getBody());
    }

    private static List<String> ids(JsonNode plan) {
        return plan.get("steps").valueStream().map(s -> s.get("id").asString()).toList();
    }

    private static JsonNode step(JsonNode plan, String id) {
        return plan.get("steps")
                .valueStream()
                .filter(s -> s.get("id").asString().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private String register() {
        return register("move-" + UUID.randomUUID() + "@example.test");
    }

    private String register(String email) {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of("name", "Move Tester", "email", email, "password", "A-good-demo-password-2026"),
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
