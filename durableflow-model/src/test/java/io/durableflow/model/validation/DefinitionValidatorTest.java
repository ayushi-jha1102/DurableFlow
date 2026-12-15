package io.durableflow.model.validation;

import com.fasterxml.jackson.databind.node.TextNode;
import io.durableflow.model.definition.ActivityCondition;
import io.durableflow.model.definition.ConditionOperator;
import io.durableflow.model.definition.RetryPolicy;
import io.durableflow.model.definition.TimeoutPolicy;
import io.durableflow.model.definition.WorkflowDefinition;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DefinitionValidatorTest {

    private final DefinitionValidator validator = new DefinitionValidator();
    private static final Set<String> REGISTERED_TYPES = Set.of(
            "reserve-stock", "charge-payment", "ship-order", "notify-customer"
    );

    @Test
    void validDagPassesValidation() {
        WorkflowDefinition def = WorkflowDefinition.builder("order-fulfilment")
                .version(1)
                .activity("reserve", "reserve-stock")
                .activity("charge", "charge-payment", a -> a
                        .dependsOn("reserve")
                        .retryPolicy(RetryPolicy.builder()
                                .maxAttempts(3)
                                .initialIntervalMs(500)
                                .backoffCoefficient(2.0)
                                .maxIntervalMs(5000)
                                .jitter(0.2)
                                .build()))
                .activity("ship", "ship-order", a -> a
                        .dependsOn("charge")
                        .condition(new ActivityCondition("charge", "status", ConditionOperator.EQUALS, TextNode.valueOf("PAID")))
                        .timeouts(new TimeoutPolicy(10_000, 60_000)))
                .activity("notify", "notify-customer", a -> a.dependsOn("ship"))
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
    }

    @Test
    void detectsCycleInGraph() {
        WorkflowDefinition def = WorkflowDefinition.builder("cyclic")
                .activity("a", "reserve-stock", a -> a.dependsOn("c"))
                .activity("b", "charge-payment", a -> a.dependsOn("a"))
                .activity("c", "ship-order", a -> a.dependsOn("b"))
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(err -> err.contains("cycle"));
    }

    @Test
    void detectsMissingDependency() {
        WorkflowDefinition def = WorkflowDefinition.builder("missing-dep")
                .activity("a", "reserve-stock", a -> a.dependsOn("non-existent"))
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(err -> err.contains("unknown activity 'non-existent'"));
    }

    @Test
    void detectsDuplicateIds() {
        WorkflowDefinition def = WorkflowDefinition.builder("dup-ids")
                .activity("step1", "reserve-stock")
                .activity("step1", "charge-payment")
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(err -> err.contains("Duplicate activity id: 'step1'"));
    }

    @Test
    void detectsUnregisteredActivityType() {
        WorkflowDefinition def = WorkflowDefinition.builder("unknown-type")
                .activity("step1", "unknown-worker-type")
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(err -> err.contains("unregistered type 'unknown-worker-type'"));
    }

    @Test
    void collectsAllErrorsInsteadOfFailingFast() {
        WorkflowDefinition def = WorkflowDefinition.builder(" ")
                .version(-1)
                .activity("a", "unknown-type", a -> a
                        .dependsOn("a", "missing")
                        .condition(new ActivityCondition("missing-cond", "", null, null))
                        .retryPolicy(new RetryPolicy(0, -5, 0.5, 1, 1.5))
                        .timeouts(new TimeoutPolicy(0, 100)))
                .activity("a", "reserve-stock")
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors().size()).isGreaterThanOrEqualTo(8);
    }

    @Test
    void rejectsNullOrEmptyWorkflow() {
        assertThat(validator.validate(null, REGISTERED_TYPES).valid()).isFalse();

        WorkflowDefinition empty = WorkflowDefinition.builder("empty").build();
        ValidationResult emptyResult = validator.validate(empty, REGISTERED_TYPES);
        assertThat(emptyResult.valid()).isFalse();
        assertThat(emptyResult.errors()).anyMatch(e -> e.contains("at least one activity"));
    }

    @Test
    void validatesTimerSignalAndChildWorkflowWithoutWorkerRegistration() {
        WorkflowDefinition def = WorkflowDefinition.builder("approval-flow")
                .activity("wait-timer", "TIMER", a -> a.delaySeconds(5))
                .activity("wait-signal", "SIGNAL", a -> a.dependsOn("wait-timer").waitForSignal("approved"))
                .activity("run-child", "CHILD_WORKFLOW", a -> a.dependsOn("wait-signal").childWorkflow("order-fulfilment", 1))
                .build();

        ValidationResult result = validator.validate(def, Set.of());
        assertThat(result.valid()).isTrue();
    }

    @Test
    void rejectsInvalidTimerAndChildWorkflowFields() {
        WorkflowDefinition def = WorkflowDefinition.builder("bad-phase2")
                .activity("bad-timer", "TIMER", a -> a.delaySeconds(-1))
                .activity("bad-child", "CHILD_WORKFLOW", a -> a.childWorkflow("", 0))
                .build();

        ValidationResult result = validator.validate(def, Set.of());
        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).hasSizeGreaterThanOrEqualTo(3);
    }
}
