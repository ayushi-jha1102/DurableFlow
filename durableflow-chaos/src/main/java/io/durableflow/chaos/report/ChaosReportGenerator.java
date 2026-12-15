package io.durableflow.chaos.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.chaos.runner.ChaosRunResult;
import io.durableflow.chaos.verify.InvariantResult;
import io.durableflow.model.event.EventSerializer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Reads {@code run-*.json} artifacts and generates {@code summary.json} and {@code docs/chaos-report.md}.
 */
public final class ChaosReportGenerator {

    private final ObjectMapper objectMapper = EventSerializer.createDefaultObjectMapper();

    /**
     * Generates {@code summary.json} in {@code inputDir} and the markdown report at {@code reportPath}.
     */
    public ChaosSummary generate(Path inputDir, Path reportPath, String commandLine, String environmentDescription) {
        List<ChaosRunResult> runs = loadRuns(inputDir);
        ChaosSummary summary = summarize(runs);

        try {
            Files.createDirectories(inputDir);
            objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValue(inputDir.resolve("summary.json").toFile(), summary);

            if (reportPath.getParent() != null) {
                Files.createDirectories(reportPath.getParent());
            }
            String markdown = renderMarkdown(summary, commandLine, environmentDescription);
            Files.writeString(reportPath, markdown);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to write chaos report", e);
        }
        return summary;
    }

    private List<ChaosRunResult> loadRuns(Path inputDir) {
        if (!Files.isDirectory(inputDir)) {
            return List.of();
        }
        List<ChaosRunResult> runs = new ArrayList<>();
        try (Stream<Path> stream = Files.list(inputDir)) {
            List<Path> files = stream
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return name.startsWith("run-") && name.endsWith(".json");
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
            for (Path file : files) {
                runs.add(objectMapper.readValue(file.toFile(), ChaosRunResult.class));
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read chaos run files from " + inputDir, e);
        }
        return runs;
    }

    private ChaosSummary summarize(List<ChaosRunResult> runs) {
        int passedRuns = 0;
        int failedRuns = 0;
        int totalWorkflows = 0;
        int completedWorkflows = 0;
        int lostSteps = 0;
        int duplicatedEffects = 0;
        int stuckWorkflows = 0;
        int historyViolations = 0;
        int duplicateAttempts = 0;
        int retries = 0;

        List<Long> serverRecoveries = new ArrayList<>();
        List<Long> workerRecoveries = new ArrayList<>();
        Map<String, int[]> workloadCounts = new LinkedHashMap<>();
        Map<String, int[]> faultCounts = new LinkedHashMap<>();
        List<ChaosSummary.FailedRunInfo> failedDetails = new ArrayList<>();

        for (ChaosRunResult run : runs) {
            if (run.passed()) {
                passedRuns++;
            } else {
                failedRuns++;
                failedDetails.add(new ChaosSummary.FailedRunInfo(run.runIndex(), run.seed(), run.workload()));
            }
            totalWorkflows += run.workflowsStarted();
            completedWorkflows += run.workflowsCompleted();
            duplicateAttempts += run.duplicateAttempts();
            retries += run.retries();

            if (run.maxServerRecoveryMs() > 0) {
                serverRecoveries.add(run.maxServerRecoveryMs());
            }
            if (run.maxWorkerRecoveryMs() > 0) {
                workerRecoveries.add(run.maxWorkerRecoveryMs());
            }

            int[] wc = workloadCounts.computeIfAbsent(run.workload(), k -> new int[3]);
            wc[0]++;
            wc[run.passed() ? 1 : 2]++;

            for (ChaosRunResult.FaultEventRecord f : run.faultsInjected()) {
                int[] fc = faultCounts.computeIfAbsent(f.faultName(), k -> new int[3]);
                fc[0]++;
                fc[run.passed() ? 1 : 2]++;
            }

            for (InvariantResult ir : run.invariants()) {
                if (ir.passed()) {
                    continue;
                }
                int count = ir.violations().size();
                switch (ir.name()) {
                    case "no-lost-steps" -> lostSteps += count;
                    case "effectively-once" -> duplicatedEffects += count;
                    case "liveness" -> stuckWorkflows += count;
                    case "history-integrity" -> historyViolations += count;
                    default -> {
                    }
                }
            }
        }

        Map<String, ChaosSummary.Breakdown> byWorkload = toBreakdownMap(workloadCounts);
        Map<String, ChaosSummary.Breakdown> byFault = toBreakdownMap(faultCounts);

        return new ChaosSummary(
                Instant.now(),
                runs.size(),
                passedRuns,
                failedRuns,
                totalWorkflows,
                completedWorkflows,
                lostSteps,
                duplicatedEffects,
                stuckWorkflows,
                historyViolations,
                duplicateAttempts,
                retries,
                percentile(serverRecoveries, 0.50),
                percentile(serverRecoveries, 0.95),
                max(serverRecoveries),
                percentile(workerRecoveries, 0.50),
                percentile(workerRecoveries, 0.95),
                max(workerRecoveries),
                byWorkload,
                byFault,
                failedDetails
        );
    }

    private String renderMarkdown(ChaosSummary s, String commandLine, String envDesc) {
        StringBuilder md = new StringBuilder();
        md.append("# DurableFlow Chaos Report\n\n");
        md.append("- **Generated:** ").append(s.generatedAt()).append("\n");
        md.append("- **Command:** `").append(commandLine != null ? commandLine : "chaos report").append("`\n");
        md.append("- **Environment:** ").append(envDesc != null ? envDesc : "configured via CLI/compose").append("\n\n");

        md.append("## Summary\n\n");
        md.append("| Metric | Value |\n| --- | --- |\n");
        md.append("| Total Runs | ").append(s.totalRuns()).append(" |\n");
        md.append("| Passed / Failed Runs | ").append(s.passedRuns()).append(" / ").append(s.failedRuns()).append(" |\n");
        md.append("| Workflows Started / Completed | ").append(s.totalWorkflows())
                .append(" / ").append(s.completedWorkflows()).append(" |\n");
        md.append("| Lost Steps | ").append(s.lostSteps()).append(" |\n");
        md.append("| Duplicated Effects | ").append(s.duplicatedEffects()).append(" |\n");
        md.append("| Stuck Workflows | ").append(s.stuckWorkflows()).append(" |\n");
        md.append("| History Violations | ").append(s.historyViolations()).append(" |\n");
        md.append("| Duplicate Attempts Observed | ").append(s.duplicateAttempts()).append(" |\n");
        md.append("| Retries Observed | ").append(s.retries()).append(" |\n\n");

        md.append("## Breakdown by Workload\n\n");
        md.append("| Workload | Runs | Passed | Failed |\n| --- | --- | --- | --- |\n");
        s.byWorkload().forEach((k, v) -> md.append("| ").append(k).append(" | ")
                .append(v.runs()).append(" | ").append(v.passed()).append(" | ").append(v.failed()).append(" |\n"));

        md.append("\n## Breakdown by Fault Type\n\n");
        md.append("| Fault | Runs | Passed | Failed |\n| --- | --- | --- | --- |\n");
        s.byFault().forEach((k, v) -> md.append("| ").append(k).append(" | ")
                .append(v.runs()).append(" | ").append(v.passed()).append(" | ").append(v.failed()).append(" |\n"));

        md.append("\n## Recovery Time Distribution\n\n");
        md.append("| Target | p50 (ms) | p95 (ms) | max (ms) |\n| --- | --- | --- | --- |\n");
        md.append("| Server Node Kill | ").append(s.serverRecoveryP50Ms()).append(" | ")
                .append(s.serverRecoveryP95Ms()).append(" | ").append(s.serverRecoveryMaxMs()).append(" |\n");
        md.append("| Worker Kill | ").append(s.workerRecoveryP50Ms()).append(" | ")
                .append(s.workerRecoveryP95Ms()).append(" | ").append(s.workerRecoveryMaxMs()).append(" |\n\n");

        md.append("## Failed Runs\n\n");
        if (s.failedRunDetails().isEmpty()) {
            md.append("None — all runs satisfied every invariant.\n\n");
        } else {
            for (ChaosSummary.FailedRunInfo f : s.failedRunDetails()) {
                md.append("- Run ").append(f.runIndex()).append(" (`").append(f.workload())
                        .append("`), seed=`").append(f.seed()).append("`\n");
            }
            md.append("\n");
        }

        md.append("## How to Reproduce\n\n");
        md.append("```bash\n");
        md.append("java -cp durableflow-chaos/target/durableflow-chaos-0.1.0-SNAPSHOT.jar ");
        md.append("io.durableflow.chaos.ChaosCli run --runs 20 --profile smoke --seed 42\n");
        md.append("```\n");
        return md.toString();
    }

    private static Map<String, ChaosSummary.Breakdown> toBreakdownMap(Map<String, int[]> raw) {
        Map<String, ChaosSummary.Breakdown> out = new LinkedHashMap<>();
        raw.forEach((k, v) -> out.put(k, new ChaosSummary.Breakdown(v[0], v[1], v[2])));
        return out;
    }

    private static long percentile(List<Long> values, double p) {
        if (values.isEmpty()) {
            return 0L;
        }
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int idx = (int) Math.ceil(p * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(idx, sorted.size() - 1)));
    }

    private static long max(List<Long> values) {
        return values.stream().mapToLong(Long::longValue).max().orElse(0L);
    }
}
