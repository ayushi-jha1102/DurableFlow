package io.durableflow.model.event;

/**
 * Marker sealed interface for all immutable workflow history events.
 * Phase 2 will add timer and signal event subtypes to this hierarchy.
 */
public sealed interface HistoryEvent permits
        WorkflowStarted,
        ActivityScheduled,
        ActivityStarted,
        ActivityCompleted,
        ActivityFailed,
        ActivitySkipped,
        WorkflowCompleted,
        WorkflowFailed {

    /**
     * Returns the canonical string discriminator stored in {@code history_events.event_type}.
     *
     * @return event type name
     */
    String eventType();
}
