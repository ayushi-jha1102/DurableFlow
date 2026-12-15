package io.durableflow.model.event;

import java.util.UUID;

/**
 * Recorded when a durable timer fires at or after its scheduled {@code fireAt} time.
 */
public record TimerFired(String activityId, UUID timerId) implements HistoryEvent {
    public static final String TYPE = "TimerFired";

    @Override
    public String eventType() {
        return TYPE;
    }
}
