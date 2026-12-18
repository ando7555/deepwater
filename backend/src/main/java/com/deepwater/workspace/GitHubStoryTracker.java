package com.deepwater.workspace;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * GitHub REST adapter for the story autopilot. Needs a fine-grained token limited to the one repository with
 * Issues read/write and Pull requests read ({@code GITHUB_STORIES_TOKEN}); without it the tracker is off. Labels the
 * token adds fire the repository's story-autopilot workflow, because they come from the owner's token and not from
 * the workflow's own token.
 */
@Component
class GitHubStoryTracker implements StoryTracker {
    private final RestClient http;
    private final String repo;
    private final boolean enabled;

    GitHubStoryTracker(
            @Value("${deepwater.workspace.github.token:}") String token,
            @Value("${deepwater.workspace.github.repository:ando7555/deepwater}") String repo,
            @Value("${deepwater.workspace.github.api-url:https://api.github.com}") String apiUrl) {
        this.repo = repo.strip();
        this.enabled = token != null && !token.isBlank() && this.repo.matches("[\\w.-]+/[\\w.-]+");
        var factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(20));
        this.http = RestClient.builder()
                .baseUrl(apiUrl)
                .requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + (token == null ? "" : token.strip()))
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public String repository() {
        return repo;
    }

    @Override
    public Issue openIssue(String title, String body, Set<String> labels) {
        JsonNode issue = http.post()
                .uri("/repos/" + repo + "/issues")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("title", title, "body", body, "labels", List.copyOf(labels)))
                .retrieve()
                .body(JsonNode.class);
        if (issue == null) throw new IllegalStateException("GitHub returned no issue.");
        return new Issue(issue.path("number").asInt(), issue.path("html_url").asString(""));
    }

    @Override
    public Set<String> labels(int issue) {
        JsonNode labels = http.get()
                .uri("/repos/" + repo + "/issues/" + issue + "/labels?per_page=100")
                .retrieve()
                .body(JsonNode.class);
        Set<String> names = new LinkedHashSet<>();
        if (labels != null)
            for (JsonNode label : labels) names.add(label.path("name").asString(""));
        return names;
    }

    @Override
    public void addLabel(int issue, String label) {
        http.post()
                .uri("/repos/" + repo + "/issues/" + issue + "/labels")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("labels", List.of(label)))
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public void removeLabel(int issue, String label) {
        try {
            http.delete()
                    .uri("/repos/" + repo + "/issues/" + issue + "/labels/{label}", label)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.NotFound alreadyGone) {
            // Removing a label that is not there is fine: the goal state is reached.
        }
    }

    @Override
    public void comment(int issue, String body) {
        http.post()
                .uri("/repos/" + repo + "/issues/" + issue + "/comments")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("body", body))
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public Optional<PullRequest> pullRequest(String branch) {
        String owner = repo.substring(0, repo.indexOf('/'));
        JsonNode pulls = http.get()
                .uri("/repos/" + repo + "/pulls?state=all&per_page=5&head={head}", owner + ":" + branch)
                .retrieve()
                .body(JsonNode.class);
        if (pulls == null || pulls.isEmpty()) return Optional.empty();
        JsonNode pr = pulls.get(0);
        return Optional.of(new PullRequest(
                pr.path("number").asInt(),
                pr.path("html_url").asString(""),
                pr.path("state").asString(""),
                pr.path("draft").asBoolean(false),
                !pr.path("merged_at").isNull() && !pr.path("merged_at").isMissingNode()));
    }
}
