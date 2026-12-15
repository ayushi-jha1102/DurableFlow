package io.durableflow.aieval.generate;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Serializable generation evaluation report written to {@code results/ai/generation-eval.json}.
 */
public record GenerationEvalReport(
        Instant generatedAt,
        String provider,
        String model,
        String promptVersion,
        int totalPrompts,
        int runs,
        double meanFirstTryValidRate,
        double minFirstTryValidRate,
        double maxFirstTryValidRate,
        double meanRepairedValidRate,
        double meanCombinedValidRate,
        double avgInputTokens,
        double avgOutputTokens,
        double avgLatencyMs,
        List<RunStats> perRun,
        Map<String, CategoryStats> byCategory,
        List<FailureRecord> failures
) {
    public record RunStats(
            int runIndex,
            int validCount,
            int repairedCount,
            int invalidCount,
            int needsClarificationCount,
            double firstTryValidRate,
            double repairedValidRate,
            double combinedValidRate
    ) {
    }

    public record CategoryStats(
            int totalAttempts,
            int validCount,
            int repairedCount,
            int invalidCount,
            int needsClarificationCount,
            double firstTryValidRate,
            double combinedValidRate
    ) {
    }

    public record FailureRecord(
            int runIndex,
            String promptId,
            String category,
            String status,
            List<String> errors
    ) {
    }
}
