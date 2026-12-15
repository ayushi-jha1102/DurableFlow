package io.durableflow.chaos.runner;

import io.durableflow.chaos.verify.InvariantResult;

import java.time.Instant;
import java.util.List;

/**
 * Serializable JSON result written per chaos run ({@code results/chaos/run-<n>.json}).
 */
public record ChaosRunResult(
        int runIndex,
        long seed,
        String workload,
        List<FaultEventRecord> faultsInjected,
        List<String> executionIds,
        List<InvariantResult> invariants,
        boolean passed,
        int workflowsStarted,
        int workflowsCompleted,
        int duplicateAttempts,
        int retries,
        long maxServerRecoveryMs,
        long maxWorkerRecoveryMs,
        long durationMs,
        Instant timestamp
) {
    /**
     * Timestamped fault injection record.
     */
    public record FaultEventRecord(String faultName, Instant injectedAt, Instant healedAt) {
    }
}
