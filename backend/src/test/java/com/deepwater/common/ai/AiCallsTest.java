package com.deepwater.common.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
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
    void asksGeminiToThinkBrieflyAndLeavesOtherModelsAlone() {
        assertThat(calls.tune(body("gemini-4-hydrogen"))).containsEntry("reasoning_effort", "low");
        assertThat(calls.tune(body("llama-3.3-70b-versatile"))).doesNotContainKey("reasoning_effort");
    }

    @Test
    void blankEffortKeepsTheModelDefault() {
        var plain = new AiCalls(meters, Duration.ofMillis(1), " ");
        assertThat(plain.tune(body("gemini-3.8-flash"))).doesNotContainKey("reasoning_effort");
        assertThat(new AiCalls(meters, Duration.ofMillis(1), "Medium").geminiEffort())
                .isEqualTo("medium");
    }

    private static java.util.Map<String, Object> body(String model) {
        return new java.util.LinkedHashMap<>(java.util.Map.of("model", model));
    }

    private final List<String> asked = new CopyOnWriteArrayList<>();

    /** A fake provider: answers 503 "high demand" for every model in {@code busy}, else 200. */
    private String chat(AiCalls with, String model, List<String> busy) {
        return with.call(
                new AiCalls.Call("assistant", "Google", model),
                new java.util.LinkedHashMap<>(Map.of("model", model)),
                body -> {
                    String m = (String) body.get("model");
                    asked.add(m);
                    if (busy.contains(m))
                        throw HttpServerErrorException.create(
                                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                                "high demand",
                                null,
                                null,
                                null);
                    return m;
                });
    }

    @Test
    void aBusyGeminiModelHandsTheCallToTheNextPreferredModel() {
        var gemini = new AiCalls(meters, Duration.ofMillis(1), "low", "gemini-a,gemini-b,gemini-c");

        assertThat(chat(gemini, "gemini-a", List.of("gemini-a"))).isEqualTo("gemini-b");
        assertThat(asked).containsExactly("gemini-a", "gemini-a", "gemini-a", "gemini-b");
    }

    @Test
    void aBusyModelIsSkippedForAWhileThenTriedFirstAgain() {
        var gemini = new AiCalls(meters, Duration.ofMillis(1), "low", "gemini-a,gemini-b");
        Instant start = Instant.parse("2027-01-02T17:00:00Z");
        gemini.clock(Clock.fixed(start, ZoneOffset.UTC));
        chat(gemini, "gemini-a", List.of("gemini-a"));
        asked.clear();

        assertThat(chat(gemini, "gemini-a", List.of())).isEqualTo("gemini-b");
        gemini.clock(Clock.fixed(start.plus(AiCalls.BUSY_PAUSE).plusSeconds(1), ZoneOffset.UTC));
        assertThat(chat(gemini, "gemini-a", List.of())).isEqualTo("gemini-a");
    }

    @Test
    void whenEveryModelIsBusyTheLastErrorComesOut() {
        var gemini = new AiCalls(meters, Duration.ofMillis(1), "low", "gemini-a,gemini-b");

        assertThatThrownBy(() -> chat(gemini, "gemini-a", List.of("gemini-a", "gemini-b")))
                .isInstanceOf(HttpServerErrorException.ServiceUnavailable.class);
    }

    @Test
    void otherProvidersAndEmbeddingsHaveNoFallback() {
        var gemini = new AiCalls(meters, Duration.ofMillis(1), "low", "gemini-a,gemini-b");

        assertThat(gemini.order("llama-3.3-70b-versatile")).containsExactly("llama-3.3-70b-versatile");
        assertThat(gemini.order("gemini-embedding-001")).containsExactly("gemini-embedding-001");
        assertThat(gemini.order("gemini-x")).containsExactly("gemini-x", "gemini-a", "gemini-b");
    }

    @Test
    void aWrongRequestDoesNotTryAnotherModel() {
        var gemini = new AiCalls(meters, Duration.ofMillis(1), "low", "gemini-a,gemini-b");

        assertThatThrownBy(() -> gemini.call(
                        new AiCalls.Call("assistant", "Google", "gemini-a"),
                        new java.util.LinkedHashMap<>(Map.of("model", "gemini-a")),
                        body -> {
                            asked.add((String) body.get("model"));
                            throw HttpClientErrorException.create(
                                    org.springframework.http.HttpStatus.BAD_REQUEST, "bad", null, null, null);
                        }))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
        assertThat(asked).containsExactly("gemini-a");
    }
}
