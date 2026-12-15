package io.durableflow.engine.dlq;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * Dead-lettered activity task persisted in {@code dead_letter_tasks} for operator inspection and replay.
 */
public record DeadLetterTask(
        UUID dlqId,
        String namespace,
        UUID taskId,
        UUID executionId,
        String activityId,
        String activityType,
        int attempt,
        String lastError,
        JsonNode payload,
        Instant failedAt,
        Instant replayedAt
) {
}
