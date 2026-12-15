package io.durableflow.aieval.generate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.ai.generate.GenerationResult;
import io.durableflow.ai.generate.GenerationStatus;
import io.durableflow.ai.generate.WorkflowGenerationService;
import io.durableflow.ai.llm.LlmClient;
import io.durableflow.ai.llm.LlmRequest;
import io.durableflow.ai.llm.LlmResponse;
import io.durableflow.ai.validation.WorkflowJsonValidator;
import io.durableflow.model.event.EventSerializer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Evaluates {@link WorkflowGenerationService} across the 200-prompt dataset and writes
 * {@code generation-eval.json}.
 */
public final class GenerationEvalRunner {

    public record EvalPrompt(String id, String category, String prompt) {
    }

    private final LlmClient llmClient;
    private final ObjectMapper objectMapper = EventSerializer.createDefaultObjectMapper();

    public GenerationEvalRunner(LlmClient llmClient) {
        this.llmClient = Objects.requireNonNull(llmClient);
    }

    public GenerationEvalReport run(int runs, String provider, String model, Path outDir) {
        if (runs < 1) {
            throw new IllegalArgumentException("runs must be >= 1");
        }
        Set<String> allowedTypes = loadActivityTypes();
        List<EvalPrompt> prompts = loadPrompts();

        WorkflowGenerationService service = new WorkflowGenerationService(
                llmClient, new WorkflowJsonValidator(objectMapper), new SimpleMeterRegistry());

        List<GenerationEvalReport.RunStats> perRun = new ArrayList<>();
        Map<String, int[]> catTotals = new LinkedHashMap<>();
        List<GenerationEvalReport.FailureRecord> failures = new ArrayList<>();

        long totalInputTokens = 0L;
        long totalOutputTokens = 0L;
        long totalLatencyMs = 0L;
        int totalExecutions = 0;

        for (int r = 1; r <= runs; r++) {
            int valid = 0;
            int repaired = 0;
            int invalid = 0;
            int clar = 0;

            for (EvalPrompt p : prompts) {
                GenerationResult res = service.generate("eval", p.prompt(), allowedTypes);
                totalExecutions++;
                totalInputTokens += res.usage().inputTokens();
                totalOutputTokens += res.usage().outputTokens();
                totalLatencyMs += res.usage().latencyMs();

                int[] cc = catTotals.computeIfAbsent(p.category(), k -> new int[5]);
                cc[0]++;

                switch (res.status()) {
                    case VALID -> {
                        valid++;
                        cc[1]++;
                    }
                    case REPAIRED -> {
                        repaired++;
                        cc[2]++;
                    }
                    case INVALID -> {
                        invalid++;
                        cc[3]++;
                        failures.add(new GenerationEvalReport.FailureRecord(
                                r, p.id(), p.category(), res.status().name(), res.errors()));
                    }
                    case NEEDS_CLARIFICATION -> {
                        clar++;
                        cc[4]++;
                        failures.add(new GenerationEvalReport.FailureRecord(
                                r, p.id(), p.category(), res.status().name(), List.of(res.explanation())));
                    }
                }
            }

            double n = prompts.size();
            perRun.add(new GenerationEvalReport.RunStats(
                    r, valid, repaired, invalid, clar,
                    valid / n, repaired / n, (valid + repaired) / n));
        }

        double meanFirst = perRun.stream().mapToDouble(GenerationEvalReport.RunStats::firstTryValidRate).average().orElse(0.0);
        double minFirst = perRun.stream().mapToDouble(GenerationEvalReport.RunStats::firstTryValidRate).min().orElse(0.0);
        double maxFirst = perRun.stream().mapToDouble(GenerationEvalReport.RunStats::firstTryValidRate).max().orElse(0.0);
        double meanRepaired = perRun.stream().mapToDouble(GenerationEvalReport.RunStats::repairedValidRate).average().orElse(0.0);
        double meanCombined = perRun.stream().mapToDouble(GenerationEvalReport.RunStats::combinedValidRate).average().orElse(0.0);

        Map<String, GenerationEvalReport.CategoryStats> byCategory = new LinkedHashMap<>();
        catTotals.forEach((cat, c) -> byCategory.put(cat, new GenerationEvalReport.CategoryStats(
                c[0], c[1], c[2], c[3], c[4],
                c[0] == 0 ? 0.0 : (double) c[1] / c[0],
                c[0] == 0 ? 0.0 : (double) (c[1] + c[2]) / c[0])));

        GenerationEvalReport report = new GenerationEvalReport(
                Instant.now(),
                provider,
                model,
                WorkflowGenerationService.PROMPT_VERSION,
                prompts.size(),
                runs,
                meanFirst,
                minFirst,
                maxFirst,
                meanRepaired,
                meanCombined,
                totalExecutions == 0 ? 0.0 : (double) totalInputTokens / totalExecutions,
                totalExecutions == 0 ? 0.0 : (double) totalOutputTokens / totalExecutions,
                totalExecutions == 0 ? 0.0 : (double) totalLatencyMs / totalExecutions,
                perRun,
                byCategory,
                failures
        );

        try {
            Files.createDirectories(outDir);
            objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValue(outDir.resolve("generation-eval.json").toFile(), report);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to write generation-eval.json", e);
        }
        return report;
    }

    public List<EvalPrompt> loadPrompts() {
        List<EvalPrompt> list = new ArrayList<>();
        try (InputStream is = getClass().getResourceAsStream("/eval/generation-prompts.jsonl");
             BufferedReader reader = new BufferedReader(new InputStreamReader(
                     Objects.requireNonNull(is, "Missing /eval/generation-prompts.jsonl"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    list.add(objectMapper.readValue(line, EvalPrompt.class));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load generation-prompts.jsonl", e);
        }
        return list;
    }

    public Set<String> loadActivityTypes() {
        Set<String> types = new LinkedHashSet<>();
        try (InputStream is = getClass().getResourceAsStream("/eval/activity-types.json")) {
            JsonNode arr = objectMapper.readTree(Objects.requireNonNull(is, "Missing /eval/activity-types.json"));
            for (JsonNode n : arr) {
                types.add(n.get("type").asText());
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load activity-types.json", e);
        }
        return types;
    }

    /**
     * Deterministic fake {@link LlmClient} for CI and unit tests.
     */
    public static LlmClient createScriptedFakeClient() {
        return new LlmClient() {
            @Override
            public LlmResponse complete(LlmRequest request) {
                String p = request.userPrompt().toLowerCase();
                if (p.contains("usual thing") || p.contains("quantum") || p.contains("something")
                        || p.contains("mood") || p.contains("zero steps") || p.contains("empty dag")) {
                    return new LlmResponse(
                            "{\"needsClarification\":true,\"explanation\":\"Ambiguous or unsupported workflow\"}",
                            40, 15, "fake-model", 2L);
                }
                String json = """
                        {
                          "name": "eval-workflow",
                          "version": 1,
                          "activities": [
                            {"id": "step1", "type": "validate-input"},
                            {"id": "step2", "type": "notify-customer", "dependsOn": ["step1"]}
                          ]
                        }
                        """;
                return new LlmResponse(json, 60, 35, "fake-model", 4L);
            }

            @Override
            public boolean isConfigured() {
                return true;
            }

            @Override
            public String providerName() {
                return "fake";
            }
        };
    }
}
