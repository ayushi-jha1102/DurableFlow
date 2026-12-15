package io.durableflow.model.event;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

/**
 * Recorded in the parent execution when a child workflow completes successfully.
 */
public record ChildWorkflowCompleted(String activityId, UUID childExecutionId, JsonNode result) implements HistoryEvent {
    public static final String TYPE = "ChildWorkflowCompleted";

    @Override
    public String eventType() {
        return TYPE;
    }
}
