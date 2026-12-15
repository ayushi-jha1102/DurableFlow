package io.durableflow.chaos.report;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Aggregated summary written to {@code results/chaos/summary.json}.
 */
public record ChaosSummary(
        Instant generatedAt,
        int totalRuns,
        int passedRuns,
        int failedRuns,
        int totalWorkflows,
        int completedWorkflows,
        int lostSteps,
        int duplicatedEffects,
        int stuckWorkflows,
        int historyViolations,
        int duplicateAttempts,
        int retries,
        long serverRecoveryP50Ms,
        long serverRecoveryP95Ms,
        long serverRecoveryMaxMs,
        long workerRecoveryP50Ms,
        long workerRecoveryP95Ms,
        long workerRecoveryMaxMs,
        Map<String, Breakdown> byWorkload,
        Map<String, Breakdown> byFault,
        List<FailedRunInfo> failedRunDetails
) {
    /**
     * Per-category pass/fail counts.
     */
    public record Breakdown(int runs, int passed, int failed) {
    }

    /**
     * Failed run seed reference for reproduction.
     */
    public record FailedRunInfo(int runIndex, long seed, String workload) {
    }
}
