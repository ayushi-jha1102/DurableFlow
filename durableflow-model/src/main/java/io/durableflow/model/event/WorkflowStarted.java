package io.durableflow.model.event;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Recorded when a workflow execution is started.
 *
 * @param input initial JSON input payload for the workflow
 */
public record WorkflowStarted(JsonNode input) implements HistoryEvent {
    public static final String TYPE = "WorkflowStarted";

    @Override
    public String eventType() {
        return TYPE;
    }
}
