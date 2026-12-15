package io.durableflow.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.server.DurableFlowServerApplication;
import io.durableflow.server.grpc.GrpcServerLifecycle;
import io.durableflow.server.rest.StartExecutionRequest;
import io.durableflow.server.rest.StartExecutionResponse;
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

import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = DurableFlowServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class ApprovalWorkflowE2EIT {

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
        registry.add("durableflow.scheduler.timer-poll-ms", () -> "100");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private GrpcServerLifecycle grpcServerLifecycle;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void approvalWorkflowWithTimerSignalAndChildWorkflowCompletes() throws Exception {
        WorkflowDefinition childDef = loadDefinition("/order-fulfilment.json");
        WorkflowDefinition parentDef = loadDefinition("/approval-fulfilment.json");

        assertThat(restTemplate.postForEntity("/api/v1/definitions", childDef, WorkflowDefinition.class)
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(restTemplate.postForEntity("/api/v1/definitions", parentDef, WorkflowDefinition.class)
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);

        FakePaymentService paymentService = new FakePaymentService();
        OrderFulfilmentActivities activities = new OrderFulfilmentActivities(paymentService);

        try (WorkerRunner worker = WorkerRunner.builder()
                .host("localhost")
                .port(grpcServerLifecycle.getPort())
                .workerId("approval-e2e-worker")
                .concurrency(2)
                .heartbeatIntervalMs(200)
                .registry(activities.toRegistry())
                .build()) {
            worker.start();

            JsonNode input = objectMapper.createObjectNode()
                    .put("orderId", "ord-appr-1")
                    .put("sku", "WIDGET-99")
                    .put("amountCents", 7500);

            ResponseEntity<StartExecutionResponse> startResp = restTemplate.postForEntity(
                    "/api/v1/executions",
                    new StartExecutionRequest("approval-fulfilment", input),
                    StartExecutionResponse.class);
            assertThat(startResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            UUID executionId = startResp.getBody().executionId();

            // Wait for 1s cool-off timer to fire
            Thread.sleep(1_400);

            // Deliver external manager_approved signal
            ResponseEntity<Void> signalResp = restTemplate.postForEntity(
                    "/api/v1/executions/{id}/signals/manager_approved",
                    objectMapper.createObjectNode().put("approvedBy", "alice"),
                    Void.class,
                    executionId);
            assertThat(signalResp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

            JsonNode completed = awaitCompletion(executionId, Duration.ofSeconds(15));
            assertThat(completed.get("status").asText()).isEqualTo("COMPLETED");
            assertThat(paymentService.recordedChargeCount()).isEqualTo(1);

            // Verify Actuator health and Prometheus metrics endpoints
            ResponseEntity<String> healthResp = restTemplate.getForEntity("/actuator/health", String.class);
            assertThat(healthResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(healthResp.getBody()).contains("UP");

            ResponseEntity<String> promResp = restTemplate.getForEntity("/actuator/prometheus", String.class);
            assertThat(promResp.getStatusCode())
                    .as("Prometheus scrape response body: %s", promResp.getBody())
                    .isEqualTo(HttpStatus.OK);
            assertThat(promResp.getBody()).contains("durableflow_executions_started");
        }
    }

    private WorkflowDefinition loadDefinition(String resource) throws Exception {
        try (InputStream is = getClass().getResourceAsStream(resource)) {
            assertThat(is).isNotNull();
            return objectMapper.readValue(is, WorkflowDefinition.class);
        }
    }

    private JsonNode awaitCompletion(UUID executionId, Duration timeout) throws InterruptedException {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            ResponseEntity<JsonNode> resp = restTemplate.getForEntity(
                    "/api/v1/executions/{id}", JsonNode.class, executionId);
            if (resp.getStatusCode() == HttpStatus.OK && resp.getBody() != null) {
                String status = resp.getBody().get("status").asText();
                if ("COMPLETED".equals(status) || "FAILED".equals(status)) {
                    return resp.getBody();
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Execution " + executionId + " did not complete within " + timeout);
    }
}
