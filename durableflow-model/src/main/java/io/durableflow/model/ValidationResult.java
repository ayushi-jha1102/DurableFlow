package io.durableflow.model;

import java.util.List;

/**
 * Result of validating a {@link WorkflowDefinition}, containing all detected validation errors.
 *
 * @param valid  true if no validation errors were found
 * @param errors immutable list of human-readable validation error messages
 */
public record ValidationResult(boolean valid, List<String> errors) {

    public ValidationResult {
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    /**
     * Returns a valid result with no errors.
     */
    public static ValidationResult ok() {
        return new ValidationResult(true, List.of());
    }

    /**
     * Returns an invalid result with the given errors.
     */
    public static ValidationResult fail(List<String> errors) {
        return new ValidationResult(false, errors);
    }
}
