package com.deepwater.amber;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.HashMap;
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

/**
 * Amber one step beyond the big apps (owner ask 2026-12-02): "New in town" for people moving to a new city,
 * a safe first meeting with a link for a trusted contact, and the scam guard in conversations.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class AmberBeyondApiTest {
    private static final String PASSWORD = "A-good-demo-password-2026";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate db;

    @Test
    void someoneMovingToACityMeetsPeopleWhoLiveThere() throws Exception {
        String city = uniqueArea();
        String month = YearMonth.now(ZoneOffset.UTC).plusMonths(3).toString();
        var form = amberForm("Andre", "Warsaw-" + city, List.of("FRIENDS", "LANGUAGE"));
        form.put("movingTo", " " + city + " ");
        form.put("movingMonth", month);
        String mover = register();
        var saved = send(HttpMethod.PUT, "/api/v1/amber/profile", mover, form);
        assertThat(saved.getStatusCode().value()).as(saved.getBody()).isEqualTo(200);
        assertThat(json(saved).get("movingTo").asText()).isEqualTo(city);
        assertThat(json(saved).get("movingMonth").asText()).isEqualTo(month);

        String local = join("Freja", city, List.of("LANGUAGE"));
        JsonNode seenByMover = suggestion(mover, "Freja");
        assertThat(seenByMover.get("reasons").toString())
                .contains("Lives in " + city + ", where you are moving", "a language partner");
        JsonNode seenByLocal = suggestion(local, "Andre");
        assertThat(seenByLocal.get("reasons").toString()).contains("Is moving to " + city + ", where you live");
        assertThat(seenByLocal.get("person").get("movingTo").asText()).isEqualTo(city);
        assertThat(seenByLocal.get("person").get("movingMonth").asText()).isEqualTo(month);

        // A month far in the past or the future is refused; a blank city removes the move.
        form.put("movingMonth", "2001-01");
        assertThat(send(HttpMethod.PUT, "/api/v1/amber/profile", mover, form)
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
        form.put("movingTo", " ");
        var cleared = json(send(HttpMethod.PUT, "/api/v1/amber/profile", mover, form));
        assertThat(cleared.get("movingTo").isNull()).isTrue();
        assertThat(cleared.get("movingMonth").isNull()).isTrue();
    }

    @Test
    void aSafeMeetingNeedsBothYesesAndATrustedContactSeesTheCheckIn() throws Exception {
        String area = uniqueArea();
        String anna = join("Anna", area, List.of("DATING"));
        String mia = join("Mia", area, List.of("DATING"));
        String stranger = join("Sam", area, List.of("DATING"));
        String chat = connect(anna, mia);
        String meetingPath = "/api/v1/amber/connections/" + chat + "/meeting";
        assertThat(json(send(HttpMethod.GET, meetingPath, anna, null))
                        .get("meeting")
                        .isNull())
                .isTrue();

        Instant start = Instant.now().plus(Duration.ofDays(2)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        assertThat(send(HttpMethod.POST, meetingPath, anna, Map.of("place", "x", "startsAt", start.toString()))
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
        assertThat(send(
                                HttpMethod.POST,
                                meetingPath,
                                anna,
                                Map.of("place", "Café Norden, Østergade", "startsAt", "2001-01-01T10:00:00Z"))
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
        assertThat(send(
                                HttpMethod.POST,
                                meetingPath,
                                stranger,
                                Map.of("place", "Café Norden, Østergade", "startsAt", start.toString()))
                        .getStatusCode()
                        .value())
                .isEqualTo(404);
        var proposed = send(
                HttpMethod.POST,
                meetingPath,
                anna,
                Map.of("place", "Café Norden, Østergade", "startsAt", start.toString()));
        assertThat(proposed.getStatusCode().value()).as(proposed.getBody()).isEqualTo(200);
        String meeting = json(proposed).get("id").asText();
        assertThat(json(proposed).get("status").asText()).isEqualTo("PROPOSED");

        // No safety link before both said yes, and the proposer cannot accept their own plan.
        assertThat(send(HttpMethod.POST, "/api/v1/amber/meetings/" + meeting + "/safety-link", anna, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(409);
        assertThat(send(HttpMethod.POST, "/api/v1/amber/meetings/" + meeting + "/accept", anna, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(409);
        assertThat(send(HttpMethod.POST, "/api/v1/amber/meetings/" + meeting + "/accept", stranger, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(404);
        assertThat(json(send(HttpMethod.POST, "/api/v1/amber/meetings/" + meeting + "/accept", mia, null))
                        .get("status")
                        .asText())
                .isEqualTo("ACCEPTED");

        JsonNode withLink =
                json(send(HttpMethod.POST, "/api/v1/amber/meetings/" + meeting + "/safety-link", mia, null));
        String token = withLink.get("mySafetyLink").get("token").asText();
        assertThat(token).hasSizeGreaterThan(40);
        assertThat(Instant.parse(withLink.get("mySafetyLink").get("checkInBy").asText()))
                .isEqualTo(start.plus(Duration.ofHours(3)));
        // Anna is told that Mia shared the plan with someone, never with whom.
        assertThat(json(send(HttpMethod.GET, meetingPath, anna, null))
                        .get("meeting")
                        .get("otherSharedPlan")
                        .asBoolean())
                .isTrue();

        // The trusted contact needs no account.
        var trusted = http.getForEntity("/api/v1/amber/safety-links/" + token, String.class);
        assertThat(trusted.getStatusCode().value()).isEqualTo(200);
        JsonNode view = json(trusted);
        assertThat(view.get("friendName").asText()).isEqualTo("Mia");
        assertThat(view.get("meetingName").asText()).isEqualTo("Anna");
        assertThat(view.get("meetingCity").asText()).isEqualTo(area);
        assertThat(view.get("place").asText()).isEqualTo("Café Norden, Østergade");
        assertThat(view.get("state").asText()).isEqualTo("WAITING");
        assertThat(trusted.getBody()).doesNotContain("@example.test", "memberId");

        assertThat(json(send(HttpMethod.POST, "/api/v1/amber/meetings/" + meeting + "/check-in", mia, null))
                        .get("mySafetyLink")
                        .get("checkedInAt")
                        .isNull())
                .isFalse();
        assertThat(json(http.getForEntity("/api/v1/amber/safety-links/" + token, String.class))
                        .get("state")
                        .asText())
                .isEqualTo("CHECKED_IN");
        assertThat(http.getForEntity("/api/v1/amber/safety-links/not-a-real-token", String.class)
                        .getStatusCode()
                        .value())
                .isEqualTo(404);

        // Leaving Amber removes the plan and its link.
        assertThat(send(HttpMethod.DELETE, "/api/v1/amber/profile", mia, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(204);
        assertThat(http.getForEntity("/api/v1/amber/safety-links/" + token, String.class)
                        .getStatusCode()
                        .value())
                .isEqualTo(404);
    }

    @Test
    void trustedContactSeesLateWhenTheCheckInTimePassed() {
        Instant by = Instant.parse("2026-12-05T21:00:00Z");
        assertThat(AmberMeetings.trustedState("ACCEPTED", false, by, by.minusSeconds(60)))
                .isEqualTo("WAITING");
        assertThat(AmberMeetings.trustedState("ACCEPTED", false, by, by.plusSeconds(60)))
                .isEqualTo("LATE");
        assertThat(AmberMeetings.trustedState("ACCEPTED", true, by, by.plusSeconds(60)))
                .isEqualTo("CHECKED_IN");
        assertThat(AmberMeetings.trustedState("CANCELLED", false, by, by.plusSeconds(60)))
                .isEqualTo("CANCELLED");
    }

    @Test
    void theScamGuardHoldsBackContactDetailsAndWarnsOnlyTheReceiver() throws Exception {
        String area = uniqueArea();
        String anna = join("Anna", area, List.of("DATING"));
        String mia = join("Mia", area, List.of("DATING"));
        String chat = connect(anna, mia);
        String path = "/api/v1/amber/connections/" + chat + "/messages";

        var early = send(HttpMethod.POST, path, anna, Map.of("body", "Text me on +45 12 34 56 78"));
        assertThat(early.getStatusCode().value()).isEqualTo(400);
        assertThat(early.getBody()).contains("open after you have each written 3 messages");
        assertThat(send(HttpMethod.POST, path, anna, Map.of("body", "Let's move to WhatsApp, I'm rarely here"))
                        .getStatusCode()
                        .value())
                .isEqualTo(200);

        JsonNode seenByMia = json(send(HttpMethod.GET, path, mia, null)).get(0);
        assertThat(seenByMia.get("warning").asText()).isEqualTo("OTHER_APP");
        assertThat(seenByMia.get("warningText").asText()).contains("another app");
        assertThat(json(send(HttpMethod.GET, path, anna, null))
                        .get(0)
                        .get("warning")
                        .isNull())
                .isTrue();

        for (int i = 0; i < 2; i++) send(HttpMethod.POST, path, anna, Map.of("body", "Hello " + i));
        for (int i = 0; i < 3; i++) send(HttpMethod.POST, path, mia, Map.of("body", "Hi " + i));
        assertThat(send(HttpMethod.POST, path, anna, Map.of("body", "My number is +45 12 34 56 78"))
                        .getStatusCode()
                        .value())
                .isEqualTo(200);
    }

    private String connect(String from, String to) throws Exception {
        String invitation = invite(from, memberId(to));
        assertThat(send(HttpMethod.POST, "/api/v1/amber/invitations/" + invitation + "/accept", to, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(204);
        return invitation;
    }

    // ------------------------------------------------------------------ helpers
    private JsonNode suggestion(String token, String name) throws Exception {
        var response = send(HttpMethod.GET, "/api/v1/amber/suggestions", token, null);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        for (JsonNode item : json(response))
            if (name.equals(item.get("person").get("displayName").asText())) return item;
        throw new AssertionError(name + " not suggested: " + response.getBody());
    }

    private JsonNode person(String token, String name) throws Exception {
        return suggestion(token, name).get("person");
    }

    private String join(String name, String area, List<String> intents) {
        String token = register();
        var saved = send(HttpMethod.PUT, "/api/v1/amber/profile", token, amberForm(name, area, intents));
        assertThat(saved.getStatusCode().value()).as(saved.getBody()).isEqualTo(200);
        return token;
    }

    private static Map<String, Object> amberForm(String name, String area, List<String> intents) {
        var body = new HashMap<String, Object>();
        body.put("displayName", name);
        body.put("age", 30);
        body.put("confirmAdult", true);
        body.put("area", area);
        body.put("intents", intents);
        body.put("interests", List.of());
        return body;
    }

    private String invite(String token, String memberId) throws Exception {
        var response = send(HttpMethod.POST, "/api/v1/amber/invitations", token, Map.of("memberId", memberId));
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        return json(response).get("id").asText();
    }

    private String memberId(String token) throws Exception {
        return json(send(HttpMethod.GET, "/api/v1/amber/profile", token, null))
                .get("memberId")
                .asText();
    }

    private static String uniqueArea() {
        return "Town-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private String register() {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of(
                        "name",
                        "Amber Tester",
                        "email",
                        "amber-" + UUID.randomUUID() + "@example.test",
                        "password",
                        PASSWORD),
                Map.class);
        return (String) body.get("token");
    }

    private static JsonNode json(ResponseEntity<String> response) throws Exception {
        return JSON.readTree(response.getBody());
    }

    private static HttpHeaders headers(String token) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private ResponseEntity<String> send(HttpMethod method, String path, String token, Object body) {
        return http.exchange(path, method, new HttpEntity<>(body, headers(token)), String.class);
    }
}
