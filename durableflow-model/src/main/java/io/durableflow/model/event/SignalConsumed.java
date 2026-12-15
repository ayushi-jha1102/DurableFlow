package io.durableflow.model.event;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Recorded when a waiting activity consumes a previously received signal.
 */
public record SignalConsumed(String activityId, String signalName, JsonNode payload) implements HistoryEvent {
    public static final String TYPE = "SignalConsumed";

    @Override
    public String eventType() {
        return TYPE;
    }
}
