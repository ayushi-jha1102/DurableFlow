package io.durableflow.model.event;

import java.util.UUID;

/**
 * Recorded when a pending durable timer is cancelled (for example, when a signal arrives before timeout or on workflow cancellation).
 */
public record TimerCancelled(String activityId, UUID timerId) implements HistoryEvent {
    public static final String TYPE = "TimerCancelled";

    @Override
    public String eventType() {
        return TYPE;
    }
}
