package com.deepwater.common.ai;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

/**
 * The one way Deepwater calls a hosted AI model over HTTP: a bounded retry for failures that are worth retrying,
 * a timer per call and token counters, all tagged by feature, provider and model.
 * <p>
 * Retried (at most twice, after about 1 s and 2 s): 429 rate limit, 502/503/504 and a refused or reset connection.
 * Not retried: other 4xx (our request is wrong; retrying cannot help), and a read timeout (the model may still be
 * working, and waiting the whole timeout again would leave the person staring at a spinner).
 * <p>
 * Metrics (on {@code /actuator/metrics} when exposed): {@code deepwater.ai.calls} (timer, tag {@code outcome}) and
 * {@code deepwater.ai.tokens} (counter, tag {@code kind=input|output}). They make the free-tier quota and cost visible.
 * <p>
 * Gemini thinking: Google's newer models think at "high" effort unless told otherwise, which took 15 s to over
 * 2 minutes per call on the live backend and made Deepwater's own timeouts fire. {@link #tune} asks Gemini for
 * {@code reasoning_effort=low} (GEMINI_REASONING_EFFORT; blank leaves the model's own default).
 * <p>
 * Busy Gemini model: Google answers 503 "This model is currently experiencing high demand" (or 429) for minutes at a
 * time on the free tier, which made Ask AI fail on 2 January 2027. {@link #call(Call, Map, Function)} then asks the
 * next model of {@code deepwater.ai.gemini.preferred} and keeps using it for {@link #BUSY_PAUSE}, so one busy model no
 * longer stops Deepwater's AI features.
 */
@Component
public class AiCalls {
    private static final Logger log = LoggerFactory.getLogger(AiCalls.class);
    static final String DEFAULT_GEMINI_EFFORT = "low";
    /** How long a model that answered "busy" is skipped before Deepwater tries it first again. */
    static final Duration BUSY_PAUSE = Duration.ofMinutes(3);

    private final MeterRegistry meters;
    private final RetryTemplate retry;
    private final String geminiEffort;
    private final List<String> geminiModels;
    private final Map<String, Instant> busyUntil = new ConcurrentHashMap<>();
    private Clock clock = Clock.systemUTC();

    @Autowired
    public AiCalls(
            MeterRegistry meters,
            @Value("${deepwater.ai.gemini.reasoning-effort:low}") String geminiEffort,
            @Value("${deepwater.ai.gemini.preferred:" + GeminiModels.DEFAULT_PREFERRED + "}") String geminiModels) {
        this(meters, Duration.ofSeconds(1), geminiEffort, geminiModels);
    }

    AiCalls(MeterRegistry meters, Duration firstDelay) {
        this(meters, firstDelay, DEFAULT_GEMINI_EFFORT);
    }

    AiCalls(MeterRegistry meters, Duration firstDelay, String geminiEffort) {
        this(meters, firstDelay, geminiEffort, GeminiModels.DEFAULT_PREFERRED);
    }

    AiCalls(MeterRegistry meters, Duration firstDelay, String geminiEffort, String geminiModels) {
        this.meters = meters;
        this.geminiEffort = geminiEffort == null ? "" : geminiEffort.strip().toLowerCase();
        this.geminiModels = geminiModels == null
                ? List.of()
                : Arrays.stream(geminiModels.split(","))
                        .map(String::strip)
                        .filter(m -> !m.isEmpty())
                        .toList();
        this.retry = new RetryTemplate(RetryPolicy.builder()
                .maxRetries(2)
                .delay(firstDelay)
                .multiplier(2)
                .jitter(firstDelay.dividedBy(4))
                .maxDelay(Duration.ofSeconds(8))
                .predicate(AiCalls::worthRetrying)
                .build());
    }

    /** For code built outside Spring (tests, tools): same retry, metrics kept in memory only. */
    public static AiCalls standalone() {
        return new AiCalls(new SimpleMeterRegistry(), DEFAULT_GEMINI_EFFORT, GeminiModels.DEFAULT_PREFERRED);
    }

    void clock(Clock clock) {
        this.clock = clock;
    }

    /**
     * Adds provider-specific settings to an OpenAI-style chat request. For a Gemini model ({@code gemini-...}) that
     * is the thinking effort, so a reply comes in seconds instead of minutes. Other models' requests are left as
     * they are.
     */
    public Map<String, Object> tune(Map<String, Object> body) {
        if (!geminiEffort.isEmpty() && body.get("model") instanceof String model && isGemini(model)) {
            body.put("reasoning_effort", geminiEffort);
        }
        return body;
    }

    /** True for Google's Gemini chat models as their own API names them. */
    static boolean isGemini(String model) {
        return model.strip().toLowerCase().startsWith("gemini-");
    }

    String geminiEffort() {
        return geminiEffort;
    }

    /** Runs one model call with retry and timing. The call's own exception comes out when every attempt failed. */
    public <T> T call(Call call, Supplier<T> request) {
        Timer.Sample sample = Timer.start(meters);
        String outcome = "error";
        try {
            T result = retry.invoke(request);
            outcome = "ok";
            return result;
        } catch (HttpClientErrorException.TooManyRequests ex) {
            outcome = "rate-limited";
            log.warn("AI call rate-limited after retries: {} {} {}", call.feature(), call.provider(), call.model());
            throw ex;
        } finally {
            sample.stop(Timer.builder("deepwater.ai.calls")
                    .tags(call.tags())
                    .tag("outcome", outcome)
                    .register(meters));
        }
    }

    /**
     * Runs one chat call whose request {@code body} names its {@code model}. When that model stays busy after the
     * retries (429, 502, 503, 504), the same request goes to the next Gemini chat model in the preferred list, and the
     * busy model is skipped for {@link #BUSY_PAUSE}. Non-Gemini models, and any other failure, behave exactly like
     * {@link #call(Call, Supplier)}. {@code send} gets a copy of the body with the model to use.
     */
    public <T> T call(Call call, Map<String, Object> body, Function<Map<String, Object>, T> send) {
        String configured = body.get("model") instanceof String m ? m : call.model();
        List<String> order = order(configured);
        RuntimeException last = null;
        for (String model : order) {
            Map<String, Object> attempt = new LinkedHashMap<>(body);
            attempt.put("model", model);
            try {
                T result = call(call.withModel(model), () -> send.apply(attempt));
                if (!model.equals(configured) && log.isInfoEnabled())
                    log.info(
                            "AI call for {} answered by fallback model {} ({} was busy)",
                            call.feature(),
                            model,
                            configured);
                return result;
            } catch (RuntimeException ex) {
                if (!busy(ex)) throw ex;
                busyUntil.put(model, clock.instant().plus(BUSY_PAUSE));
                log.warn("AI model {} is busy for {} ({}); trying the next one", model, call.feature(), ex.toString());
                last = ex;
            }
        }
        throw last;
    }

    /** The configured model first, then the other preferred Gemini chat models; busy ones move to the end. */
    List<String> order(String configured) {
        List<String> all = new ArrayList<>();
        all.add(configured);
        if (isGemini(configured) && !configured.contains("embed"))
            geminiModels.stream().filter(m -> !m.equals(configured)).forEach(all::add);
        Instant now = clock.instant();
        List<String> ready = new ArrayList<>();
        List<String> resting = new ArrayList<>();
        for (String model : all) {
            Instant until = busyUntil.get(model);
            (until != null && until.isAfter(now) ? resting : ready).add(model);
        }
        ready.addAll(resting);
        return ready;
    }

    /** The provider said the model is overloaded or out of quota, so another model may well answer. */
    static boolean busy(Throwable ex) {
        if (ex instanceof HttpClientErrorException.TooManyRequests) return true;
        if (ex instanceof HttpServerErrorException server) {
            int status = server.getStatusCode().value();
            return status == 502 || status == 503 || status == 504;
        }
        return false;
    }

    /** Counts the tokens the provider reported for one call. Zero or negative values are ignored. */
    public void tokens(Call call, long input, long output) {
        if (input > 0) counter(call, "input").increment(input);
        if (output > 0) counter(call, "output").increment(output);
    }

    private Counter counter(Call call, String kind) {
        return Counter.builder("deepwater.ai.tokens")
                .tags(call.tags())
                .tag("kind", kind)
                .register(meters);
    }

    static boolean worthRetrying(Throwable ex) {
        if (ex instanceof HttpClientErrorException.TooManyRequests) return true;
        if (ex instanceof HttpServerErrorException server) {
            int status = server.getStatusCode().value();
            return status == 502 || status == 503 || status == 504;
        }
        if (ex instanceof ResourceAccessException access) {
            Throwable cause = access.getCause();
            return !(cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException);
        }
        return false;
    }

    /** What is being called: the Deepwater feature (assistant, writing-check, ...), the company and the model. */
    public record Call(String feature, String provider, String model) {
        Call withModel(String other) {
            return other.equals(model) ? this : new Call(feature, provider, other);
        }

        String[] tags() {
            return new String[] {"feature", feature, "provider", provider.toLowerCase(), "model", model};
        }
    }
}
