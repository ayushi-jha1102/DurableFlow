package io.durableflow.model.event;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Recorded when a worker completes an activity attempt successfully.
 *
 * @param activityId activity id
 * @param attempt    1-based attempt number
 * @param result     JSON result produced by the activity
 */
public record ActivityCompleted(String activityId, int attempt, JsonNode result) implements HistoryEvent {
    public static final String TYPE = "ActivityCompleted";

    @Override
    public String eventType() {
        return TYPE;
    }
}
