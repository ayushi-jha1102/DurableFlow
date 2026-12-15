package io.durableflow.model.event;

import java.util.UUID;

/**
 * Recorded when a parent execution spawns a child workflow execution.
 */
public record ChildWorkflowStarted(
        String activityId,
        UUID childExecutionId,
        String definitionName,
        int definitionVersion
) implements HistoryEvent {
    public static final String TYPE = "ChildWorkflowStarted";

    @Override
    public String eventType() {
        return TYPE;
    }
}
