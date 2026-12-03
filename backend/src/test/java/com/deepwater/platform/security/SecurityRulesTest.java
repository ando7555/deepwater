package com.deepwater.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.deepwater.tools.DeepwaterTools;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Who may call what: sign-in is checked once for all of /api, roles with @PreAuthorize, AI tools only for oneself. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"deepwater.teacher.email=teacher-sec@deepwater.test"})
@AutoConfigureTestRestTemplate
class SecurityRulesTest {
    @Autowired
    TestRestTemplate http;

    @Autowired
    DeepwaterTools tools;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void apiPathsNeedASignInBeforeAnyControllerRuns() {
        for (String path : List.of("/api/v1/harbor/profile", "/api/v1/amber/profile", "/api/v1/writing/submissions")) {
            ResponseEntity<Map> anonymous = get(path, null);
            assertThat(anonymous.getStatusCode()).as(path).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(anonymous.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(anonymous.getBody())
                    .containsEntry("detail", "Sign in to continue.")
                    .containsKey("requestId");
            assertThat(get(path, "not-a-real-session").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    @Test
    void publicPathsStayOpen() {
        assertThat(get("/api/v1/pricing", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(http.getForEntity("/actuator/health", String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void aLearnerCannotOpenTheTeachersReviewQueueButTheTeacherCan() {
        String learner = register("learner-" + UUID.randomUUID() + "@example.test");
        ResponseEntity<Map> denied = get("/api/v1/writing/review", learner);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(denied.getBody()).containsEntry("status", 403).containsKey("requestId");

        String teacher = register("teacher-sec@deepwater.test");
        assertThat(http.exchange(
                                "/api/v1/writing/review",
                                HttpMethod.GET,
                                new HttpEntity<>(bearer(teacher)),
                                String.class)
                        .getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void anAiToolCannotBeRunForAnotherAccountThanTheSignedInOne() {
        var me = new SignedInAccount("account-a", EnumSet.of(SignedInAccount.Role.LEARNER));
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(me, null, List.of()));

        DeepwaterTools.Outcome outcome = tools.call("account-b", "echo_cards", Map.of());

        assertThat(outcome.error()).isTrue();
        assertThat(outcome.text()).contains("only be used for your own account");
    }

    private ResponseEntity<Map> get(String path, String token) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(bearer(token)), Map.class);
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        return headers;
    }

    private String register(String email) {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of("name", "Security Test", "email", email, "password", "A-good-demo-password-2026"),
                Map.class);
        return (String) body.get("token");
    }
}
