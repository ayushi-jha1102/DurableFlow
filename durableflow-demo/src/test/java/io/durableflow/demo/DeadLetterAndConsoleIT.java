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
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
        registry.add("durableflow.security.jwt-secret", () -> "test-jwt-secret-that-is-at-least-32-bytes-long");
        registry.add("durableflow.security.admin-user", () -> "admin");
        registry.add("durableflow.security.admin-password", () -> "admin-pass-123");
        registry.add("management.server.port", () -> "0");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private GrpcServerLifecycle grpcServerLifecycle;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void deadLetterReplayAndOperatorConsoleWorkEndToEnd() throws Exception {
        String adminToken = login("admin", "admin-pass-123");
        HttpHeaders adminHeaders = authHeaders(adminToken);

        // Create an ADMIN user in ops-ns and a worker API key in ops-ns
        restTemplate.exchange(
                "/api/v1/admin/users",
                HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "username", "ops-admin",
                        "password", "ops-pass-123",
                        "role", "ADMIN",
                        "namespace", "ops-ns"), adminHeaders),
                JsonNode.class);

        String opsToken = login("ops-admin", "ops-pass-123");
        HttpHeaders opsHeaders = authHeaders(opsToken);
        String opsApiKey = createApiKey(adminHeaders, "ops-worker-key", "ops-ns");

        String defName = "dlq-demo-" + UUID.randomUUID();
        WorkflowDefinition def = WorkflowDefinition.builder(defName)
                .activity("charge", "charge-payment")
                .build();

        assertThat(restTemplate.exchange(
                "/api/v1/definitions", HttpMethod.POST, new HttpEntity<>(def, opsHeaders), WorkflowDefinition.class)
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
                .apiKey(opsApiKey)
                .workerId("ops-worker")
                .concurrency(1)
                .registry(registry)
                .build()) {
            worker.start();

            ResponseEntity<StartExecutionResponse> startResp = restTemplate.exchange(
                    "/api/v1/executions",
                    HttpMethod.POST,
                    new HttpEntity<>(new StartExecutionRequest(
                            defName, objectMapper.createObjectNode().put("orderId", "dlq-1"), "ops-ns"), opsHeaders),
                    StartExecutionResponse.class);
            assertThat(startResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            UUID executionId = startResp.getBody().executionId();

            JsonNode failedExec = awaitStatus(executionId, ExecutionStatus.FAILED, opsHeaders, Duration.ofSeconds(10));
            assertThat(failedExec.get("namespace").asText()).isEqualTo("ops-ns");

            // Inspect DLQ
            ResponseEntity<JsonNode> dlqResp = restTemplate.exchange(
                    "/api/v1/dlq", HttpMethod.GET, new HttpEntity<>(opsHeaders), JsonNode.class);
            assertThat(dlqResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(dlqResp.getBody().isArray()).isTrue();
            assertThat(dlqResp.getBody().size()).isGreaterThanOrEqualTo(1);
            String dlqId = dlqResp.getBody().get(0).get("dlqId").asText();

            // Fix worker and replay DLQ task
            shouldFail.set(false);
            ResponseEntity<JsonNode> replayDlqResp = restTemplate.exchange(
                    "/api/v1/dlq/{dlqId}/replay", HttpMethod.POST, new HttpEntity<>(opsHeaders), JsonNode.class, dlqId);
            assertThat(replayDlqResp.getStatusCode()).isEqualTo(HttpStatus.OK);

            JsonNode completedExec = awaitStatus(executionId, ExecutionStatus.COMPLETED, opsHeaders, Duration.ofSeconds(10));
            assertThat(completedExec.get("status").asText()).isEqualTo("COMPLETED");

            // Replay verification endpoint
            ResponseEntity<JsonNode> replayCheckResp = restTemplate.exchange(
                    "/api/v1/executions/{id}/replay-check",
                    HttpMethod.POST,
                    new HttpEntity<>(opsHeaders),
                    JsonNode.class,
                    executionId);
            assertThat(replayCheckResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(replayCheckResp.getBody().get("deterministic").asBoolean()).isTrue();

            // Operator Console UI endpoint (public SPA shell)
            ResponseEntity<String> consoleResp = restTemplate.getForEntity("/console", String.class);
            assertThat(consoleResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(consoleResp.getBody()).contains("DurableFlow Operator Console");
        }
    }

    private String login(String username, String password) {
        ResponseEntity<JsonNode> resp = restTemplate.postForEntity(
                "/api/v1/auth/login",
                Map.of("username", username, "password", password),
                JsonNode.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return resp.getBody().get("accessToken").asText();
    }

    private String createApiKey(HttpHeaders headers, String name, String namespace) {
        ResponseEntity<JsonNode> resp = restTemplate.exchange(
                "/api/v1/admin/api-keys",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", name, "namespace", namespace), headers),
                JsonNode.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return resp.getBody().get("apiKey").asText();
    }

    private static HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private JsonNode awaitStatus(
            UUID executionId,
            ExecutionStatus expected,
            HttpHeaders headers,
            Duration timeout
    ) throws InterruptedException {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            ResponseEntity<JsonNode> resp = restTemplate.exchange(
                    "/api/v1/executions/{id}",
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    JsonNode.class,
                    executionId);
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
