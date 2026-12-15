package io.durableflow.model.event;

import java.util.UUID;

/**
 * Recorded in the parent execution when a child workflow fails or is cancelled.
 */
public record ChildWorkflowFailed(String activityId, UUID childExecutionId, String reason) implements HistoryEvent {
    public static final String TYPE = "ChildWorkflowFailed";

    @Override
    public String eventType() {
        return TYPE;
    }
}
