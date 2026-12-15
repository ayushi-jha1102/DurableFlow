package io.durableflow.chaos.verify;

import io.durableflow.chaos.ledger.LedgerEntry;
import io.durableflow.engine.decider.Decider;
import io.durableflow.engine.decider.ExecutionState;
import io.durableflow.model.definition.ActivityDefinition;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityCompleted;
import io.durableflow.model.event.ActivitySkipped;
import io.durableflow.model.event.HistoryEvent;
import io.durableflow.model.event.SignalConsumed;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.model.event.TimerCancelled;
import io.durableflow.model.event.TimerFired;
import io.durableflow.model.event.TimerScheduled;
import io.durableflow.model.event.WorkflowCancelled;
import io.durableflow.model.event.WorkflowCompleted;
import io.durableflow.model.event.WorkflowFailed;
import io.durableflow.model.event.WorkflowStarted;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Verifies all 6 correctness invariants after each chaos run.
 */
public final class InvariantChecker {

    public static final long MAX_SERVER_RECOVERY_MS = 10_000L;

    private InvariantChecker() {
    }

    /**
     * Runs all 6 invariant checks and returns their individual results.
     */
    public static List<InvariantResult> verifyAll(
            WorkflowDefinition definition,
            List<ExecutionSnapshot> snapshots,
            long maxServerRecoveryMs,
            long maxWorkerRecoveryMs,
            long leaseTimeoutMs
    ) {
        return List.of(
                checkLiveness(snapshots),
                checkNoLostSteps(definition, snapshots),
                checkEffectivelyOnce(snapshots),
                checkHistoryIntegrity(definition, snapshots),
                checkTimers(snapshots),
                checkRecoveryBounds(maxServerRecoveryMs, maxWorkerRecoveryMs, leaseTimeoutMs)
        );
    }

    public static InvariantResult checkLiveness(List<ExecutionSnapshot> snapshots) {
        List<InvariantViolation> violations = new ArrayList<>();
        Set<String> terminal = Set.of("COMPLETED", "FAILED", "CANCELLED");
        for (ExecutionSnapshot snap : snapshots) {
            if (!terminal.contains(snap.status())) {
                violations.add(new InvariantViolation(
                        "liveness", snap.executionId(), "Stuck in non-terminal status " + snap.status()));
            }
        }
        return new InvariantResult("liveness", violations.isEmpty(), List.copyOf(violations));
    }

    public static InvariantResult checkNoLostSteps(WorkflowDefinition definition, List<ExecutionSnapshot> snapshots) {
        List<InvariantViolation> violations = new ArrayList<>();
        for (ExecutionSnapshot snap : snapshots) {
            if (!"COMPLETED".equals(snap.status())) {
                continue;
            }
            Map<String, Integer> completions = new HashMap<>();
            for (StoredEvent se : snap.history()) {
                String actId = switch (se.payload()) {
                    case ActivityCompleted c -> c.activityId();
                    case ActivitySkipped s -> s.activityId();
                    case TimerFired t -> t.activityId();
                    case SignalConsumed sc -> sc.activityId();
                    default -> null;
                };
                if (actId != null) {
                    completions.merge(actId, 1, Integer::sum);
                }
            }
            for (ActivityDefinition activity : definition.activities()) {
                int count = completions.getOrDefault(activity.id(), 0);
                if (count != 1) {
                    violations.add(new InvariantViolation(
                            "no-lost-steps",
                            snap.executionId(),
                            "Activity '" + activity.id() + "' finished " + count + " time(s), expected 1"));
                }
            }
        }
        return new InvariantResult("no-lost-steps", violations.isEmpty(), List.copyOf(violations));
    }

    public static InvariantResult checkEffectivelyOnce(List<ExecutionSnapshot> snapshots) {
        List<InvariantViolation> violations = new ArrayList<>();
        for (ExecutionSnapshot snap : snapshots) {
            for (LedgerEntry entry : snap.ledgerEntries()) {
                if (entry.appliedEffects() > 1) {
                    violations.add(new InvariantViolation(
                            "effectively-once",
                            snap.executionId(),
                            "Idempotency key '" + entry.idempotencyKey()
                                    + "' applied " + entry.appliedEffects() + " times"));
                }
                if ("COMPLETED".equals(snap.status()) && entry.bodyStarts() > 0 && entry.appliedEffects() != 1) {
                    violations.add(new InvariantViolation(
                            "effectively-once",
                            snap.executionId(),
                            "Idempotency key '" + entry.idempotencyKey()
                                    + "' started " + entry.bodyStarts()
                                    + " time(s) but applied " + entry.appliedEffects() + " time(s)"));
                }
            }
        }
        return new InvariantResult("effectively-once", violations.isEmpty(), List.copyOf(violations));
    }

    public static InvariantResult checkHistoryIntegrity(
            WorkflowDefinition definition,
            List<ExecutionSnapshot> snapshots
    ) {
        List<InvariantViolation> violations = new ArrayList<>();
        for (ExecutionSnapshot snap : snapshots) {
            List<StoredEvent> history = snap.history();
            if (history.isEmpty()) {
                violations.add(new InvariantViolation(
                        "history-integrity", snap.executionId(), "Empty history"));
                continue;
            }
            if (!(history.getFirst().payload() instanceof WorkflowStarted)) {
                violations.add(new InvariantViolation(
                        "history-integrity", snap.executionId(), "First event is not WorkflowStarted"));
            }

            long expectedSeq = 1L;
            int terminalCount = 0;
            int terminalIndex = -1;
            List<HistoryEvent> events = new ArrayList<>(history.size());

            for (int i = 0; i < history.size(); i++) {
                StoredEvent se = history.get(i);
                if (se.sequenceNumber() != expectedSeq) {
                    violations.add(new InvariantViolation(
                            "history-integrity",
                            snap.executionId(),
                            "Sequence gap/duplicate: expected " + expectedSeq + ", got " + se.sequenceNumber()));
                }
                expectedSeq++;
                events.add(se.payload());
                if (isTerminal(se.payload())) {
                    terminalCount++;
                    terminalIndex = i;
                }
            }

            if (terminalCount != 1) {
                violations.add(new InvariantViolation(
                        "history-integrity",
                        snap.executionId(),
                        "Expected 1 terminal event, found " + terminalCount));
            } else if (terminalIndex != history.size() - 1) {
                violations.add(new InvariantViolation(
                        "history-integrity",
                        snap.executionId(),
                        "Events exist after terminal event at index " + terminalIndex));
            }

            ExecutionState replayed = Decider.replay(definition, events);
            if (!replayed.status().name().equals(snap.status())) {
                violations.add(new InvariantViolation(
                        "history-integrity",
                        snap.executionId(),
                        "Replayed status " + replayed.status() + " != persisted " + snap.status()));
            }
        }
        return new InvariantResult("history-integrity", violations.isEmpty(), List.copyOf(violations));
    }

    public static InvariantResult checkTimers(List<ExecutionSnapshot> snapshots) {
        List<InvariantViolation> violations = new ArrayList<>();
        for (ExecutionSnapshot snap : snapshots) {
            Set<String> scheduledTimers = new HashSet<>();
            Set<String> resolvedTimers = new HashSet<>();
            for (StoredEvent se : snap.history()) {
                switch (se.payload()) {
                    case TimerScheduled ts -> scheduledTimers.add(ts.timerId().toString());
                    case TimerFired tf -> resolvedTimers.add(tf.timerId().toString());
                    case TimerCancelled tc -> resolvedTimers.add(tc.timerId().toString());
                    default -> {
                    }
                }
            }
            for (String timerId : scheduledTimers) {
                if (!resolvedTimers.contains(timerId)) {
                    violations.add(new InvariantViolation(
                            "timers", snap.executionId(), "Timer " + timerId + " was never fired or cancelled"));
                }
            }
        }
        return new InvariantResult("timers", violations.isEmpty(), List.copyOf(violations));
    }

    public static InvariantResult checkRecoveryBounds(
            long maxServerRecoveryMs,
            long maxWorkerRecoveryMs,
            long leaseTimeoutMs
    ) {
        List<InvariantViolation> violations = new ArrayList<>();
        if (maxServerRecoveryMs > MAX_SERVER_RECOVERY_MS) {
            violations.add(new InvariantViolation(
                    "recovery-bounds",
                    "cluster",
                    "Server recovery " + maxServerRecoveryMs + "ms exceeded " + MAX_SERVER_RECOVERY_MS + "ms"));
        }
        long workerBoundMs = leaseTimeoutMs + 10_000L;
        if (maxWorkerRecoveryMs > workerBoundMs) {
            violations.add(new InvariantViolation(
                    "recovery-bounds",
                    "cluster",
                    "Worker recovery " + maxWorkerRecoveryMs + "ms exceeded " + workerBoundMs + "ms"));
        }
        return new InvariantResult("recovery-bounds", violations.isEmpty(), List.copyOf(violations));
    }

    private static boolean isTerminal(HistoryEvent event) {
        return event instanceof WorkflowCompleted
                || event instanceof WorkflowFailed
                || event instanceof WorkflowCancelled;
    }
}
