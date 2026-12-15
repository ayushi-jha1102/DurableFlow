package io.durableflow.model.event;

/**
 * Recorded when a worker claims and starts executing an activity attempt.
 *
 * @param activityId activity id
 * @param attempt    1-based attempt number
 * @param workerId   identifier of the worker that claimed the task
 */
public record ActivityStarted(String activityId, int attempt, String workerId) implements HistoryEvent {
    public static final String TYPE = "ActivityStarted";

    @Override
    public String eventType() {
        return TYPE;
    }
}
