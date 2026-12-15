package io.durableflow.model.event;

/**
 * Recorded when a workflow execution is gracefully cancelled.
 */
public record WorkflowCancelled(String reason) implements HistoryEvent {
    public static final String TYPE = "WorkflowCancelled";

    @Override
    public String eventType() {
        return TYPE;
    }
}
