package io.durableflow.chaos.verify;

import java.util.List;

/**
 * Outcome of checking one chaos invariant across all executions in a run.
 */
public record InvariantResult(String name, boolean passed, List<InvariantViolation> violations) {
}
