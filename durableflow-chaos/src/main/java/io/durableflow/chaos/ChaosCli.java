package io.durableflow.chaos;

import io.durableflow.chaos.fault.FaultContext;
import io.durableflow.chaos.ledger.EffectLedger;
import io.durableflow.chaos.report.ChaosReportGenerator;
import io.durableflow.chaos.report.ChaosSummary;
import io.durableflow.chaos.runner.ChaosPlanner;
import io.durableflow.chaos.runner.ChaosRunResult;
import io.durableflow.chaos.runner.ChaosRunner;
import io.durableflow.chaos.runner.FaultPlan;
import io.durableflow.chaos.workload.ChaosWorkloads;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * Command-line entry point for {@code durableflow-chaos}.
 */
@Command(
        name = "chaos",
        mixinStandardHelpOptions = true,
        description = "DurableFlow chaos testing harness and report generator",
        subcommands = {ChaosCli.RunCommand.class, ChaosCli.ReportCommand.class}
)
public final class ChaosCli implements Runnable {

    @Override
    public void run() {
        CommandLine.usage(this, System.out);
    }

    public static void main(String[] args) {
        int exitCode = new CommandLine(new ChaosCli()).execute(args);
        System.exit(exitCode);
    }

    @Command(name = "run", description = "Execute randomised seeded chaos runs against a cluster")
    static final class RunCommand implements Callable<Integer> {

        @Option(names = "--runs", defaultValue = "20", description = "Number of chaos runs")
        int runs;

        @Option(names = "--profile", defaultValue = "standard", description = "Preset profile: standard or smoke")
        String profile;

        @Option(names = "--workloads", defaultValue = "all", description = "Comma-separated workloads or 'all'")
        String workloads;

        @Option(names = "--faults", defaultValue = "all", description = "Comma-separated faults or 'all'")
        String faults;

        @Option(names = "--seed", defaultValue = "42", description = "Base random seed")
        long seed;

        @Option(names = "--parallelism", defaultValue = "1", description = "Concurrent run parallelism")
        int parallelism;

        @Option(names = "--workflows-per-run", defaultValue = "20", description = "Workflows started per run")
        int workflowsPerRun;

        @Option(names = "--settle-timeout", defaultValue = "60", description = "Settle timeout in seconds")
        int settleTimeoutSeconds;

        @Option(names = "--dry-run", defaultValue = "false", description = "Log faults without killing containers")
        boolean dryRun;

        @Option(names = "--server-url", defaultValue = "http://localhost:8080", description = "DurableFlow REST URL")
        String serverUrl;

        @Option(names = "--username", defaultValue = "${DURABLEFLOW_ADMIN_USER:-admin}", description = "REST auth username")
        String username;

        @Option(names = "--password", defaultValue = "${DURABLEFLOW_ADMIN_PASSWORD:-}", description = "REST auth password")
        String password;

        @Option(names = "--ledger-url",
                defaultValue = "jdbc:postgresql://localhost:5433/effect_ledger",
                description = "EffectLedger PostgreSQL JDBC URL")
        String ledgerUrl;

        @Option(names = "--ledger-user", defaultValue = "durableflow")
        String ledgerUser;

        @Option(names = "--ledger-password", defaultValue = "durableflow")
        String ledgerPassword;

        @Option(names = "--out", defaultValue = "results/chaos", description = "Output directory for run-*.json")
        Path outDir;

        @Override
        public Integer call() {
            int effectiveRuns = "smoke".equalsIgnoreCase(profile) ? Math.min(runs, 20) : runs;
            int effectiveWorkflows = "smoke".equalsIgnoreCase(profile) ? Math.min(workflowsPerRun, 5) : workflowsPerRun;

            List<String> workloadList = "all".equalsIgnoreCase(workloads)
                    ? ChaosWorkloads.names()
                    : Arrays.stream(workloads.split(",")).map(String::trim).toList();
            List<String> faultList = "all".equalsIgnoreCase(faults)
                    ? ChaosRunner.allFaultNames()
                    : Arrays.stream(faults.split(",")).map(String::trim).toList();

            EffectLedger ledger = new EffectLedger(ledgerUrl, ledgerUser, ledgerPassword);
            ledger.ensureSchema();

            ChaosRunner runner = new ChaosRunner(serverUrl, ledger, FaultContext.defaults(dryRun));
            if (password != null && !password.isBlank()) {
                runner.login(username, password);
            }

            int failures = 0;
            for (int i = 1; i <= effectiveRuns; i++) {
                FaultPlan plan = ChaosPlanner.planRun(i, seed, workloadList, faultList, effectiveWorkflows);
                ChaosRunResult result = runner.executeRun(plan, settleTimeoutSeconds, outDir);
                if (!result.passed()) {
                    failures++;
                }
            }
            return failures == 0 ? 0 : 1;
        }
    }

    @Command(name = "report", description = "Aggregate run-*.json files into summary.json and markdown report")
    static final class ReportCommand implements Callable<Integer> {

        @Option(names = "--in", defaultValue = "results/chaos", description = "Input directory containing run-*.json")
        Path inDir;

        @Option(names = "--out", defaultValue = "docs/chaos-report.md", description = "Output markdown report path")
        Path outFile;

        @Option(names = "--cmd", defaultValue = "chaos report", description = "Command line recorded in report")
        String commandLine;

        @Option(names = "--env", defaultValue = "Docker Compose (PostgreSQL 16, Java 21)",
                description = "Environment description recorded in report")
        String environment;

        @Override
        public Integer call() {
            ChaosSummary summary = new ChaosReportGenerator().generate(inDir, outFile, commandLine, environment);
            System.out.printf("Generated report: %d runs (%d passed, %d failed)%n",
                    summary.totalRuns(), summary.passedRuns(), summary.failedRuns());
            return 0;
        }
    }
}
