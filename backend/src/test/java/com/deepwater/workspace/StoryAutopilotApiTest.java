package com.deepwater.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Story autopilot end to end against an in-memory GitHub: approve → issue (ai-story) → spec-ready → owner approves the
 * spec (ai-build) → pr-ready + draft PR → in review. Two owner gates, and nothing can merge or deploy.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@Import(StoryAutopilotApiTest.FakeGitHub.class)
@TestPropertySource(
        properties = {
            "deepwater.workspace.owner-email=autopilot-owner@deepwater.test",
            "deepwater.workspace.github.sync-minutes=0"
        })
class StoryAutopilotApiTest {
    private static final String OWNER_EMAIL = "autopilot-owner@deepwater.test";
    private static final String PASSWORD = "A-good-demo-password-2026";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static String ownerToken;

    @Autowired
    TestRestTemplate http;

    @Autowired
    InMemoryTracker github;

    @BeforeEach
    void githubWorks() {
        github.failing = false;
    }

    @Test
    void anApprovedStoryGoesToGitHubAndComesBackAsADraftPullRequestWithTwoOwnerGates() throws Exception {
        JsonNode task = propose("Add a listening drill to Echo");
        String id = task.get("id").asString();

        // Gate 1: approving the story opens a GitHub issue that asks the Action for a spec.
        JsonNode spec = post(
                "/tasks/" + id + "/approve",
                Map.of("version", task.get("version").asInt()));
        assertThat(spec.get("status").asString()).isEqualTo("SPEC");
        int issue = spec.get("issueNumber").asInt();
        assertThat(spec.get("issueUrl").asString()).endsWith("/issues/" + issue);
        assertThat(github.labels(issue)).containsExactly("ai-story");
        assertThat(github.titles.get(issue)).isEqualTo("story: Add a listening drill to Echo");
        assertThat(github.bodies.get(issue))
                .contains(
                        "deepwater-workspace-task: " + id,
                        "- [ ] Given a learner",
                        "Nothing merges or deploys by itself");

        // Nothing moves until the Action says the spec is ready.
        assertThat(post("/autopilot/sync", Map.of()).get("moved").asInt()).isZero();
        assertThat(send(
                                HttpMethod.POST,
                                "/tasks/" + id + "/approve-spec",
                                Map.of("version", spec.get("version").asInt()))
                        .getStatusCode()
                        .value())
                .isEqualTo(409);
        github.addLabel(issue, "spec-ready");
        assertThat(post("/autopilot/sync", Map.of()).get("moved").asInt()).isEqualTo(1);
        JsonNode review = get("/tasks/" + id);
        assertThat(review.get("status").asString()).isEqualTo("SPEC_REVIEW");

        // Gate 2: the owner approves the spec; the Action is asked to build.
        JsonNode building = post(
                "/tasks/" + id + "/approve-spec",
                Map.of("version", review.get("version").asInt()));
        assertThat(building.get("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(github.labels(issue)).contains("ai-story", "ai-build").doesNotContain("spec-ready");

        // A pull request alone is not enough: the Action marks the end of its run with pr-ready.
        github.pulls.put(
                "story/" + issue, new StoryTracker.PullRequest(7, "https://github.test/pull/7", "open", true, false));
        assertThat(post("/autopilot/sync", Map.of()).get("moved").asInt()).isZero();
        github.addLabel(issue, "pr-ready");
        post("/autopilot/sync", Map.of());
        JsonNode inReview = get("/tasks/" + id);
        assertThat(inReview.get("status").asString()).isEqualTo("IN_REVIEW");
        assertThat(inReview.get("pullRequestUrl").asString()).isEqualTo("https://github.test/pull/7");
        assertThat(inReview.get("evidence").asString()).contains("https://github.test/pull/7", "(draft)");

        // Sending it back puts the note on the issue and asks the Action to build again.
        JsonNode back = post(
                "/tasks/" + id + "/send-back",
                Map.of("version", inReview.get("version").asInt(), "note", "Add a test for empty audio."));
        assertThat(back.get("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(github.comments.get(issue)).anyMatch(c -> c.contains("Add a test for empty audio."));
        assertThat(github.labels(issue)).contains("ai-build").doesNotContain("pr-ready");

        assertThat(back.get("events").findValuesAsString("action"))
                .containsExactly(
                        "PROPOSED",
                        "APPROVED",
                        "ISSUE_OPENED",
                        "SPEC_READY",
                        "SPEC_APPROVED",
                        "SUBMITTED",
                        "SENT_BACK");
        assertThat(back.get("events").findValuesAsString("actor"))
                .containsExactly("owner", "owner", "github", "github", "owner", "github", "owner");
    }

    @Test
    void theOwnerCanAskForTheSpecAgain() throws Exception {
        JsonNode task = propose("Show Harbor salary ranges");
        String id = task.get("id").asString();
        int issue = post(
                        "/tasks/" + id + "/approve",
                        Map.of("version", task.get("version").asInt()))
                .get("issueNumber")
                .asInt();
        github.addLabel(issue, "spec-ready");
        post("/autopilot/sync", Map.of());
        JsonNode review = get("/tasks/" + id);

        assertThat(send(
                                HttpMethod.POST,
                                "/tasks/" + id + "/redo-spec",
                                Map.of("version", review.get("version").asInt()))
                        .getBody())
                .contains("Say what the spec should change");
        JsonNode redo = post(
                "/tasks/" + id + "/redo-spec",
                Map.of("version", review.get("version").asInt(), "note", "Use gross yearly pay in DKK."));
        assertThat(redo.get("status").asString()).isEqualTo("SPEC");
        assertThat(github.labels(issue)).contains("ai-respec").doesNotContain("spec-ready", "ai-build");
        assertThat(github.comments.get(issue)).anyMatch(c -> c.contains("Use gross yearly pay in DKK."));
    }

    @Test
    void whenGitHubFailsTheTaskStaysApprovedAndCanBeRetried() throws Exception {
        JsonNode task = propose("Explain Amber's safe meet link");
        String id = task.get("id").asString();
        github.failing = true;
        JsonNode approved = post(
                "/tasks/" + id + "/approve",
                Map.of("version", task.get("version").asInt()));
        assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.get("issueNumber").isNull()).isTrue();
        assertThat(approved.get("events").findValuesAsString("action")).contains("GITHUB_FAILED");
        assertThat(approved.get("handoff").asString()).startsWith("/deepwater-developer:feature");

        github.failing = false;
        JsonNode retried = post("/tasks/" + id + "/autopilot", Map.of());
        assertThat(retried.get("status").asString()).isEqualTo("SPEC");
        assertThat(get("/autopilot").get("enabled").asBoolean()).isTrue();
    }

    // ------------------------------------------------------------------ fake GitHub

    @TestConfiguration
    static class FakeGitHub {
        @Bean
        @Primary
        InMemoryTracker inMemoryTracker() {
            return new InMemoryTracker();
        }
    }

    static class InMemoryTracker implements StoryTracker {
        final Map<Integer, Set<String>> labels = new ConcurrentHashMap<>();
        final Map<Integer, String> titles = new ConcurrentHashMap<>();
        final Map<Integer, String> bodies = new ConcurrentHashMap<>();
        final Map<Integer, List<String>> comments = new ConcurrentHashMap<>();
        final Map<String, PullRequest> pulls = new ConcurrentHashMap<>();
        volatile boolean failing;
        private int next = 500;

        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public String repository() {
            return "example/deepwater";
        }

        @Override
        public synchronized Issue openIssue(String title, String body, Set<String> labels) {
            if (failing) throw new IllegalStateException("GitHub is down");
            int n = next++;
            titles.put(n, title);
            bodies.put(n, body);
            this.labels.put(n, new LinkedHashSet<>(labels));
            return new Issue(n, "https://github.test/example/deepwater/issues/" + n);
        }

        @Override
        public Set<String> labels(int issue) {
            return Set.copyOf(labels.getOrDefault(issue, Set.of()));
        }

        @Override
        public void addLabel(int issue, String label) {
            labels.computeIfAbsent(issue, k -> new LinkedHashSet<>()).add(label);
        }

        @Override
        public void removeLabel(int issue, String label) {
            labels.getOrDefault(issue, new LinkedHashSet<>()).remove(label);
        }

        @Override
        public void comment(int issue, String body) {
            comments.computeIfAbsent(issue, k -> new ArrayList<>()).add(body);
        }

        @Override
        public Optional<PullRequest> pullRequest(String branch) {
            return Optional.ofNullable(pulls.get(branch));
        }
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode propose(String title) throws Exception {
        var body = new HashMap<String, Object>();
        body.put("title", title);
        body.put("product", "ECHO");
        body.put("roleId", "product-manager");
        body.put("objective", "Learners practise listening.");
        body.put("acceptanceCriteria", List.of("Given a learner, when they open the drill, then audio plays"));
        return post("/tasks", body);
    }

    private JsonNode get(String path) throws Exception {
        return json(send(HttpMethod.GET, path, null));
    }

    private JsonNode post(String path, Object body) throws Exception {
        return json(send(HttpMethod.POST, path, body));
    }

    private ResponseEntity<String> send(HttpMethod method, String path, Object body) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(owner());
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/api/v1/workspace" + path, method, new HttpEntity<>(body, headers), String.class);
    }

    private synchronized String owner() {
        if (ownerToken == null) {
            var response = http.postForEntity(
                    "/api/v1/auth/register",
                    Map.of("name", "Autopilot Owner", "email", OWNER_EMAIL, "password", PASSWORD),
                    Map.class);
            ownerToken = response.getStatusCode().is2xxSuccessful()
                    ? (String) response.getBody().get("token")
                    : (String) http.postForObject(
                                    "/api/v1/auth/login", Map.of("email", OWNER_EMAIL, "password", PASSWORD), Map.class)
                            .get("token");
        }
        return ownerToken;
    }

    private static JsonNode json(ResponseEntity<String> response) throws Exception {
        assertThat(response.getStatusCode().is2xxSuccessful())
                .as(response.getBody())
                .isTrue();
        return JSON.readTree(response.getBody());
    }
}
