package io.durableflow.model.event;

/**
 * Recorded when an expired task is reclaimed from a previous worker for retry or failure handling.
 */
public record ActivityReclaimed(String activityId, int attempt, String previousWorkerId) implements HistoryEvent {
    public static final String TYPE = "ActivityReclaimed";

    @Override
    public String eventType() {
        return TYPE;
    }
}
