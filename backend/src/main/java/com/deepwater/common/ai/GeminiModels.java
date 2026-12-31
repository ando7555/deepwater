package com.deepwater.common.ai;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Which Gemini model to call. A model setting of {@code latest} (or no setting) means "the newest free model this
 * API key can use": Deepwater asks the provider's {@code /models} list once and takes the first entry of
 * {@code deepwater.ai.gemini.preferred} (newest first, free-tier models only) that the list contains. A named model
 * (for example {@code OPENAI_COMPAT_MODEL=gemini-3.5-flash-lite}) is used as it is. When the list cannot be read,
 * the last preferred model, the long-standing safe choice, is used.
 * <p>
 * gemini-4-hydrogen is left out of {@code latest} on purpose: with Deepwater's key its calls took 15 s to over 2
 * minutes even at low reasoning effort (live logs, December 2026). Name it in OPENAI_COMPAT_MODEL to use it anyway.
 */
@Component
public class GeminiModels {
    private static final Logger log = LoggerFactory.getLogger(GeminiModels.class);
    public static final String LATEST = "latest";
    static final String DEFAULT_PREFERRED = "gemini-3.8-flash,gemini-3.6-flash,gemini-3.5-flash-lite";

    private final List<String> preferred;
    private final ObjectMapper json;
    private final HttpClient http;
    private final Map<String, String> resolved = new ConcurrentHashMap<>();

    public GeminiModels(
            @Value("${deepwater.ai.gemini.preferred:gemini-3.8-flash,gemini-3.6-flash,gemini-3.5-flash-lite}")
                    String preferred,
            ObjectMapper json) {
        this.preferred = Arrays.stream(preferred.split(","))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .toList();
        this.json = json;
        this.http =
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** For tests and tools: never calls the network, so {@code latest} means the last (safe) preferred model. */
    public static GeminiModels offline() {
        return new GeminiModels(DEFAULT_PREFERRED, new ObjectMapper()) {
            @Override
            protected Set<String> available(String baseUrl, String apiKey) {
                return Set.of();
            }
        };
    }

    public List<String> preferred() {
        return preferred;
    }

    /** The model to call: the configured one, or for blank/{@code latest} the newest preferred model on offer. */
    public String resolve(String baseUrl, String apiKey, String configured) {
        if (!wantsLatest(configured)) return configured.strip();
        return resolved.computeIfAbsent(baseUrl, base -> {
            String pick = choose(configured, available(base, apiKey), preferred);
            log.info("Gemini model 'latest' resolved to {}", pick);
            return pick;
        });
    }

    static boolean wantsLatest(String configured) {
        return configured == null
                || configured.isBlank()
                || configured.strip().equalsIgnoreCase(LATEST)
                || configured.strip().equalsIgnoreCase("auto");
    }

    /** Pure choice, easy to test: the first preferred model that is available; the last preferred when none is. */
    static String choose(String configured, Set<String> available, List<String> preferred) {
        if (!wantsLatest(configured)) return configured.strip();
        for (String model : preferred) if (available.contains(model)) return model;
        return preferred.isEmpty() ? null : preferred.get(preferred.size() - 1);
    }

    /** Model ids the key can use, without the "models/" prefix; empty when the list cannot be read. */
    protected Set<String> available(String baseUrl, String apiKey) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/models"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + apiKey)
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                log.warn("Gemini model list answered HTTP {}; using the safe default", response.statusCode());
                return Set.of();
            }
            return ids(json.readTree(response.body()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Set.of();
        } catch (Exception e) {
            log.warn("Gemini model list could not be read ({}); using the safe default", e.toString());
            return Set.of();
        }
    }

    static Set<String> ids(JsonNode root) {
        List<String> out = new ArrayList<>();
        for (JsonNode model : root.path("data")) {
            String id = model.path("id").asString("");
            out.add(id.startsWith("models/") ? id.substring("models/".length()) : id);
        }
        return out.stream().filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }
}
