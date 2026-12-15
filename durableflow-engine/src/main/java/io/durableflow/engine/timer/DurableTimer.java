package io.durableflow.engine.timer;

import java.time.Instant;
import java.util.UUID;

/**
 * Persisted durable timer row in {@code durable_timers}.
 */
public record DurableTimer(
        UUID timerId,
        UUID executionId,
        String activityId,
        Instant fireAt,
        String status
) {
}
