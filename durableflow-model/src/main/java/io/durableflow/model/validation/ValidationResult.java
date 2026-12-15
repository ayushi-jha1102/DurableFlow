package io.durableflow.model.validation;

import java.util.List;

/**
 * Result of validating a {@link io.durableflow.model.definition.WorkflowDefinition}.
 *
 * @param valid  {@code true} when {@code errors} is empty
 * @param errors all validation errors discovered (never {@code null})
 */
public record ValidationResult(boolean valid, List<String> errors) {

    public ValidationResult {
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    /**
     * Returns a successful validation result with no errors.
     *
     * @return valid result
     */
    public static ValidationResult ok() {
        return new ValidationResult(true, List.of());
    }

    /**
     * Returns a validation result from the given list of errors.
     *
     * @param errors list of error messages
     * @return valid if {@code errors} is empty, invalid otherwise
     */
    public static ValidationResult of(List<String> errors) {
        if (errors == null || errors.isEmpty()) {
            return ok();
        }
        return new ValidationResult(false, errors);
    }
}
