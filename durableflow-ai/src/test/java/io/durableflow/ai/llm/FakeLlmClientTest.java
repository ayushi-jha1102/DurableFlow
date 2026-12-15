package io.durableflow.ai.llm;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FakeLlmClientTest {

    @Test
    void returnsScriptedResponsesAndRecordsRequests() {
        FakeLlmClient client = new FakeLlmClient()
                .enqueueResponse("{\"ok\":true}", 42, 12)
                .enqueueError(new LlmException(429, "rate limited"));

        LlmRequest req1 = LlmRequest.deterministic("sys", "user-1", 512);
        LlmResponse resp1 = client.complete(req1);

        assertThat(resp1.content()).isEqualTo("{\"ok\":true}");
        assertThat(resp1.inputTokens()).isEqualTo(42);
        assertThat(resp1.outputTokens()).isEqualTo(12);
        assertThat(client.recordedRequests()).containsExactly(req1);

        LlmRequest req2 = LlmRequest.deterministic("sys", "user-2", 512);
        assertThatThrownBy(() -> client.complete(req2))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).getStatusCode())
                .isEqualTo(429);
    }

    @Test
    void throws503WhenUnconfigured() {
        FakeLlmClient client = new FakeLlmClient();
        client.setConfigured(false);

        assertThat(client.isConfigured()).isFalse();
        assertThatThrownBy(() -> client.complete(LlmRequest.deterministic("s", "u", 100)))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).getStatusCode())
                .isEqualTo(503);
    }
}
