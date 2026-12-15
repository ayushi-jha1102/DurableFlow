package io.durableflow.model.event;

/**
 * Recorded when an activity task's lease expires without completion or heartbeat.
 */
public record ActivityTimedOut(String activityId, int attempt, String reason) implements HistoryEvent {
    public static final String TYPE = "ActivityTimedOut";

    @Override
    public String eventType() {
        return TYPE;
    }
}
