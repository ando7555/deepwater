package com.deepwater.echo;

import com.deepwater.common.ai.AiCalls;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** Embeddings from any OpenAI-style /embeddings endpoint (Gemini by default). The reply is checked, never trusted. */
final class OpenAiCompatibleEmbedder implements TextEmbedder {
    static final int MAX_BATCH = 100;
    private final RestClient http;
    private final String model;
    private final AiCalls calls;
    private final AiCalls.Call call;

    OpenAiCompatibleEmbedder(
            String baseUrl, String apiKey, String model, String company, Duration timeout, AiCalls calls) {
        var factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(timeout);
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.http = RestClient.builder()
                .baseUrl(base)
                .requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + apiKey)
                .build();
        this.model = model;
        this.calls = calls;
        this.call = new AiCalls.Call("echo-grammar-embedding", company, model);
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        List<float[]> vectors = new ArrayList<>();
        for (int start = 0; start < texts.size(); start += MAX_BATCH)
            vectors.addAll(batch(texts.subList(start, Math.min(texts.size(), start + MAX_BATCH))));
        return vectors;
    }

    private List<float[]> batch(List<String> texts) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("input", texts);
        JsonNode reply = calls.call(
                call,
                () -> http.post()
                        .uri("/embeddings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .body(JsonNode.class));
        if (reply == null) throw new IllegalStateException("The embedding model gave no answer.");
        calls.tokens(call, reply.at("/usage/prompt_tokens").asLong(0), 0);
        return parse(reply, texts.size());
    }

    /** The vectors in input order; a missing, empty or uneven vector is an error, not something to repair. */
    static List<float[]> parse(JsonNode reply, int expected) {
        JsonNode data = reply.path("data");
        if (!data.isArray() || data.size() != expected)
            throw new IllegalStateException(
                    "The embedding model returned " + data.size() + " vectors for " + expected + " texts.");
        float[][] ordered = new float[expected][];
        int dimension = -1;
        for (int i = 0; i < data.size(); i++) {
            JsonNode item = data.get(i);
            int index = item.path("index").asInt(i);
            JsonNode values = item.path("embedding");
            if (index < 0 || index >= expected || !values.isArray() || values.isEmpty())
                throw new IllegalStateException("The embedding model returned an unreadable vector.");
            if (dimension < 0) dimension = values.size();
            if (values.size() != dimension)
                throw new IllegalStateException("The embedding model returned vectors of different sizes.");
            float[] vector = new float[dimension];
            for (int d = 0; d < dimension; d++)
                vector[d] = (float) values.get(d).asDouble();
            ordered[index] = vector;
        }
        for (float[] vector : ordered)
            if (vector == null) throw new IllegalStateException("The embedding model skipped a text.");
        return List.of(ordered);
    }
}
