package io.durableflow.aieval.generate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class GenerationEvalRunnerTest {

    @TempDir
    Path tempDir;

    @Test
    void datasetHas200PromptsAndFakeEvalProducesReport() {
        GenerationEvalRunner runner = new GenerationEvalRunner(GenerationEvalRunner.createScriptedFakeClient());
        var prompts = runner.loadPrompts();
        assertThat(prompts).hasSize(200);

        Map<String, Long> byCategory = prompts.stream()
                .collect(Collectors.groupingBy(GenerationEvalRunner.EvalPrompt::category, Collectors.counting()));
        assertThat(byCategory)
                .containsEntry("simple-chain", 40L)
                .containsEntry("parallel-fan-out", 40L)
                .containsEntry("branches", 40L)
                .containsEntry("timers", 40L)
                .containsEntry("ambiguous", 40L);

        GenerationEvalReport report = runner.run(2, "fake", "fake-model", tempDir);
        assertThat(report.totalPrompts()).isEqualTo(200);
        assertThat(report.runs()).isEqualTo(2);
        assertThat(report.perRun()).hasSize(2);
        assertThat(tempDir.resolve("generation-eval.json")).exists();
    }
}
