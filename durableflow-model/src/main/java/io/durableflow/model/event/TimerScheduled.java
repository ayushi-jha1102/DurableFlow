package io.durableflow.model.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Recorded when a durable timer is scheduled for an activity or signal timeout.
 */
public record TimerScheduled(String activityId, UUID timerId, Instant fireAt) implements HistoryEvent {
    public static final String TYPE = "TimerScheduled";

    @Override
    public String eventType() {
        return TYPE;
    }
}
