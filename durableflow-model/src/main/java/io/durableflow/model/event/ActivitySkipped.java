package io.durableflow.model.event;

/**
 * Recorded when an activity's condition evaluates to {@code false} and it is skipped.
 *
 * @param activityId activity id
 */
public record ActivitySkipped(String activityId) implements HistoryEvent {
    public static final String TYPE = "ActivitySkipped";

    @Override
    public String eventType() {
        return TYPE;
    }
}
