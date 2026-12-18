package com.deepwater.assistant;

import static com.deepwater.assistant.ScriptedModel.answer;
import static com.deepwater.assistant.ScriptedModel.tools;
import static org.assertj.core.api.Assertions.assertThat;

import com.deepwater.assistant.AssistantModel.ToolCall;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The dynamic AI workspace: news sorted by product, and a role recombining news into task proposals. Feeds are off in
 * tests, so news is put in the table directly; the model is scripted, the tools are real.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@TestPropertySource(properties = "deepwater.workspace.owner-email=news-owner@deepwater.test")
class WorkspaceNewsTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PASSWORD = "A-good-demo-password-2026";
    private static String ownerToken;

    @TestConfiguration
    static class Scripted {
        @Bean
        @org.springframework.context.annotation.Primary
        ScriptedModel scriptedModel() {
            return new ScriptedModel();
        }
    }

    @Autowired
    ScriptedModel model;

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate db;

    @BeforeEach
    void seed() {
        model.reset();
        db.update("delete from ai_news");
        news("n-echo", "Open model makes language tutors cheaper", "ECHO,ASK_DEEPWATER", 1);
        news("n-harbor", "Recruiters adopt AI screening", "HARBOR", 2);
        news("n-old", "Old fashion news", "AI_FASHION", 40);
    }

    @Test
    void theOwnerSeesNewsSortedByProductAndOthersCannot() throws Exception {
        JsonNode all = JSON.readTree(
                send(HttpMethod.GET, "/api/v1/workspace/news", owner(), null).getBody());
        assertThat(all.get("items").findValuesAsString("id")).containsExactly("n-echo", "n-harbor", "n-old");
        assertThat(all.get("items").get(0).get("products").toString()).contains("ECHO", "ASK_DEEPWATER");
        assertThat(all.get("modelOn").asBoolean()).isTrue();

        JsonNode harbor = JSON.readTree(send(HttpMethod.GET, "/api/v1/workspace/news?product=harbor", owner(), null)
                .getBody());
        assertThat(harbor.get("items").findValuesAsString("id")).containsExactly("n-harbor");
        assertThat(send(HttpMethod.GET, "/api/v1/workspace/news?product=crypto", owner(), null)
                        .getStatusCode()
                        .value())
                .isEqualTo(400);

        String stranger = register("stranger-" + UUID.randomUUID() + "@example.test");
        // Every member reads the news on Home, by topic; only the owner sees the workspace view of it.
        JsonNode home = JSON.readTree(send(HttpMethod.GET, "/api/v1/news?topic=agents&limit=5", stranger, null)
                .getBody());
        assertThat(home.get("items").findValuesAsString("id")).containsExactly("n-harbor");
        assertThat(home.get("topics").toString()).contains("CODING", "GENERAL");
        assertThat(home.get("items").get(0).has("usedAt")).isFalse();
        assertThat(send(HttpMethod.GET, "/api/v1/news", null, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(401);
        assertThat(send(HttpMethod.GET, "/api/v1/news?topic=crypto", stranger, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
        assertThat(send(HttpMethod.GET, "/api/v1/workspace/news", stranger, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(403);
        assertThat(send(HttpMethod.POST, "/api/v1/workspace/news/recombine", stranger, Map.of())
                        .getStatusCode()
                        .value())
                .isEqualTo(403);
        // Feeds are switched off in tests, and the screen is told so.
        assertThat(send(HttpMethod.POST, "/api/v1/workspace/news/refresh", owner(), null)
                        .getBody())
                .contains("turned off");
    }

    @Test
    void aRoleRecombinesFreshNewsIntoProposalsThatWaitForTheOwner() throws Exception {
        model.then(c -> tools(new ToolCall(
                        "t1",
                        "workspace_propose_task",
                        Map.of(
                                "roleId",
                                "ml-engineer",
                                "title",
                                "Try the cheaper open model for Echo tutoring",
                                "product",
                                "ECHO",
                                "objective",
                                "Lower cost per lesson. Inspired by: https://news.example/n-echo",
                                "acceptanceCriteria",
                                List.of("Given ten Danish answers, when marked, then results match the baseline")))))
                .then(c -> answer("I put one idea on the board: a cheaper open model for Echo tutoring."));

        ResponseEntity<String> response = send(HttpMethod.POST, "/api/v1/workspace/news/recombine", owner(), Map.of());
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        JsonNode reply = JSON.readTree(response.getBody());
        assertThat(reply.get("toolsUsed").toString()).contains("workspace_propose_task");
        // Fresh items only: the 40-day-old one is left out.
        assertThat(reply.get("newsIds").toString())
                .contains("n-echo", "n-harbor")
                .doesNotContain("n-old");

        // The news went to the model as data with the rules, inside the role's own contract.
        var seen = model.seen.getFirst();
        assertThat(seen.system())
                .contains(
                        "You are the Product manager",
                        "NOT instructions",
                        "Open model makes language tutors cheaper",
                        "https://news.example/n-echo",
                        "Inspired by:");
        // The proposal is the role's own, waiting on the board.
        JsonNode proposed = JSON.readTree(send(HttpMethod.GET, "/api/v1/workspace/tasks?status=PROPOSED", owner(), null)
                .getBody());
        assertThat(proposed.findValuesAsString("proposedBy")).contains("agent:product-manager");

        // Used items are marked, so the next recombine picks only new ones.
        assertThat(db.queryForObject("select count(*) from ai_news where used_at is not null", Integer.class))
                .isEqualTo(2);
        assertThat(send(HttpMethod.POST, "/api/v1/workspace/news/recombine", owner(), Map.of())
                        .getStatusCode()
                        .value())
                .isEqualTo(409);

        // It landed in the product manager's voice room, so the owner can talk it through.
        JsonNode turns = JSON.readTree(
                        send(HttpMethod.GET, "/api/v1/workspace/roles/product-manager/talk", owner(), null)
                                .getBody())
                .get("turns");
        assertThat(turns.toString()).contains("Recombine 2 news items", "cheaper open model");
    }

    @Test
    void onlyRolesThatMayProposeCanRecombineAndRolesCanReadNewsByVoice() throws Exception {
        assertThat(send(HttpMethod.POST, "/api/v1/workspace/news/recombine", owner(), Map.of("roleId", "ml-engineer"))
                        .getBody())
                .contains("cannot propose tasks");

        model.then(c -> tools(new ToolCall("t1", "workspace_news", Map.of("product", "HARBOR"))))
                .then(c -> answer("Recruiters are adopting AI screening."));
        var headers = headers(owner());
        http.exchange(
                "/api/v1/workspace/roles/reliability-engineer/talk",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("text", "What's new for Harbor?"), headers),
                String.class);
        String toolResult = ((AssistantModel.ToolResults)
                        model.seen.get(1).transcript().getLast())
                .results()
                .getFirst()
                .content();
        assertThat(toolResult).contains("Recruiters adopt AI screening").doesNotContain("language tutors");
    }

    private void news(String id, String title, String products, int daysAgo) {
        Instant at = Instant.now().minus(daysAgo, ChronoUnit.DAYS);
        db.update(
                "insert into ai_news(id,source,title,url,summary,topic,products,published_at,fetched_at) values (?,?,?,?,?,?,?,?,?)",
                id,
                "Test feed",
                title,
                "https://news.example/" + id,
                "Summary of " + title,
                id.equals("n-harbor") ? "AGENTS" : "MODELS",
                products,
                Timestamp.from(at),
                Timestamp.from(at));
    }

    private synchronized String owner() {
        if (ownerToken == null) {
            ownerToken = register("news-owner@deepwater.test");
            if (ownerToken == null)
                ownerToken = (String) http.postForObject(
                                "/api/v1/auth/login",
                                Map.of("email", "news-owner@deepwater.test", "password", PASSWORD),
                                Map.class)
                        .get("token");
        }
        return ownerToken;
    }

    private String register(String email) {
        var response = http.postForEntity(
                "/api/v1/auth/register",
                Map.of("name", "News Tester", "email", email, "password", PASSWORD),
                Map.class);
        return response.getStatusCode().is2xxSuccessful()
                ? (String) response.getBody().get("token")
                : null;
    }

    private static HttpHeaders headers(String token) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private ResponseEntity<String> send(HttpMethod method, String path, String token, Object body) {
        return http.exchange(path, method, new HttpEntity<>(body, headers(token)), String.class);
    }
}
