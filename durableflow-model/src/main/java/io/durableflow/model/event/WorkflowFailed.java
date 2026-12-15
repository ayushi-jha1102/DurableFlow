package io.durableflow.model.event;

/**
 * Recorded when a workflow execution terminates in failure.
 *
 * @param reason human-readable failure reason
 */
public record WorkflowFailed(String reason) implements HistoryEvent {
    public static final String TYPE = "WorkflowFailed";

    @Override
    public String eventType() {
        return TYPE;
    }
}
