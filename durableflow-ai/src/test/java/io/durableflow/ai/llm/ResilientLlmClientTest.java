package io.durableflow.ai.llm;

import io.durableflow.ai.config.AiProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResilientLlmClientTest {

    private static AiProperties props(int maxRetries, int maxInputTokens, int maxOutputTokens, int rateLimit) {
        return new AiProperties(
                "fake", "key", "fake-model", "", 1_000L, maxRetries, 5L,
                maxInputTokens, maxOutputTokens, rateLimit, "", 6379);
    }

    @Test
    void retriesOn429AndRecordsMetrics() {
        FakeLlmClient fake = new FakeLlmClient()
                .enqueueError(new LlmException(429, "too many requests"))
                .enqueueError(new LlmException(502, "bad gateway"))
                .enqueueResponse("{\"ok\":true}", 50, 20);

        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ResilientLlmClient client = new ResilientLlmClient(
                fake, props(2, 1_000, 500, 10), new InMemoryAiRateLimiter(10), registry);

        LlmResponse resp = client.complete("ns-1", LlmRequest.deterministic("sys", "hello", 800));
        assertThat(resp.content()).isEqualTo("{\"ok\":true}");
        // output tokens capped to maxOutputTokens=500
        assertThat(fake.recordedRequests().getFirst().maxOutputTokens()).isEqualTo(500);
        assertThat(registry.counter("durableflow.ai.requests", "provider", "fake", "outcome", "success").count())
                .isEqualTo(1.0);
        assertThat(registry.counter("durableflow.ai.tokens", "provider", "fake", "direction", "input").count())
                .isEqualTo(50.0);
    }

    @Test
    void enforcesUnconfigured503InputTokenLimitAndRateLimit() {
        FakeLlmClient fake = new FakeLlmClient();
        fake.setConfigured(false);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ResilientLlmClient unconfigured = new ResilientLlmClient(
                fake, props(0, 10, 100, 2), new InMemoryAiRateLimiter(2), registry);

        assertThatThrownBy(() -> unconfigured.complete("ns", LlmRequest.deterministic("s", "u", 50)))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).getStatusCode())
                .isEqualTo(503);

        fake.setConfigured(true);
        assertThatThrownBy(() -> unconfigured.complete("ns", LlmRequest.deterministic("s".repeat(100), "u", 50)))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).getStatusCode())
                .isEqualTo(400);

        fake.enqueueResponse("a").enqueueResponse("b").enqueueResponse("c");
        unconfigured.complete("ns", LlmRequest.deterministic("s", "u", 50));
        unconfigured.complete("ns", LlmRequest.deterministic("s", "u", 50));
        assertThatThrownBy(() -> unconfigured.complete("ns", LlmRequest.deterministic("s", "u", 50)))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).getStatusCode())
                .isEqualTo(429);
    }
}
