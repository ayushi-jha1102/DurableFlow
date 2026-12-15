package io.durableflow.engine.decider;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Pure decision command emitted by {@link Decider} for the orchestrator to execute.
 */
public sealed interface Command permits
        Command.ScheduleActivity,
        Command.SkipActivity,
        Command.CompleteWorkflow,
        Command.FailWorkflow {

    /**
     * Schedule an activity attempt for worker execution.
     */
    record ScheduleActivity(String activityId, String activityType, int attempt, JsonNode input) implements Command {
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
