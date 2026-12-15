package io.durableflow.model;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DefinitionValidatorTest {

    private final DefinitionValidator validator = new DefinitionValidator();
    private static final Set<String> REGISTERED_TYPES = Set.of("reserve-stock", "charge-payment", "ship-order", "notify");

    @Test
    void validDagPasses() {
        WorkflowDefinition def = WorkflowDefinition.builder("order-fulfilment")
                .activity("reserve", "reserve-stock")
                .activity("charge", "charge-payment", b -> b
                        .dependsOn("reserve")
                        .retryPolicy(RetryPolicy.defaultPolicy())
                        .timeouts(TimeoutPolicy.defaultPolicy()))
                .activity("ship", "ship-order", b -> b
                        .dependsOn("charge")
                        .condition(Condition.equals("charge", "status", "APPROVED")))
                .activity("notify", "notify", b -> b.dependsOn("ship"))
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
    }

    @Test
    void detectsCycleWithKahn() {
        WorkflowDefinition def = WorkflowDefinition.builder("cyclic")
                .activity("a", "reserve-stock", b -> b.dependsOn("c"))
                .activity("b", "charge-payment", b -> b.dependsOn("a"))
                .activity("c", "ship-order", b -> b.dependsOn("b"))
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("cycle"));
    }

    @Test
    void detectsSelfDependency() {
        WorkflowDefinition def = WorkflowDefinition.builder("self-dep")
                .activity("a", "reserve-stock", b -> b.dependsOn("a"))
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("depend on itself"));
    }

    @Test
    void detectsMissingDependency() {
        WorkflowDefinition def = WorkflowDefinition.builder("missing-dep")
                .activity("a", "reserve-stock", b -> b.dependsOn("non-existent"))
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("unknown activity 'non-existent'"));
    }

    @Test
    void detectsDuplicateIds() {
        WorkflowDefinition def = WorkflowDefinition.builder("dup-ids")
                .activity("a", "reserve-stock")
                .activity("a", "charge-payment")
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("Duplicate activity id: 'a'"));
    }

    @Test
    void detectsUnknownType() {
        WorkflowDefinition def = WorkflowDefinition.builder("unknown-type")
                .activity("a", "unregistered-type")
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("unregistered type 'unregistered-type'"));
    }

    @Test
    void collectsAllErrorsInSinglePass() {
        WorkflowDefinition def = WorkflowDefinition.builder("")
                .activity("a", "unknown-1", b -> b
                        .dependsOn("missing")
                        .retryPolicy(new RetryPolicy(0, -5, 0.5, 10, 2.0))
                        .timeouts(new TimeoutPolicy(0, -1))
                        .condition(Condition.equals("missing-cond", "", "x")))
                .activity("a", "unknown-2")
                .build();

        ValidationResult result = validator.validate(def, REGISTERED_TYPES);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors().size()).isGreaterThanOrEqualTo(8);
    }
}
