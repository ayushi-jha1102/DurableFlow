package io.durableflow.ai.validation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import io.durableflow.model.definition.ActivityCondition;
import io.durableflow.model.definition.ConditionOperator;
import io.durableflow.model.definition.RetryPolicy;
import io.durableflow.model.definition.TimeoutPolicy;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.EventSerializer;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowSchemaAlignmentTest {

    private final ObjectMapper mapper = EventSerializer.createDefaultObjectMapper();
    private final WorkflowJsonValidator validator = new WorkflowJsonValidator(mapper);
    private static final Set<String> TYPES = Set.of("reserve-stock", "charge-payment", "ship-order");

    @Test
    void modelDefinitionsAlignWithJsonSchema() throws Exception {
        WorkflowDefinition def = WorkflowDefinition.builder("aligned-wf")
                .version(1)
                .activity("s1", "reserve-stock", a -> a
                        .retryPolicy(RetryPolicy.builder().maxAttempts(3).build())
                        .timeouts(new TimeoutPolicy(10_000L, 60_000L)))
                .activity("s2", "charge-payment", a -> a
                        .dependsOn("s1")
                        .condition(new ActivityCondition("s1", "ok", ConditionOperator.EQUALS, BooleanNode.TRUE)))
                .activity("t1", "TIMER", a -> a.dependsOn("s2").delaySeconds(5))
                .activity("sig1", "SIGNAL", a -> a.dependsOn("t1").waitForSignal("approved"))
                .activity("sub1", "CHILD_WORKFLOW", a -> a.dependsOn("sig1").childWorkflow("sub", 1))
                .build();

        String json = mapper.writeValueAsString(def);
        WorkflowValidationOutcome outcome = validator.validate("```json\n" + json + "\n```", TYPES);

        assertThat(outcome.valid()).isTrue();
        assertThat(outcome.definition()).isEqualTo(def);
    }

    @Test
    void rejectsSchemaViolationsAndSemanticCycles() {
        WorkflowValidationOutcome missingActivities = validator.validate("{\"name\":\"empty\"}", TYPES);
        assertThat(missingActivities.valid()).isFalse();
        assertThat(missingActivities.errors()).isNotEmpty();

        String cyclicJson = """
                {
                  "name": "cycle-wf",
                  "activities": [
                    {"id": "a", "type": "reserve-stock", "dependsOn": ["b"]},
                    {"id": "b", "type": "charge-payment", "dependsOn": ["a"]}
                  ]
                }
                """;
        WorkflowValidationOutcome cyclic = validator.validate(cyclicJson, TYPES);
        assertThat(cyclic.valid()).isFalse();
        assertThat(cyclic.errors()).anyMatch(e -> e.contains("cycle"));
    }
}
