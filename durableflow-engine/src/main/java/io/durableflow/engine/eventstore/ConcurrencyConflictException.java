package io.durableflow.engine.eventstore;

import java.util.UUID;

/**
 * Thrown when an optimistic concurrency check fails while appending to an execution's history.
 */
public class ConcurrencyConflictException extends RuntimeException {

    private final UUID executionId;
    private final long expectedLastSequence;

    public ConcurrencyConflictException(UUID executionId, long expectedLastSequence, String message) {
        super(message);
        this.executionId = executionId;
        this.expectedLastSequence = expectedLastSequence;
    }

    public ConcurrencyConflictException(UUID executionId, long expectedLastSequence, String message, Throwable cause) {
        super(message, cause);
        this.executionId = executionId;
        this.expectedLastSequence = expectedLastSequence;
    }

    public UUID getExecutionId() {
        return executionId;
    }

    public long getExpectedLastSequence() {
        return expectedLastSequence;
    }
}
