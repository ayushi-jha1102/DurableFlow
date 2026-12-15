package io.durableflow.engine.decider;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/**
 * Deterministic projection of a workflow execution's state reconstructed by replaying {@code HistoryEvent}s.
 *
 * @param status           overall execution status
 * @param workflowInput    initial workflow input JSON
 * @param workflowResult   final workflow result JSON (if completed)
 * @param failureReason    failure reason (if failed)
 * @param activityStatuses current status per activity id
 * @param activityAttempts latest attempt number per activity id (0 if never scheduled)
 * @param activityResults  result JSON per completed activity id
 */
public record ExecutionState(
        ExecutionStatus status,
        JsonNode workflowInput,
        JsonNode workflowResult,
        String failureReason,
        Map<String, ActivityStatus> activityStatuses,
        Map<String, Integer> activityAttempts,
        Map<String, JsonNode> activityResults
) {
}
