package io.durableflow.ai.validation;

import io.durableflow.model.definition.WorkflowDefinition;

import java.util.ArrayList;
import java.util.List;

/**
 * Combined outcome of JSON extraction, JSON Schema validation, and {@code DefinitionValidator} checks.
 */
public record WorkflowValidationOutcome(
        boolean valid,
        WorkflowDefinition definition,
        String extractedJson,
        List<String> schemaErrors,
        List<String> semanticErrors,
        List<String> errors
) {
    public WorkflowValidationOutcome {
        schemaErrors = schemaErrors == null ? List.of() : List.copyOf(schemaErrors);
        semanticErrors = semanticErrors == null ? List.of() : List.copyOf(semanticErrors);
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    public static WorkflowValidationOutcome ok(WorkflowDefinition definition, String extractedJson) {
        return new WorkflowValidationOutcome(true, definition, extractedJson, List.of(), List.of(), List.of());
    }

    public static WorkflowValidationOutcome schemaFailed(String extractedJson, List<String> schemaErrors) {
        return new WorkflowValidationOutcome(false, null, extractedJson, schemaErrors, List.of(), schemaErrors);
    }

    public static WorkflowValidationOutcome semanticFailed(String extractedJson, List<String> semanticErrors) {
        return new WorkflowValidationOutcome(false, null, extractedJson, List.of(), semanticErrors, semanticErrors);
    }

    public static WorkflowValidationOutcome failed(String extractedJson, List<String> errors) {
        List<String> list = errors == null ? List.of() : new ArrayList<>(errors);
        return new WorkflowValidationOutcome(false, null, extractedJson, list, List.of(), list);
    }
}
