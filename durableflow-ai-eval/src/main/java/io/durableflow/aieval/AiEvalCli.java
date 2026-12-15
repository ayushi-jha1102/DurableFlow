package io.durableflow.aieval;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.ai.config.AiProperties;
import io.durableflow.ai.llm.AnthropicLlmClient;
import io.durableflow.ai.llm.InMemoryAiRateLimiter;
import io.durableflow.ai.llm.LlmClient;
import io.durableflow.ai.llm.OpenAiCompatibleLlmClient;
import io.durableflow.ai.llm.ResilientLlmClient;
import io.durableflow.aieval.analyze.FailureAnalysisEvalRunner;
import io.durableflow.aieval.generate.GenerationEvalRunner;
import io.durableflow.aieval.report.AiEvalReportGenerator;
import io.durableflow.aieval.score.FailureAnalysisScorer;
import io.durableflow.model.event.EventSerializer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.nio.file.Path;
import java.util.concurrent.Callable;

/**
 * CLI entry point for {@code durableflow-ai-eval}.
 */
@Command(
        name = "ai-eval",
        mixinStandardHelpOptions = true,
        description = "Evaluation harness for DurableFlow AI workflow generation and failure analysis",
        subcommands = {
                AiEvalCli.GenerateCommand.class,
                AiEvalCli.AnalyzeCommand.class,
                AiEvalCli.ScoreCommand.class,
                AiEvalCli.ReportCommand.class
        }
)
public final class AiEvalCli implements Runnable {

    @Override
    public void run() {
        CommandLine.usage(this, System.out);
    }

    public static void main(String[] args) {
        int exitCode = new CommandLine(new AiEvalCli()).execute(args);
        System.exit(exitCode);
    }

    static LlmClient buildLlmClient(String provider) {
        ObjectMapper mapper = EventSerializer.createDefaultObjectMapper();
        if ("fake".equalsIgnoreCase(provider)) {
            return GenerationEvalRunner.createScriptedFakeClient();
        }
        String apiKey = System.getenv().getOrDefault("DURABLEFLOW_AI_API_KEY", "");
        String model = System.getenv().getOrDefault("DURABLEFLOW_AI_MODEL",
                "openai".equalsIgnoreCase(provider) ? "gpt-4o" : "claude-3-5-sonnet-latest");
        String baseUrl = System.getenv().getOrDefault("DURABLEFLOW_AI_BASE_URL", "");
        AiProperties props = new AiProperties(
                provider, apiKey, model, baseUrl, 30_000L, 2, 250L, 8_000, 2_048, 60, "", 6379);
        LlmClient raw = "openai".equalsIgnoreCase(provider)
                ? new OpenAiCompatibleLlmClient(props, mapper)
                : new AnthropicLlmClient(props, mapper);
        return new ResilientLlmClient(raw, props, new InMemoryAiRateLimiter(60), new SimpleMeterRegistry());
    }

    @Command(name = "generate", description = "Evaluate AI workflow generation on the 200-prompt dataset")
    static final class GenerateCommand implements Callable<Integer> {

        @Option(names = "--provider", defaultValue = "fake", description = "anthropic | openai | fake")
        String provider;

        @Option(names = "--runs", defaultValue = "3", description = "Number of evaluation passes")
        int runs;

        @Option(names = "--out", defaultValue = "results/ai", description = "Output directory")
        Path outDir;

        @Override
        public Integer call() {
            LlmClient client = buildLlmClient(provider);
            GenerationEvalRunner runner = new GenerationEvalRunner(client);
            String model = "fake".equalsIgnoreCase(provider)
                    ? "fake-model"
                    : System.getenv().getOrDefault("DURABLEFLOW_AI_MODEL", "configured-via-env");
            runner.run(runs, provider, model, outDir);
            return 0;
        }
    }

    @Command(name = "analyze", description = "Run 30 failure scenarios and invoke AI failure analysis")
    static final class AnalyzeCommand implements Callable<Integer> {

        @Option(names = "--provider", defaultValue = "fake", description = "anthropic | openai | fake")
        String provider;

        @Option(names = "--server-url", defaultValue = "http://localhost:8080")
        String serverUrl;

        @Option(names = "--username", defaultValue = "${DURABLEFLOW_ADMIN_USER:-admin}")
        String username;

        @Option(names = "--password", defaultValue = "${DURABLEFLOW_ADMIN_PASSWORD:-}")
        String password;

        @Option(names = "--out", defaultValue = "results/ai", description = "Output directory")
        Path outDir;

        @Override
        public Integer call() {
            FailureAnalysisEvalRunner runner = new FailureAnalysisEvalRunner(
                    serverUrl, username, password, "fake".equalsIgnoreCase(provider));
            runner.run(outDir);
            return 0;
        }
    }

    @Command(name = "score", description = "Score human-labeled results/ai/failure-analysis.csv")
    static final class ScoreCommand implements Callable<Integer> {

        @Option(names = "--in", defaultValue = "results/ai/failure-analysis.csv")
        Path inputCsv;

        @Option(names = "--llm-judge", defaultValue = "false", description = "Also report optional LLM judge column")
        boolean llmJudge;

        @Override
        public Integer call() {
            FailureAnalysisScorer scorer = new FailureAnalysisScorer();
            FailureAnalysisScorer.ScoreSummary summary = scorer.score(inputCsv, llmJudge);
            System.out.printf("Failure analysis accuracy: %.1f%% (%d/%d)%n",
                    summary.accuracy() * 100.0, summary.correctCount(), summary.totalCount());
            return 0;
        }
    }

    @Command(name = "report", description = "Generate results/ai/summary.json and docs/ai-evaluation.md")
    static final class ReportCommand implements Callable<Integer> {

        @Option(names = "--in", defaultValue = "results/ai")
        Path inDir;

        @Option(names = "--out", defaultValue = "docs/ai-evaluation.md")
        Path outFile;

        @Override
        public Integer call() {
            new AiEvalReportGenerator().generate(inDir, outFile);
            return 0;
        }
    }
}
