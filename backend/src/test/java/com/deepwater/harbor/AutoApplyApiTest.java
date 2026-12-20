package com.deepwater.harbor;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Auto-apply: Harbor drafts, the person approves the exact text, and only then does the sending agent (over MCP) see
 * the application. Any edit after approval takes it away from the agent again.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class AutoApplyApiTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate db;

    @Test
    void onlyApprovedUnchangedLettersReachTheAgentAndSendingMarksTheJobApplied() {
        String jobId = realJob();
        String token = register("Ana Apply");
        assertThat(send(HttpMethod.POST, "/api/v1/harbor/auto-apply/prepare", token, Map.of())
                        .getBody())
                .contains("Upload your CV first");
        send(
                HttpMethod.PUT,
                "/api/v1/harbor/profile",
                token,
                Map.of(
                        "headline",
                        "Senior Backend Engineer",
                        "skills",
                        List.of("Java", "Spring", "Kafka", "PostgreSQL"),
                        "yearsExperience",
                        8,
                        "citizenship",
                        "OTHER"));

        JsonNode drafts = json(
                send(HttpMethod.POST, "/api/v1/harbor/auto-apply/prepare", token, Map.of("minScore", 0, "max", 5)));
        JsonNode draft = null;
        for (JsonNode d : drafts) if (d.at("/job/id").asString().equals(jobId)) draft = d;
        assertThat(draft).as(drafts.toString()).isNotNull();
        for (JsonNode d : drafts) assertThat(d.at("/job/source").asString()).isNotEqualTo("SAMPLE");
        String id = draft.path("id").asString();
        String letter = draft.path("coverLetter").asString();
        assertThat(draft.path("status").asString()).isEqualTo("DRAFT");
        assertThat(draft.path("writtenBy").asString()).isEqualTo("template");
        assertThat(letter)
                .startsWith("Dear Fjord Systems hiring team,")
                .contains("Backend Engineer role at Fjord Systems", "Java")
                .endsWith("Kind regards,\nAna Apply");
        // Preparing again does not draft the same job twice.
        assertThat(json(send(HttpMethod.POST, "/api/v1/harbor/auto-apply/prepare", token, Map.of("minScore", 0)))
                        .toString())
                .doesNotContain(jobId);

        // Nothing reaches the agent before approval.
        assertThat(queue(token).path("items")).isEmpty();
        assertThat(call(token, "harbor_apply_report", Map.of("id", id, "outcome", "SENT"))
                        .path("isError")
                        .asBoolean())
                .isTrue();

        // An approval of text the person did not see is refused.
        assertThat(send(
                                HttpMethod.POST,
                                "/api/v1/harbor/auto-apply/" + id + "/approve",
                                token,
                                Map.of("coverLetter", letter + " extra"))
                        .getStatusCode()
                        .value())
                .isEqualTo(409);
        assertThat(json(send(
                                HttpMethod.POST,
                                "/api/v1/harbor/auto-apply/" + id + "/approve",
                                token,
                                Map.of("coverLetter", letter)))
                        .path("status")
                        .asString())
                .isEqualTo("APPROVED");
        JsonNode queue = queue(token);
        assertThat(queue.at("/items/0/id").asString()).isEqualTo(id);
        assertThat(queue.at("/items/0/coverLetter").asString()).isEqualTo(letter);
        assertThat(queue.at("/items/0/job/url").asString()).isEqualTo("https://jobs.example.test/fjord/1");
        assertThat(queue.at("/applicant/name").asString()).isEqualTo("Ana Apply");
        assertThat(queue.path("rules").toString()).contains("CAPTCHA");

        // Another person sees nothing and cannot report on it.
        String other = register("Bo Other");
        assertThat(queue(other).path("items")).isEmpty();
        assertThat(call(other, "harbor_apply_report", Map.of("id", id, "outcome", "SENT"))
                        .path("isError")
                        .asBoolean())
                .isTrue();

        // An edit after approval takes it back from the agent until approved again.
        String edited = letter.replace("Thank you", "Many thanks");
        assertThat(json(send(HttpMethod.PUT, "/api/v1/harbor/auto-apply/" + id, token, Map.of("coverLetter", edited)))
                        .path("status")
                        .asString())
                .isEqualTo("DRAFT");
        assertThat(queue(token).path("items")).isEmpty();
        send(HttpMethod.POST, "/api/v1/harbor/auto-apply/" + id + "/approve", token, Map.of("coverLetter", edited));

        JsonNode sent = text(call(
                token, "harbor_apply_report", Map.of("id", id, "outcome", "SENT", "note", "Thanks for applying!")));
        assertThat(sent.path("status").asString()).isEqualTo("SENT");
        assertThat(queue(token).path("items")).isEmpty();
        assertThat(send(HttpMethod.GET, "/api/v1/harbor/applications", token, null)
                        .getBody())
                .contains("\"status\":\"APPLIED\"", jobId);
        assertThat(call(token, "harbor_apply_report", Map.of("id", id, "outcome", "SENT"))
                        .path("isError")
                        .asBoolean())
                .isTrue();
    }

    @Test
    void theAgentCanHandAnApplicationBackToThePerson() {
        realJob();
        String token = register("Cy Stop");
        send(HttpMethod.PUT, "/api/v1/harbor/profile", token, Map.of("skills", List.of("Java", "Kafka")));
        JsonNode draft = json(send(
                        HttpMethod.POST, "/api/v1/harbor/auto-apply/prepare", token, Map.of("minScore", 0, "max", 1)))
                .get(0);
        String id = draft.path("id").asString();
        send(
                HttpMethod.POST,
                "/api/v1/harbor/auto-apply/" + id + "/approve",
                token,
                Map.of("coverLetter", draft.path("coverLetter").asString()));

        JsonNode stopped = text(call(
                token, "harbor_apply_report", Map.of("id", id, "outcome", "NEEDS_YOU", "note", "CAPTCHA on the form")));
        assertThat(stopped.path("status").asString()).isEqualTo("NEEDS_YOU");
        assertThat(stopped.path("agentNote").asString()).isEqualTo("CAPTCHA on the form");
        assertThat(queue(token).path("items")).isEmpty();
        assertThat(json(send(HttpMethod.POST, "/api/v1/harbor/auto-apply/" + id + "/skip", token, null))
                        .path("status")
                        .asString())
                .isEqualTo("SKIPPED");
        assertThat(json(send(HttpMethod.GET, "/api/v1/harbor/auto-apply", token, null))
                        .path("writtenBy")
                        .asString())
                .isEqualTo("template");
    }

    @Test
    void theHiringAssistantDraftsFromSavedRulesAndApprovesABatchOnlyAsShown() {
        String jobId = realJob();
        String token = register("Dee Assistant");
        send(HttpMethod.PUT, "/api/v1/harbor/profile", token, Map.of("skills", List.of("Java", "Spring", "Kafka")));
        assertThat(json(send(HttpMethod.GET, "/api/v1/harbor/auto-apply/rules", token, null))
                        .path("minScore")
                        .asInt())
                .isEqualTo(60);
        assertThat(send(
                                HttpMethod.PUT,
                                "/api/v1/harbor/auto-apply/rules",
                                token,
                                Map.of("countries", List.of("Denmark")))
                        .getStatusCode()
                        .value())
                .isEqualTo(400);

        // Rules that rule the job out draft nothing.
        send(
                HttpMethod.PUT,
                "/api/v1/harbor/auto-apply/rules",
                token,
                Map.of("minScore", 0, "countries", List.of("se"), "keywords", "", "perRun", 3));
        runAndWait(token);
        assertThat(send(HttpMethod.GET, "/api/v1/harbor/auto-apply", token, null)
                        .getBody())
                .doesNotContain(jobId);

        JsonNode rules = json(send(
                HttpMethod.PUT,
                "/api/v1/harbor/auto-apply/rules",
                token,
                Map.of("minScore", 0, "countries", List.of("dk"), "keywords", "kafka", "perRun", 3)));
        assertThat(rules.path("countries").toString()).isEqualTo("[\"DK\"]");
        assertThat(runAndWait(token).path("drafted").asInt()).isPositive();
        JsonNode drafts = json(send(HttpMethod.GET, "/api/v1/harbor/auto-apply", token, null))
                .path("drafts");
        JsonNode draft = null;
        for (JsonNode d : drafts) if (d.at("/job/id").asString().equals(jobId)) draft = d;
        assertThat(draft).as(drafts.toString()).isNotNull();
        String id = draft.path("id").asString();

        // A batch approves only letters that are still exactly what the person saw.
        JsonNode batch = json(send(
                HttpMethod.POST,
                "/api/v1/harbor/auto-apply/approve",
                token,
                List.of(Map.of(
                        "id", id, "coverLetter", draft.path("coverLetter").asString() + " changed"))));
        assertThat(batch.path("leftOut").toString()).contains(id);
        assertThat(queue(token).path("items")).isEmpty();
        batch = json(send(
                HttpMethod.POST,
                "/api/v1/harbor/auto-apply/approve",
                token,
                List.of(Map.of(
                        "id", id, "coverLetter", draft.path("coverLetter").asString()))));
        assertThat(batch.path("approved").toString()).contains(id);
        assertThat(queue(token).at("/items/0/id").asString()).isEqualTo(id);
    }

    @Test
    void withAutoApproveOnRolesThatFitTheRulesGoStraightToTheAgent() {
        String jobId = realJob();
        String token = register("Eli Auto");
        send(HttpMethod.PUT, "/api/v1/harbor/profile", token, Map.of("skills", List.of("Java", "Kafka")));
        JsonNode rules = json(send(
                HttpMethod.PUT,
                "/api/v1/harbor/auto-apply/rules",
                token,
                Map.of("minScore", 0, "countries", List.of("DK"), "perRun", 50, "autoApprove", true)));
        assertThat(rules.path("autoApprove").asBoolean()).isTrue();
        assertThat(rules.path("perRun").asInt()).isEqualTo(50);
        runAndWait(token);
        JsonNode queue = queue(token);
        assertThat(queue.path("items").toString()).contains(jobId);
        assertThat(send(HttpMethod.PUT, "/api/v1/harbor/auto-apply/rules", token, Map.of("perRun", 51))
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
    }

    @Test
    void templateLetterUsesOnlyTheProfileAndThePosting() {
        var job = JobSearchService.view(new Job(
                "x",
                "COMPANY",
                "Data Engineer",
                "Arla",
                "DK",
                "Aarhus",
                false,
                "UNKNOWN",
                "We use Python.",
                List.of(),
                "https://example.test",
                null));
        String body = CoverLetterWriter.TEMPLATE.body(
                new CoverLetterWriter.Applicant("Analytics Engineer", null, List.of("Python", "SQL"), 4, List.of()),
                job,
                new JobMatcher.Match(80, List.of("Python"), List.of(), List.of(), "UNKNOWN", List.of()));
        assertThat(body)
                .startsWith("I am writing to apply for the Data Engineer role at Arla.")
                .contains("I am an Analytics Engineer with 4 years of experience", "My work with Python fits");
        assertThat(OpenAiCompatibleCoverLetterWriter.clean("```\n**Hello** there\n```"))
                .isEqualTo("Hello there");
    }

    // ------------------------------------------------------------------ helpers

    private static final String JOB = "test-fjord-backend";

    /** A real (COMPANY) posting hides the demo samples, so it must not outlive this test for the other Harbor tests. */
    @AfterEach
    void removeRealJob() {
        db.update("delete from harbor_auto_apply where job_id=?", JOB);
        db.update("delete from harbor_applications where job_id=?", JOB);
        db.update("delete from harbor_jobs where id=?", JOB);
    }

    /** Starts the assistant and waits (at most 20 s) for its background run to finish. */
    private JsonNode runAndWait(String token) {
        send(HttpMethod.POST, "/api/v1/harbor/auto-apply/run", token, null);
        for (int i = 0; i < 200; i++) {
            JsonNode status = json(send(HttpMethod.GET, "/api/v1/harbor/auto-apply/run", token, null));
            if (!status.path("running").asBoolean()) return status;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("The assistant run did not finish.");
    }

    private String realJob() {
        String id = JOB;
        removeRealJob();
        db.update(
                "insert into harbor_jobs(id,source,title,company,country_code,location,remote,visa_signal,description,tags,url,posted_at) "
                        + "values(?,?,?,?,?,?,?,?,?,?,?,current_timestamp)",
                id,
                "COMPANY",
                "Backend Engineer",
                "Fjord Systems",
                "DK",
                "Copenhagen",
                false,
                "OFFERED",
                "We build payment systems with Java, Spring, Kafka and PostgreSQL. Visa sponsorship offered.",
                "Java,Spring,Kafka",
                "https://jobs.example.test/fjord/1");
        return id;
    }

    private JsonNode queue(String token) {
        return text(call(token, "harbor_apply_queue", Map.of()));
    }

    private JsonNode call(String token, String tool, Map<String, Object> arguments) {
        var headers = headers(token);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM));
        var message = Map.of(
                "jsonrpc",
                "2.0",
                "id",
                1,
                "method",
                "tools/call",
                "params",
                Map.of("name", tool, "arguments", arguments));
        JsonNode response =
                json(http.exchange("/mcp", HttpMethod.POST, new HttpEntity<>(message, headers), String.class));
        assertThat(response.has("result")).as(response.toString()).isTrue();
        return response.get("result");
    }

    private static JsonNode text(JsonNode result) {
        assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
        return JSON.readTree(result.at("/content/0/text").asString());
    }

    private String register(String name) {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of(
                        "name",
                        name,
                        "email",
                        "apply-" + UUID.randomUUID() + "@example.test",
                        "password",
                        "A-good-demo-password-2026"),
                Map.class);
        return (String) body.get("token");
    }

    private ResponseEntity<String> send(HttpMethod method, String path, String token, Object body) {
        return http.exchange(path, method, new HttpEntity<>(body, headers(token)), String.class);
    }

    private static HttpHeaders headers(String token) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private static JsonNode json(ResponseEntity<String> response) {
        return JSON.readTree(response.getBody());
    }
}
