package io.durableflow.aieval.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.ai.analyze.FailureAnalysisService;
import io.durableflow.ai.generate.WorkflowGenerationService;
import io.durableflow.aieval.generate.GenerationEvalReport;
import io.durableflow.aieval.score.FailureAnalysisScorer;
import io.durableflow.model.event.EventSerializer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Generates {@code results/ai/summary.json} and {@code docs/ai-evaluation.md} from evaluation artifacts.
 */
public final class AiEvalReportGenerator {

    private final ObjectMapper objectMapper = EventSerializer.createDefaultObjectMapper();

    public void generate(Path inputDir, Path reportPath) {
        try {
            GenerationEvalReport genReport = null;
            Path genFile = inputDir.resolve("generation-eval.json");
            if (Files.exists(genFile)) {
                genReport = objectMapper.readValue(genFile.toFile(), GenerationEvalReport.class);
            }

            FailureAnalysisScorer.ScoreSummary scoreSummary = null;
            Path csvFile = inputDir.resolve("failure-analysis.csv");
            if (Files.exists(csvFile)) {
                try {
                    scoreSummary = new FailureAnalysisScorer().score(csvFile, false);
                } catch (IllegalStateException ignored) {
                    // CSV exists but is not yet human-scored; report will note pending scoring.
                }
            }

            Map<String, Object> summaryJson = new LinkedHashMap<>();
            summaryJson.put("generatedAt", Instant.now().toString());
            summaryJson.put("generationPromptVersion", WorkflowGenerationService.PROMPT_VERSION);
            summaryJson.put("analysisPromptVersion", FailureAnalysisService.PROMPT_VERSION);
            if (genReport != null) {
                summaryJson.put("generation", genReport);
            }
            if (scoreSummary != null) {
                summaryJson.put("failureAnalysisScore", scoreSummary);
            }

            Files.createDirectories(inputDir);
            objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValue(inputDir.resolve("summary.json").toFile(), summaryJson);

            if (reportPath.getParent() != null) {
                Files.createDirectories(reportPath.getParent());
            }
            Files.writeString(reportPath, renderMarkdown(genReport, scoreSummary));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to generate AI evaluation report", e);
        }
    }

    private String renderMarkdown(
            GenerationEvalReport gen,
            FailureAnalysisScorer.ScoreSummary score
    ) {
        StringBuilder md = new StringBuilder();
        md.append("# DurableFlow AI Evaluation Report\n\n");
        md.append("> **Note:** Review generated prompts and failure explanations by hand before promoting prompt versions.\n\n");
        md.append("## Dataset & Prompt Versions\n\n");
        md.append("- **Generation Dataset:** `eval/generation-prompts.jsonl` (200 prompts: 40 each in `simple-chain`, `parallel-fan-out`, `branches`, `timers`, `ambiguous`)\n");
        md.append("- **Failure Dataset:** `eval/failure-scenarios.json` (30 scenarios: 8 `bad-input`, 8 `downstream-timeout`, 7 `activity-bug`, 7 `dependency-down`)\n");
        md.append("- **Generation Prompt Version:** `").append(WorkflowGenerationService.PROMPT_VERSION).append("`\n");
        md.append("- **Failure Analysis Prompt Version:** `").append(FailureAnalysisService.PROMPT_VERSION).append("`\n");
        if (gen != null) {
            md.append("- **Provider / Model:** `").append(gen.provider()).append("` / `").append(gen.model()).append("`\n");
        }
        md.append("\n## Workflow Generation Results\n\n");
        if (gen == null) {
            md.append("No `generation-eval.json` found. Run `ai-eval generate` first.\n\n");
        } else {
            md.append(String.format(
                    "- **Runs:** %d | **First-try valid (mean / min / max):** %.1f%% / %.1f%% / %.1f%% | **Repaired-valid:** %.1f%% | **Combined valid:** %.1f%%%n",
                    gen.runs(),
                    gen.meanFirstTryValidRate() * 100.0,
                    gen.minFirstTryValidRate() * 100.0,
                    gen.maxFirstTryValidRate() * 100.0,
                    gen.meanRepairedValidRate() * 100.0,
                    gen.meanCombinedValidRate() * 100.0));
            md.append(String.format(
                    "- **Average usage per prompt:** %.1f input tokens, %.1f output tokens, %.1f ms%n%n",
                    gen.avgInputTokens(), gen.avgOutputTokens(), gen.avgLatencyMs()));

            md.append("| Category | Attempts | First-Try Valid | Repaired | Invalid | Needs Clarification | Combined Valid Rate |\n");
            md.append("| --- | --- | --- | --- | --- | --- | --- |\n");
            gen.byCategory().forEach((cat, cs) -> md.append(String.format(
                    "| %s | %d | %d | %d | %d | %d | %.1f%% |%n",
                    cat, cs.totalAttempts(), cs.validCount(), cs.repairedCount(),
                    cs.invalidCount(), cs.needsClarificationCount(), cs.combinedValidRate() * 100.0)));
            md.append('\n');
        }

        md.append("## Failure Analysis Accuracy\n\n");
        if (score == null) {
            md.append("Pending human scoring of `results/ai/failure-analysis.csv`.\n\n");
        } else {
            md.append(String.format("**Overall Accuracy:** %.1f%% (%d/%d)%n%n",
                    score.accuracy() * 100.0, score.correctCount(), score.totalCount()));
            md.append("| Category | Total | Correct | Accuracy |\n| --- | --- | --- | --- |\n");
            score.byCategory().forEach((cat, ca) -> md.append(String.format(
                    "| %s | %d | %d | %.1f%% |%n", cat, ca.total(), ca.correct(), ca.accuracy() * 100.0)));
            md.append('\n');
        }

        md.append("## Limitations\n\n");
        md.append("- Ambiguous prompts referencing unregistered activity types are intentionally expected to return `NEEDS_CLARIFICATION` or `INVALID`.\n");
        md.append("- Human review is required on `failure-analysis.csv` before final accuracy reporting.\n\n");

        md.append("## Reproduction\n\n");
        md.append("```bash\n");
        md.append("java -cp \"durableflow-ai-eval/target/*\" io.durableflow.aieval.AiEvalCli generate --provider fake --runs 3 --out results/ai\n");
        md.append("java -cp \"durableflow-ai-eval/target/*\" io.durableflow.aieval.AiEvalCli report --in results/ai --out docs/ai-evaluation.md\n");
        md.append("```\n");
        return md.toString();
    }
}
