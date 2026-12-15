package io.durableflow.chaos.runner;

import java.util.List;

/**
 * Deterministic plan for a single chaos run generated from a seed.
 */
public record FaultPlan(
        int runIndex,
        long seed,
        String workloadName,
        int workflowCount,
        List<FaultScheduleItem> faults
) {
}
