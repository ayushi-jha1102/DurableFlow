package io.durableflow.engine.taskqueue;

/**
 * Lifecycle status of a queued activity task in the {@code tasks} table.
 */
public enum TaskStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED
}
