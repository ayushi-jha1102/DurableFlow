package io.durableflow.chaos.runner;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/**
 * Deterministic planner that maps a seed and run index to a reproducible {@link FaultPlan}.
 */
public final class ChaosPlanner {

    private ChaosPlanner() {
    }

    /**
     * Generates a deterministic {@link FaultPlan} for {@code runIndex}.
     * Calling this method with the same arguments always produces an identical plan.
     */
    public static FaultPlan planRun(
            int runIndex,
            long baseSeed,
            List<String> availableWorkloads,
            List<String> availableFaults,
            int workflowsPerRun
    ) {
        Objects.requireNonNull(availableWorkloads, "availableWorkloads must not be null");
        Objects.requireNonNull(availableFaults, "availableFaults must not be null");
        if (availableWorkloads.isEmpty()) {
            throw new IllegalArgumentException("At least one workload must be specified");
        }

        long runSeed = baseSeed + (runIndex * 31L);
        Random rng = new Random(runSeed);

        String workload = availableWorkloads.get(rng.nextInt(availableWorkloads.size()));
        List<FaultScheduleItem> schedule = new ArrayList<>();

        if (!availableFaults.isEmpty()) {
            int faultCount = 1 + rng.nextInt(Math.min(2, availableFaults.size()));
            for (int i = 0; i < faultCount; i++) {
                String fault = availableFaults.get(rng.nextInt(availableFaults.size()));
                long injectAfterMs = 150L + rng.nextInt(800);
                long durationMs = 500L + rng.nextInt(1_500);
                schedule.add(new FaultScheduleItem(fault, injectAfterMs, durationMs));
            }
        }

        return new FaultPlan(runIndex, runSeed, workload, workflowsPerRun, List.copyOf(schedule));
    }
}
