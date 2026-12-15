package io.durableflow.ai.analyze;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.ai.llm.FakeLlmClient;
import io.durableflow.ai.redact.Redactor;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityFailed;
import io.durableflow.model.event.EventSerializer;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.model.event.WorkflowStarted;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class FailureAnalysisServiceTest {

    private final ObjectMapper mapper = EventSerializer.createDefaultObjectMapper();

    @Test
    void redactsDropsHallucinatedEvidenceCachesAndRefreshes() {
        WorkflowDefinition def = WorkflowDefinition.builder("pay-wf")
                .activity("charge", "charge-payment")
                .build();
        UUID execId = UUID.randomUUID();
        Instant now = Instant.now();

        List<StoredEvent> events = List.of(
                new StoredEvent(execId, 1L, now, WorkflowStarted.TYPE,
                        new WorkflowStarted(mapper.createObjectNode().put("email", "alice@example.com"))),
                new StoredEvent(execId, 2L, now, ActivityFailed.TYPE,
                        new ActivityFailed("charge", 1, "Gateway timeout with Bearer secret-token-12345", false))
        );

        String llmJson = """
                {
                  "rootCause": "Payment gateway timed out",
                  "category": "DOWNSTREAM_TIMEOUT",
                  "evidence": [
                    { "eventSequence": 2, "quote": "Gateway timeout" },
                    { "eventSequence": 999, "quote": "Hallucinated event" }
                  ],
                  "suggestedFix": "Increase timeout and retry",
                  "confidence": "HIGH"
                }
                """;
        FakeLlmClient fake = new FakeLlmClient()
                .enqueueResponse(llmJson, 120, 40)
                .enqueueResponse(llmJson, 120, 40);

        FailureAnalysisService service = new FailureAnalysisService(
                fake, new Redactor(), new InMemoryFailureAnalysisCache(), mapper);

        FailureAnalysisResult first = service.analyze("default", execId, def, events, false);
        assertThat(first.category()).isEqualTo(FailureCategory.DOWNSTREAM_TIMEOUT);
        assertThat(first.confidence()).isEqualTo(ConfidenceLevel.HIGH);
        assertThat(first.evidence()).containsExactly(new EvidenceItem(2L, "Gateway timeout"));
        assertThat(first.droppedInvalidEvidenceCount()).isEqualTo(1);
        assertThat(first.redactionApplied()).isTrue();
        assertThat(first.cached()).isFalse();
        assertThat(fake.recordedRequests().getFirst().userPrompt())
                .doesNotContain("alice@example.com")
                .doesNotContain("secret-token-12345");

        // Second call without refresh hits cache
        FailureAnalysisResult cached = service.analyze("default", execId, def, events, false);
        assertThat(cached.cached()).isTrue();
        assertThat(fake.recordedRequests()).hasSize(1);

        // Refresh bypasses cache
        FailureAnalysisResult refreshed = service.analyze("default", execId, def, events, true);
        assertThat(refreshed.cached()).isFalse();
        assertThat(fake.recordedRequests()).hasSize(2);
    }
}
