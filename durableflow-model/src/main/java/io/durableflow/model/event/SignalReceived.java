package io.durableflow.model.event;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Recorded when an external signal is delivered to a workflow execution.
 */
public record SignalReceived(String signalName, JsonNode payload) implements HistoryEvent {
    public static final String TYPE = "SignalReceived";

    @Override
    public String eventType() {
        return TYPE;
    }
}
