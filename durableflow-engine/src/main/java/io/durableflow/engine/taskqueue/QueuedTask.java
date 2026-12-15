package io.durableflow.engine.taskqueue;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * Representation of a task row in the PostgreSQL {@code tasks} table.
 */
public record QueuedTask(
        UUID id,
        UUID executionId,
        String activityId,
        String activityType,
        int attempt,
        TaskStatus status,
        JsonNode input,
        Instant scheduledAt,
        Instant startedAt,
        String workerId,
        String leaseOwner,
        Instant leaseExpiresAt,
        Instant heartbeatAt
) {
}
