package io.durableflow.engine.orchestrator;

import io.durableflow.model.validation.ValidationResult;

/**
 * Thrown when a submitted workflow definition fails validation.
 */
public class InvalidDefinitionException extends RuntimeException {

    private final ValidationResult validationResult;

    public InvalidDefinitionException(ValidationResult validationResult) {
        super("Workflow definition validation failed: " + String.join("; ", validationResult.errors()));
        this.validationResult = validationResult;
    }

    public ValidationResult getValidationResult() {
        return validationResult;
    }
}
