package io.durableflow.engine.decider;

import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityCompleted;
import io.durableflow.model.event.ActivityFailed;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.ActivityStarted;
import io.durableflow.model.event.HistoryEvent;
import io.durableflow.model.event.StoredEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure, non-destructive verifier that replays stored {@link StoredEvent}s against a
 * {@link WorkflowDefinition} to detect sequence gaps, non-determinism, or state divergence.
 */
public final class ReplayVerifier {

    private ReplayVerifier() {
    }

    /**
     * Verifies deterministic replay for an execution without mutating any state.
     *
     * @param executionId     execution id
     * @param definition      pinned workflow definition
     * @param persistedStatus status currently recorded in {@code executions}
     * @param storedEvents    ordered history events loaded from {@code history_events}
     * @return verification result with any findings
     */
    public static ReplayResult verify(
            UUID executionId,
            WorkflowDefinition definition,
            ExecutionStatus persistedStatus,
            List<StoredEvent> storedEvents
    ) {
        Objects.requireNonNull(executionId, "executionId must not be null");
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(persistedStatus, "persistedStatus must not be null");
        Objects.requireNonNull(storedEvents, "storedEvents must not be null");

        List<String> findings = new ArrayList<>();

        if (storedEvents.isEmpty()) {
            findings.add("Execution has no stored history events");
        }

        // 1. Verify strictly contiguous 1-based sequence numbers and known activity references
        long expectedSeq = 1L;
        List<HistoryEvent> events = new ArrayList<>(storedEvents.size());
        for (StoredEvent se : storedEvents) {
            if (se.sequenceNumber() != expectedSeq) {
                findings.add("Sequence gap at expected " + expectedSeq + ", found " + se.sequenceNumber());
                expectedSeq = se.sequenceNumber();
            }
            expectedSeq++;
            HistoryEvent payload = se.payload();
            events.add(payload);

            String activityId = extractActivityId(payload);
            if (activityId != null && definition.findActivity(activityId).isEmpty()) {
                findings.add("Event " + se.type() + " at seq " + se.sequenceNumber()
                        + " references unknown activity '" + activityId + "'");
            }
        }

        // 2. Verify idempotent deterministic replay
        ExecutionState state1 = Decider.replay(definition, events);
        ExecutionState state2 = Decider.replay(definition, events);
        if (!state1.equals(state2)) {
            findings.add("Non-deterministic replay: repeated replay produced different ExecutionState");
        }

        // 3. Verify persisted status matches replayed status
        if (state1.status() != persistedStatus) {
            findings.add("Status divergence: persisted=" + persistedStatus + ", replayed=" + state1.status());
        }

        // 4. Verify terminal executions emit no pending commands on replay
        if (state1.status() != ExecutionStatus.RUNNING) {
            List<Command> leftover = Decider.decide(definition, events);
            if (!leftover.isEmpty()) {
                findings.add("Terminal execution emitted " + leftover.size() + " unexpected command(s) on replay");
            }
        }

        return new ReplayResult(
                executionId,
                findings.isEmpty(),
                persistedStatus,
                state1.status(),
                storedEvents.size(),
                List.copyOf(findings),
                state1
        );
    }

    private static String extractActivityId(HistoryEvent event) {
        return switch (event) {
            case ActivityScheduled e -> e.activityId();
            case ActivityStarted e -> e.activityId();
            case ActivityCompleted e -> e.activityId();
            case ActivityFailed e -> e.activityId();
            default -> null;
        };
    }
}
