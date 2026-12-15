package io.durableflow.model.event;

/**
 * Recorded when an activity attempt fails.
 *
 * @param activityId activity id
 * @param attempt    1-based attempt number
 * @param error      error message from the worker
 * @param retryable  whether the failure is eligible for retry if attempts remain
 */
public record ActivityFailed(String activityId, int attempt, String error, boolean retryable) implements HistoryEvent {
    public static final String TYPE = "ActivityFailed";

    @Override
    public String eventType() {
        return TYPE;
    }
}
