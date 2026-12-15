package io.durableflow.ai.analyze;

/**
 * Classification of workflow failure root causes.
 */
public enum FailureCategory {
    BAD_INPUT,
    DOWNSTREAM_TIMEOUT,
    ACTIVITY_BUG,
    DEPENDENCY_DOWN,
    UNKNOWN
}
