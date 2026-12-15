package io.durableflow.model.event;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Recorded when all activities in a workflow execution have finished successfully or been skipped.
 *
 * @param result aggregated JSON result of the workflow execution
 */
public record WorkflowCompleted(JsonNode result) implements HistoryEvent {
    public static final String TYPE = "WorkflowCompleted";

    @Override
    public String eventType() {
        return TYPE;
    }
}
