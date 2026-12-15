package io.durableflow.engine.decider;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Pure decision command emitted by {@link Decider} for the orchestrator to execute.
 */
public sealed interface Command permits
        Command.ScheduleActivity,
        Command.ScheduleTimer,
        Command.WaitForSignal,
        Command.ConsumeSignal,
        Command.StartChildWorkflow,
        Command.SkipActivity,
        Command.CompleteWorkflow,
        Command.FailWorkflow {

    /**
     * Schedule an activity attempt for worker execution, optionally delayed by retry backoff.
     */
    record ScheduleActivity(
            String activityId,
            String activityType,
            int attempt,
            JsonNode input,
            long delayMs
    ) implements Command {
        public ScheduleActivity(String activityId, String activityType, int attempt, JsonNode input) {
            this(activityId, activityType, attempt, input, 0L);
        }
    }

    /**
     * Schedule a durable timer for {@code delaySeconds}.
     */
    record ScheduleTimer(String activityId, int delaySeconds) implements Command {
    }

    /**
     * Pause activity execution until {@code signalName} arrives (with optional timeout in seconds).
     */
    record WaitForSignal(String activityId, String signalName, Integer timeoutSeconds) implements Command {
    }

    /**
     * Consume a buffered signal to complete a signal-wait activity.
     */
    record ConsumeSignal(String activityId, String signalName, JsonNode payload) implements Command {
    }

    /**
     * Spawn a child workflow execution.
     */
    record StartChildWorkflow(
            String activityId,
            String definitionName,
            Integer version,
            JsonNode input
    ) implements Command {
    }

    /**
     * Mark an activity as skipped because its condition evaluated to {@code false}.
     */
    record SkipActivity(String activityId) implements Command {
    }

    /**
     * Complete the workflow execution with the aggregated result.
     */
    record CompleteWorkflow(JsonNode result) implements Command {
    }

    /**
     * Fail the workflow execution with the given reason.
     */
    record FailWorkflow(String reason) implements Command {
    }
}
