package io.durableflow.model.definition;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import io.durableflow.model.event.EventSerializer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowDefinitionTest {

    private final ObjectMapper objectMapper = EventSerializer.createDefaultObjectMapper();

    @Test
    void jsonRoundTripPreservesDefinition() throws Exception {
        WorkflowDefinition def = WorkflowDefinition.builder("order-fulfilment")
                .version(2)
                .activity("reserve", "reserve-stock")
                .activity("charge", "charge-payment", a -> a
                        .dependsOn("reserve")
                        .condition(new ActivityCondition("reserve", "reserved", ConditionOperator.EQUALS, TextNode.valueOf("true")))
                        .retryPolicy(RetryPolicy.builder().maxAttempts(3).build())
                        .timeouts(new TimeoutPolicy(15_000, 120_000)))
                .build();

        String json = objectMapper.writeValueAsString(def);
        WorkflowDefinition restored = objectMapper.readValue(json, WorkflowDefinition.class);

        assertThat(restored).isEqualTo(def);
        assertThat(restored.findActivity("charge")).isPresent();
        assertThat(restored.findActivity("missing")).isEmpty();
    }

    @Test
    void jsonRoundTripPreservesTimerSignalAndChildWorkflowFields() throws Exception {
        WorkflowDefinition def = WorkflowDefinition.builder("phase2")
                .activity("t", "TIMER", a -> a.delaySeconds(3))
                .activity("s", "SIGNAL", a -> a.dependsOn("t").waitForSignal("approved"))
                .activity("c", "CHILD_WORKFLOW", a -> a.dependsOn("s").childWorkflow("order-fulfilment", 1))
                .build();

        String json = objectMapper.writeValueAsString(def);
        WorkflowDefinition restored = objectMapper.readValue(json, WorkflowDefinition.class);

        assertThat(restored).isEqualTo(def);
        assertThat(restored.findActivity("t").orElseThrow().isTimerActivity()).isTrue();
        assertThat(restored.findActivity("s").orElseThrow().isSignalWaitActivity()).isTrue();
        assertThat(restored.findActivity("c").orElseThrow().isChildWorkflowActivity()).isTrue();
    }
}
