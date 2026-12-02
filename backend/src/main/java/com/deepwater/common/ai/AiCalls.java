package com.deepwater.common.ai;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
 */
@Component
public class AiCalls {
    private static final Logger log = LoggerFactory.getLogger(AiCalls.class);
    private final MeterRegistry meters;
    private final RetryTemplate retry;

    @Autowired
    public AiCalls(MeterRegistry meters) {
        this(meters, Duration.ofSeconds(1));
    }

    AiCalls(MeterRegistry meters, Duration firstDelay) {
        this.meters = meters;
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
        return new AiCalls(new SimpleMeterRegistry());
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
        String[] tags() {
            return new String[] {"feature", feature, "provider", provider.toLowerCase(), "model", model};
        }
    }
}
