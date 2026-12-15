package io.durableflow.model.event;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Recorded when an activity is scheduled for execution by a worker.
 *
 * @param activityId activity id in the workflow definition
 * @param type       activity type routed to workers
 * @param attempt    1-based attempt number
 * @param input      JSON input passed to the activity
 */
public record ActivityScheduled(String activityId, String type, int attempt, JsonNode input) implements HistoryEvent {
    public static final String TYPE = "ActivityScheduled";

    @Override
    public String eventType() {
        return TYPE;
    }
}
