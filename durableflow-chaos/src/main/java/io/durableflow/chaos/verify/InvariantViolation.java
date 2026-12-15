package io.durableflow.chaos.verify;

/**
 * Single invariant violation tied to an offending execution id.
 */
public record InvariantViolation(String invariant, String executionId, String detail) {
}
