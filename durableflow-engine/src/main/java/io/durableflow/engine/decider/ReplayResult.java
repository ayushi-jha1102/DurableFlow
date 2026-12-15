package io.durableflow.engine.decider;

import java.util.List;
import java.util.UUID;

/**
 * Result of a non-destructive deterministic replay verification over an execution's stored history.
 *
 * @param executionId     workflow execution identifier
 * @param deterministic   {@code true} when replay is contiguous, repeatable, and matches persisted status
 * @param persistedStatus status stored in {@code executions}
 * @param replayedStatus  status reconstructed from {@code history_events}
 * @param eventCount      total number of stored events replayed
 * @param findings        list of any detected divergences or anomalies (empty when {@code deterministic} is {@code true})
 * @param replayedState   full reconstructed {@link ExecutionState}
 */
public record ReplayResult(
        UUID executionId,
        boolean deterministic,
        ExecutionStatus persistedStatus,
        ExecutionStatus replayedStatus,
        int eventCount,
        List<String> findings,
        ExecutionState replayedState
) {
}
