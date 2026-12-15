package io.durableflow.model.event;

/**
 * Marker sealed interface for all immutable workflow history events.
 */
public sealed interface HistoryEvent permits
        WorkflowStarted,
        ActivityScheduled,
        ActivityStarted,
        ActivityCompleted,
        ActivityFailed,
        ActivitySkipped,
        WorkflowCompleted,
        WorkflowFailed,
        WorkflowCancelled,
        TimerScheduled,
        TimerFired,
        TimerCancelled,
        SignalReceived,
        SignalConsumed,
        ChildWorkflowStarted,
        ChildWorkflowCompleted,
        ChildWorkflowFailed,
        ActivityTimedOut,
        ActivityReclaimed {

    /**
     * Returns the canonical string discriminator stored in {@code history_events.event_type}.
     *
     * @return event type name
     */
    String eventType();
}
