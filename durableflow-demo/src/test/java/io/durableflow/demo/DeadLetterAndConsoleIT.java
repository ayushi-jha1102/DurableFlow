package io.durableflow.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.server.DurableFlowServerApplication;
import io.durableflow.server.grpc.GrpcServerLifecycle;
import io.durableflow.server.rest.StartExecutionRequest;
import io.durableflow.server.rest.StartExecutionResponse;
import io.durableflow.worker.NonRetryableException;
import io.durableflow.worker.WorkerRunner;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = DurableFlowServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class DeadLetterAndConsoleIT {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("durableflow")
            .withUsername("durableflow")
            .withPassword("durableflow");

    static {
        POSTGRES.start();
        Runtime.getRuntime().addShutdownHook(new Thread(POSTGRES::stop));
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("durableflow.grpc.port", () -> "0");
        registry.add("durableflow.grpc.poll-timeout-ms", () -> "1000");
        registry.add("durableflow.grpc.poll-interval-ms", () -> "50");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private GrpcServerLifecycle grpcServerLifecycle;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void deadLetterReplayAndOperatorConsoleWorkEndToEnd() throws Exception {
        String defName = "dlq-demo-" + UUID.randomUUID();
        WorkflowDefinition def = WorkflowDefinition.builder(defName)
                .activity("charge", "charge-payment")
                .build();

        assertThat(restTemplate.postForEntity("/api/v1/definitions", def, WorkflowDefinition.class)
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);

        AtomicBoolean shouldFail = new AtomicBoolean(true);
        io.durableflow.worker.ActivityRegistry registry = new io.durableflow.worker.ActivityRegistry()
                .register("charge-payment", ctx -> {
                    if (shouldFail.get()) {
                        throw new NonRetryableException("poison card");
                    }
                    return Map.of("charged", true);
                });

        try (WorkerRunner worker = WorkerRunner.builder()
                .host("localhost")
                .port(grpcServerLifecycle.getPort())
                .namespace("ops-ns")
                .workerId("ops-worker")
                .concurrency(1)
                .registry(registry)
                .build()) {
            worker.start();

            ResponseEntity<StartExecutionResponse> startResp = restTemplate.postForEntity(
                    "/api/v1/executions",
                    new StartExecutionRequest(defName, objectMapper.createObjectNode().put("orderId", "dlq-1"), "ops-ns"),
                    StartExecutionResponse.class);
            assertThat(startResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            UUID executionId = startResp.getBody().executionId();

            JsonNode failedExec = awaitStatus(executionId, ExecutionStatus.FAILED, Duration.ofSeconds(10));
            assertThat(failedExec.get("namespace").asText()).isEqualTo("ops-ns");

            // Inspect DLQ
            ResponseEntity<JsonNode> dlqResp = restTemplate.getForEntity(
                    "/api/v1/dlq?namespace=ops-ns", JsonNode.class);
            assertThat(dlqResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(dlqResp.getBody().isArray()).isTrue();
            assertThat(dlqResp.getBody().size()).isGreaterThanOrEqualTo(1);
            String dlqId = dlqResp.getBody().get(0).get("dlqId").asText();

            // Fix worker and replay DLQ task
            shouldFail.set(false);
            ResponseEntity<JsonNode> replayDlqResp = restTemplate.postForEntity(
                    "/api/v1/dlq/{dlqId}/replay", null, JsonNode.class, dlqId);
            assertThat(replayDlqResp.getStatusCode()).isEqualTo(HttpStatus.OK);

            JsonNode completedExec = awaitStatus(executionId, ExecutionStatus.COMPLETED, Duration.ofSeconds(10));
            assertThat(completedExec.get("status").asText()).isEqualTo("COMPLETED");

            // Replay verification endpoint
            ResponseEntity<JsonNode> replayCheckResp = restTemplate.postForEntity(
                    "/api/v1/executions/{id}/replay-check", null, JsonNode.class, executionId);
            assertThat(replayCheckResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(replayCheckResp.getBody().get("deterministic").asBoolean()).isTrue();

            // Operator Console UI endpoint
            ResponseEntity<String> consoleResp = restTemplate.getForEntity("/console", String.class);
            assertThat(consoleResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(consoleResp.getBody()).contains("DurableFlow Operator Console");
        }
    }

    private JsonNode awaitStatus(UUID executionId, ExecutionStatus expected, Duration timeout) throws InterruptedException {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            ResponseEntity<JsonNode> resp = restTemplate.getForEntity(
                    "/api/v1/executions/{id}", JsonNode.class, executionId);
            if (resp.getStatusCode() == HttpStatus.OK && resp.getBody() != null) {
                if (expected.name().equals(resp.getBody().get("status").asText())) {
                    return resp.getBody();
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Execution " + executionId + " did not reach " + expected + " within " + timeout);
    }
}
