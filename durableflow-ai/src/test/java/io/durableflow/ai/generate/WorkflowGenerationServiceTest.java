package io.durableflow.ai.generate;

import io.durableflow.ai.llm.FakeLlmClient;
import io.durableflow.ai.validation.WorkflowJsonValidator;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowGenerationServiceTest {

    private static final Set<String> TYPES = Set.of("reserve-stock", "charge-payment");

    @Test
    void returnsValidOnFirstAttemptWhenLlmProducesValidWorkflow() {
        String validJson = """
                {
                  "name": "order-flow",
                  "version": 1,
                  "activities": [
                    {"id": "reserve", "type": "reserve-stock"},
                    {"id": "charge", "type": "charge-payment", "dependsOn": ["reserve"]}
                  ]
                }
                """;
        FakeLlmClient fake = new FakeLlmClient().enqueueResponse(validJson);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        WorkflowGenerationService service = new WorkflowGenerationService(
                fake, new WorkflowJsonValidator(), registry);

        GenerationResult result = service.generate("default", "Reserve stock then charge payment", TYPES);

        assertThat(result.status()).isEqualTo(GenerationStatus.VALID);
        assertThat(result.attempts()).isEqualTo(1);
        assertThat(result.promptVersion()).isEqualTo(WorkflowGenerationService.PROMPT_VERSION);
        assertThat(result.definition()).isNotNull();
        assertThat(result.definition().name()).isEqualTo("order-flow");
        assertThat(fake.recordedRequests().getFirst().userPrompt())
                .contains("<<<USER_DESCRIPTION>>>")
                .contains("<<<END_USER_DESCRIPTION>>>");
        assertThat(registry.counter("durableflow.ai.repairs").count()).isZero();
    }

    @Test
    void repairsOnceAndReturnsRepairedWhenSecondAttemptIsValid() {
        String invalidCycle = """
                {
                  "name": "order-flow",
                  "activities": [
                    {"id": "a", "type": "reserve-stock", "dependsOn": ["b"]},
                    {"id": "b", "type": "charge-payment", "dependsOn": ["a"]}
                  ]
                }
                """;
        String fixedJson = """
                {
                  "name": "order-flow",
                  "activities": [
                    {"id": "a", "type": "reserve-stock"},
                    {"id": "b", "type": "charge-payment", "dependsOn": ["a"]}
                  ]
                }
                """;
        FakeLlmClient fake = new FakeLlmClient()
                .enqueueResponse(invalidCycle)
                .enqueueResponse(fixedJson);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        WorkflowGenerationService service = new WorkflowGenerationService(
                fake, new WorkflowJsonValidator(), registry);

        GenerationResult result = service.generate("default", "Reserve then charge", TYPES);

        assertThat(result.status()).isEqualTo(GenerationStatus.REPAIRED);
        assertThat(result.attempts()).isEqualTo(2);
        assertThat(result.definition()).isNotNull();
        assertThat(fake.recordedRequests()).hasSize(2);
        assertThat(registry.counter("durableflow.ai.repairs").count()).isEqualTo(1.0);
    }

    @Test
    void returnsInvalidAfterAtMostOneRepairAttempt() {
        FakeLlmClient fake = new FakeLlmClient()
                .enqueueResponse("not json")
                .enqueueResponse("{\"name\":\"bad\"}")
                .enqueueResponse("{\"name\":\"should-never-be-called\"}");
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        WorkflowGenerationService service = new WorkflowGenerationService(
                fake, new WorkflowJsonValidator(), registry);

        GenerationResult result = service.generate("default", "Broken prompt", TYPES);

        assertThat(result.status()).isEqualTo(GenerationStatus.INVALID);
        assertThat(result.attempts()).isEqualTo(2);
        assertThat(result.definition()).isNull();
        assertThat(result.errors()).isNotEmpty();
        assertThat(fake.recordedRequests()).hasSize(2);
        assertThat(registry.counter("durableflow.ai.repairs").count()).isEqualTo(1.0);
    }
}
