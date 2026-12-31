package com.deepwater.common.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Retry only what retrying can fix, give up after three attempts, and count calls and tokens. */
class AiCallsTest {
    private static final AiCalls.Call CALL = new AiCalls.Call("assistant", "Google", "gemini-test");
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final AiCalls calls = new AiCalls(meters, Duration.ofMillis(1));
    private final Deque<Integer> statuses = new ArrayDeque<>();
    private final AtomicInteger hits = new AtomicInteger();
    private HttpServer server;
    private RestClient http;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/model", exchange -> {
            hits.incrementAndGet();
            int status = statuses.isEmpty() ? 200 : statuses.removeFirst();
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        http = RestClient.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String callModel() {
        return calls.call(CALL, () -> http.get().uri("/model").retrieve().body(String.class));
    }

    @Test
    void aBriefOutageIsRetriedAndTheCallSucceeds() {
        statuses.add(503);
        statuses.add(429);

        assertThat(callModel()).contains("ok");
        assertThat(hits).hasValue(3);
        assertThat(meters.get("deepwater.ai.calls").tag("outcome", "ok").timer().count())
                .isEqualTo(1);
    }

    @Test
    void aWrongRequestIsNotRetried() {
        statuses.add(400);

        assertThatThrownBy(this::callModel).isInstanceOf(HttpClientErrorException.BadRequest.class);
        assertThat(hits).hasValue(1);
        assertThat(meters.get("deepwater.ai.calls")
                        .tag("outcome", "error")
                        .timer()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aLastingRateLimitGivesUpAfterThreeAttemptsWithTheOriginalError() {
        for (int i = 0; i < 5; i++) statuses.add(429);

        assertThatThrownBy(this::callModel).isInstanceOf(HttpClientErrorException.TooManyRequests.class);
        assertThat(hits).hasValue(3);
        assertThat(meters.get("deepwater.ai.calls")
                        .tag("outcome", "rate-limited")
                        .timer()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void tokensAreCountedByKindFeatureAndModel() {
        calls.tokens(CALL, 1200, 80);
        calls.tokens(CALL, 300, 0);

        assertThat(meters.get("deepwater.ai.tokens")
                        .tag("kind", "input")
                        .tag("feature", "assistant")
                        .tag("provider", "google")
                        .tag("model", "gemini-test")
                        .counter()
                        .count())
                .isEqualTo(1500);
        assertThat(meters.get("deepwater.ai.tokens")
                        .tag("kind", "output")
                        .counter()
                        .count())
                .isEqualTo(80);
    }

    @Test
    void asksGeminiToThinkBrieflyAndLeavesOtherProvidersAlone() {
        assertThat(AiCalls.isGemini("https://generativelanguage.googleapis.com/v1beta/openai"))
                .isTrue();
        assertThat(AiCalls.isGemini("https://api.groq.com/openai/v1")).isFalse();

        var gemini = calls.tune(new java.util.LinkedHashMap<>(java.util.Map.of("model", "m")), true);
        assertThat(gemini).containsEntry("reasoning_effort", "low");

        var other = calls.tune(new java.util.LinkedHashMap<>(java.util.Map.of("model", "m")), false);
        assertThat(other).doesNotContainKey("reasoning_effort");
    }

    @Test
    void blankEffortKeepsTheModelDefault() {
        var plain = new AiCalls(meters, Duration.ofMillis(1), " ");
        var body = plain.tune(new java.util.LinkedHashMap<>(java.util.Map.of("model", "m")), true);
        assertThat(body).doesNotContainKey("reasoning_effort");
        assertThat(new AiCalls(meters, Duration.ofMillis(1), "Medium").geminiEffort())
                .isEqualTo("medium");
    }
}
