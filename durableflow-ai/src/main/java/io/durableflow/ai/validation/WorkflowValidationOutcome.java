package io.durableflow.ai.validation;

import io.durableflow.model.definition.WorkflowDefinition;

import java.util.List;

/**
 * Combined outcome of JSON extraction, JSON Schema validation, and {@code DefinitionValidator} checks.
 */
public record WorkflowValidationOutcome(
        boolean valid,
        WorkflowDefinition definition,
        String extractedJson,
        List<String> errors
) {
    public WorkflowValidationOutcome {
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    public static WorkflowValidationOutcome ok(WorkflowDefinition definition, String extractedJson) {
        return new WorkflowValidationOutcome(true, definition, extractedJson, List.of());
    }

    public static WorkflowValidationOutcome failed(String extractedJson, List<String> errors) {
        return new WorkflowValidationOutcome(false, null, extractedJson, errors);
    }
}
