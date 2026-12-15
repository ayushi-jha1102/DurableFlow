package io.durableflow.engine.decider;

/**
 * Overall status of a workflow execution.
 */
public enum ExecutionStatus {
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED
}
