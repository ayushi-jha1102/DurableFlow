package io.durableflow.aieval.score;

import io.durableflow.aieval.generate.GenerationEvalRunner;
import io.durableflow.aieval.report.AiEvalReportGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FailureAnalysisScorerTest {

    @TempDir
    Path tempDir;

    @Test
    void refusesBlankCorrectCellsAndScoresWhenComplete() throws Exception {
        Path unscored = tempDir.resolve("unscored.csv");
        Files.writeString(unscored, """
                scenarioId,category,trueCause,rootCauseSummary,suggestedFix,categoryPredicted,confidence,correct,notes
                bi-01,bad-input,"Missing field","Missing field","Validate",BAD_INPUT,HIGH,,
                """);

        FailureAnalysisScorer scorer = new FailureAnalysisScorer();
        assertThatThrownBy(() -> scorer.score(unscored, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unscored 'correct' cell");

        Path scored = tempDir.resolve("failure-analysis.csv");
        Files.writeString(scored, """
                scenarioId,category,trueCause,rootCauseSummary,suggestedFix,categoryPredicted,confidence,correct,notes
                bi-01,bad-input,"Missing field","Missing field","Validate",BAD_INPUT,HIGH,yes,ok
                dt-01,downstream-timeout,"Timeout","Bug","Fix",ACTIVITY_BUG,LOW,no,wrong
                """);

        FailureAnalysisScorer.ScoreSummary summary = scorer.score(scored, false);
        assertThat(summary.totalCount()).isEqualTo(2);
        assertThat(summary.correctCount()).isEqualTo(1);
        assertThat(summary.accuracy()).isEqualTo(0.5);

        new GenerationEvalRunner(GenerationEvalRunner.createScriptedFakeClient())
                .run(1, "fake", "fake-model", tempDir);
        Path report = tempDir.resolve("ai-evaluation.md");
        new AiEvalReportGenerator().generate(tempDir, report);
        assertThat(tempDir.resolve("summary.json")).exists();
        assertThat(Files.readString(report)).contains("DurableFlow AI Evaluation Report");
    }
}
