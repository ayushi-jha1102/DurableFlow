package io.durableflow.engine.decider;

/**
 * Lifecycle state of an activity within a workflow execution, rebuilt from history events.
 */
public enum ActivityStatus {
    NOT_SCHEDULED,
    SCHEDULED,
    RUNNING,
    COMPLETED,
    FAILED,
    SKIPPED
}
