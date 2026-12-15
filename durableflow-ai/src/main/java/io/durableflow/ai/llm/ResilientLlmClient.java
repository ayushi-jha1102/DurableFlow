package io.durableflow.ai.llm;

import io.durableflow.ai.config.AiProperties;
import io.durableflow.engine.tracing.DurableFlowTracing;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.api.trace.SpanKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Resilient decorator around {@link LlmClient} enforcing configuration checks (503),
 * input/output token limits, rate limiting, bounded retries on 429/5xx,
 * Resilience4j circuit breaking, and Micrometer metrics without logging secrets or prompts.
 */
public final class ResilientLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(ResilientLlmClient.class);

    private final LlmClient delegate;
    private final AiProperties properties;
    private final AiRateLimiter rateLimiter;
    private final MeterRegistry meterRegistry;
    private final CircuitBreaker circuitBreaker;

    public ResilientLlmClient(
            LlmClient delegate,
            AiProperties properties,
            AiRateLimiter rateLimiter,
            MeterRegistry meterRegistry
    ) {
        this.delegate = Objects.requireNonNull(delegate);
        this.properties = Objects.requireNonNull(properties);
        this.rateLimiter = Objects.requireNonNull(rateLimiter);
        this.meterRegistry = Objects.requireNonNull(meterRegistry);
        this.circuitBreaker = CircuitBreaker.of("durableflow-ai", CircuitBreakerConfig.custom()
                .failureRateThreshold(50.0f)
                .slidingWindowSize(10)
                .waitDurationInOpenState(Duration.ofSeconds(15))
                .permittedNumberOfCallsInHalfOpenState(2)
                .build());
    }

    @Override
    public boolean isConfigured() {
        return delegate.isConfigured();
    }

    @Override
    public String providerName() {
        return delegate.providerName();
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        return complete("default", request);
    }

    /**
     * Executes a completion scoped to {@code namespace} for rate limiting.
     */
    public LlmResponse complete(String namespace, LlmRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        if (!delegate.isConfigured()) {
            recordRequest("unconfigured");
            throw new LlmException(503, "AI provider '" + providerName() + "' is not configured", false, null);
        }

        int approxInputTokens = estimateTokens(request.systemPrompt()) + estimateTokens(request.userPrompt());
        if (approxInputTokens > properties.maxInputTokens()) {
            recordRequest("rejected_input_limit");
            throw new LlmException(400, "Prompt exceeds maxInputTokens (" + properties.maxInputTokens() + ")",
                    false, null);
        }

        int cappedOutput = Math.min(request.maxOutputTokens(), properties.maxOutputTokens());
        LlmRequest boundedRequest = cappedOutput == request.maxOutputTokens()
                ? request
                : new LlmRequest(request.systemPrompt(), request.userPrompt(), cappedOutput, request.temperature());

        rateLimiter.acquire(namespace);

        long startNanos = System.nanoTime();
        try {
            LlmResponse response = DurableFlowTracing.inSpan(
                    "io.durableflow.ai",
                    "durableflow.ai.llm_call",
                    SpanKind.CLIENT,
                    Map.of("ai.provider", providerName(), "durableflow.namespace", namespace),
                    () -> circuitBreaker.executeSupplier(() -> executeWithRetries(boundedRequest)));
            long elapsedNanos = System.nanoTime() - startNanos;
            recordSuccess(response, elapsedNanos);
            return response;
        } catch (CallNotPermittedException e) {
            recordRequest("circuit_open");
            throw new LlmException(503, "AI circuit breaker is open", false, e);
        } catch (LlmException e) {
            recordRequest("error_" + e.getStatusCode());
            throw e;
        }
    }

    private LlmResponse executeWithRetries(LlmRequest request) {
        int maxAttempts = 1 + properties.maxRetries();
        LlmException lastError = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return delegate.complete(request);
            } catch (LlmException e) {
                lastError = e;
                if (!e.isRetryable() || attempt == maxAttempts) {
                    throw e;
                }
                long delayMs = properties.initialBackoffMs() * (1L << (attempt - 1));
                log.warn("LLM provider '{}' transient failure (status={}), retrying attempt {}/{}",
                        providerName(), e.getStatusCode(), attempt + 1, maxAttempts);
                sleepQuietly(delayMs);
            }
        }
        throw lastError;
    }

    private void recordSuccess(LlmResponse response, long elapsedNanos) {
        recordRequest("success");
        Timer.builder("durableflow.ai.latency")
                .tag("provider", providerName())
                .register(meterRegistry)
                .record(elapsedNanos, TimeUnit.NANOSECONDS);
        meterRegistry.counter("durableflow.ai.tokens", "provider", providerName(), "direction", "input")
                .increment(response.inputTokens());
        meterRegistry.counter("durableflow.ai.tokens", "provider", providerName(), "direction", "output")
                .increment(response.outputTokens());
    }

    private void recordRequest(String outcome) {
        meterRegistry.counter("durableflow.ai.requests", "provider", providerName(), "outcome", outcome)
                .increment();
    }

    static int estimateTokens(String text) {
        return text == null ? 0 : Math.max(1, text.length() / 4);
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
