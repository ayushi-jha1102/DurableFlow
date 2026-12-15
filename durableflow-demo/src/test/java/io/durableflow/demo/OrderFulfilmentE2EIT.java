package io.durableflow.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.engine.decider.ActivityStatus;
import io.durableflow.engine.decider.Decider;
import io.durableflow.engine.decider.ExecutionState;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.EventSerializer;
import io.durableflow.model.event.HistoryEvent;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = DurableFlowServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class OrderFulfilmentE2EIT {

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
    void orderFulfilmentWorkflowCompletesAndReplaysDeterministically() throws Exception {
        WorkflowDefinition definition;
        try (InputStream is = getClass().getResourceAsStream("/order-fulfilment.json")) {
            assertThat(is).isNotNull();
            definition = objectMapper.readValue(is, WorkflowDefinition.class);
        }

        // 1. Register workflow definition via REST
        ResponseEntity<WorkflowDefinition> defResponse = restTemplate.postForEntity(
                "/api/v1/definitions", definition, WorkflowDefinition.class);
        assertThat(defResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        WorkflowDefinition registeredDef = defResponse.getBody();
        assertThat(registeredDef).isNotNull();
        assertThat(registeredDef.version()).isEqualTo(1);

        // 2. Start in-process workers over gRPC
        FakePaymentService paymentService = new FakePaymentService();
        OrderFulfilmentActivities activities = new OrderFulfilmentActivities(paymentService);

        try (WorkerRunner worker = WorkerRunner.builder()
                .host("localhost")
                .port(grpcServerLifecycle.getPort())
                .workerId("e2e-worker")
                .concurrency(2)
                .registry(activities.toRegistry())
                .build()) {
            worker.start();

            // 3. Start execution via REST
            JsonNode input = objectMapper.createObjectNode()
                    .put("orderId", "ord-9001")
                    .put("sku", "WIDGET-42")
                    .put("amountCents", 4999);
            ResponseEntity<StartExecutionResponse> startResponse = restTemplate.postForEntity(
                    "/api/v1/executions",
                    new StartExecutionRequest("order-fulfilment", input),
                    StartExecutionResponse.class);
            assertThat(startResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            assertThat(startResponse.getBody()).isNotNull();
            UUID executionId = startResponse.getBody().executionId();

            // 4. Poll REST API until execution reaches COMPLETED
            JsonNode executionJson = awaitCompletion(executionId, Duration.ofSeconds(15));
            assertThat(executionJson.get("status").asText()).isEqualTo("COMPLETED");
            assertThat(paymentService.recordedChargeCount()).isEqualTo(1);

            // 5. Fetch history via REST and verify deterministic replay reproduces final state
            ResponseEntity<JsonNode> historyResponse = restTemplate.getForEntity(
                    "/api/v1/executions/{id}/history", JsonNode.class, executionId);
            assertThat(historyResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode historyArray = historyResponse.getBody();
            assertThat(historyArray).isNotNull();
            assertThat(historyArray.isArray()).isTrue();
            assertThat(historyArray.size()).isGreaterThanOrEqualTo(14);

            EventSerializer serializer = new EventSerializer(objectMapper);
            List<HistoryEvent> events = new ArrayList<>();
            for (JsonNode entry : historyArray) {
                String type = entry.get("type").asText();
                String payloadJson = objectMapper.writeValueAsString(entry.get("payload"));
                events.add(serializer.deserialize(type, payloadJson));
            }

            ExecutionState replayed = Decider.replay(registeredDef, events);
            assertThat(replayed.status()).isEqualTo(ExecutionStatus.COMPLETED);
            assertThat(replayed.activityStatuses())
                    .containsEntry("reserve-stock", ActivityStatus.COMPLETED)
                    .containsEntry("charge-payment", ActivityStatus.COMPLETED)
                    .containsEntry("ship-order", ActivityStatus.COMPLETED)
                    .containsEntry("notify-customer", ActivityStatus.COMPLETED);
            assertThat(replayed.workflowResult()).isEqualTo(executionJson.get("result"));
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
