package io.durableflow.chaos;

import com.fasterxml.jackson.databind.JsonNode;
import io.durableflow.chaos.fault.FaultContext;
import io.durableflow.chaos.ledger.EffectLedger;
import io.durableflow.chaos.report.ChaosReportGenerator;
import io.durableflow.chaos.report.ChaosSummary;
import io.durableflow.chaos.runner.ChaosPlanner;
import io.durableflow.chaos.runner.ChaosRunResult;
import io.durableflow.chaos.runner.ChaosRunner;
import io.durableflow.chaos.runner.FaultPlan;
import io.durableflow.chaos.worker.ChaosWorkerApp;
import io.durableflow.server.DurableFlowServerApplication;
import io.durableflow.server.grpc.GrpcServerLifecycle;
import io.durableflow.worker.WorkerRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = DurableFlowServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class ChaosDryRunIT {

    static final PostgreSQLContainer<?> ENGINE_DB = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("durableflow")
            .withUsername("durableflow")
            .withPassword("durableflow");

    static final PostgreSQLContainer<?> LEDGER_DB = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("effect_ledger")
            .withUsername("durableflow")
            .withPassword("durableflow");

    static {
        ENGINE_DB.start();
        LEDGER_DB.start();
        Runtime.getRuntime().addShutdownHook(new Thread(ENGINE_DB::stop));
        Runtime.getRuntime().addShutdownHook(new Thread(LEDGER_DB::stop));
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", ENGINE_DB::getJdbcUrl);
        registry.add("spring.datasource.username", ENGINE_DB::getUsername);
        registry.add("spring.datasource.password", ENGINE_DB::getPassword);
        registry.add("durableflow.grpc.port", () -> "0");
        registry.add("durableflow.grpc.poll-timeout-ms", () -> "1000");
        registry.add("durableflow.grpc.poll-interval-ms", () -> "50");
        registry.add("durableflow.security.jwt-secret", () -> "test-jwt-secret-that-is-at-least-32-bytes-long");
        registry.add("durableflow.security.admin-user", () -> "admin");
        registry.add("durableflow.security.admin-password", () -> "admin-pass-123");
        registry.add("management.server.port", () -> "0");
    }

    @LocalServerPort
    private int httpPort;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private GrpcServerLifecycle grpcServerLifecycle;

    @TempDir
    Path tempDir;

    @Test
    void dryRunExecutesWorkloadsVerifiesInvariantsAndGeneratesReport() throws Exception {
        ResponseEntity<JsonNode> loginResp = restTemplate.postForEntity(
                "/api/v1/auth/login",
                Map.of("username", "admin", "password", "admin-pass-123"),
                JsonNode.class);
        String token = loginResp.getBody().get("accessToken").asText();

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> keyResp = restTemplate.exchange(
                "/api/v1/admin/api-keys",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "chaos-it-key", "namespace", "default"), headers),
                JsonNode.class);
        String apiKey = keyResp.getBody().get("apiKey").asText();

        EffectLedger ledger = new EffectLedger(
                LEDGER_DB.getJdbcUrl(), LEDGER_DB.getUsername(), LEDGER_DB.getPassword());
        ledger.ensureSchema();

        try (WorkerRunner worker = WorkerRunner.builder()
                .host("localhost")
                .port(grpcServerLifecycle.getPort())
                .apiKey(apiKey)
                .workerId("chaos-it-worker")
                .concurrency(4)
                .registry(ChaosWorkerApp.buildRegistry(ledger, "chaos-it-worker", 10, 30, 0.1))
                .build()) {
            worker.start();

            ChaosRunner runner = new ChaosRunner(
                    "http://localhost:" + httpPort,
                    ledger,
                    FaultContext.defaults(true),
                    token
            );

            Path outDir = tempDir.resolve("chaos");
            FaultPlan plan1 = ChaosPlanner.planRun(
                    1, 42L, List.of("order-fulfilment"), List.of("kill-worker", "network-delay"), 2);
            FaultPlan plan2 = ChaosPlanner.planRun(
                    2, 42L, List.of("mixed-dag"), List.of("kill-server"), 2);

            ChaosRunResult res1 = runner.executeRun(plan1, 20, outDir);
            ChaosRunResult res2 = runner.executeRun(plan2, 20, outDir);

            assertThat(res1.passed()).isTrue();
            assertThat(res2.passed()).isTrue();
            assertThat(outDir.resolve("run-1.json")).exists();
            assertThat(outDir.resolve("run-2.json")).exists();

            Path reportPath = tempDir.resolve("chaos-report.md");
            ChaosSummary summary = new ChaosReportGenerator().generate(
                    outDir, reportPath, "chaos run --runs 2 --dry-run", "Testcontainers PostgreSQL 16");

            assertThat(summary.totalRuns()).isEqualTo(2);
            assertThat(summary.passedRuns()).isEqualTo(2);
            assertThat(summary.lostSteps()).isZero();
            assertThat(summary.duplicatedEffects()).isZero();
            assertThat(outDir.resolve("summary.json")).exists();
            assertThat(Files.readString(reportPath)).contains("DurableFlow Chaos Report");
        }
    }
}
