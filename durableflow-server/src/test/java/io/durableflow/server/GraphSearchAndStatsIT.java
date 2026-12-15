package io.durableflow.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.sun.net.httpserver.HttpServer;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.taskqueue.QueuedTask;
import io.durableflow.engine.taskqueue.TaskQueue;
import io.durableflow.model.definition.ActivityCondition;
import io.durableflow.model.definition.ConditionOperator;
import io.durableflow.model.definition.RetryPolicy;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.server.rest.StartExecutionRequest;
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

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = DurableFlowServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class GraphSearchAndStatsIT {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("durableflow")
            .withUsername("durableflow")
            .withPassword("durableflow");

    static final HttpServer MOCK_PROMETHEUS;

    static {
        POSTGRES.start();
        Runtime.getRuntime().addShutdownHook(new Thread(POSTGRES::stop));
        try {
            MOCK_PROMETHEUS = HttpServer.create(new InetSocketAddress(0), 0);
            MOCK_PROMETHEUS.createContext("/api/v1/query", exchange -> {
                String json = "{\"status\":\"success\",\"data\":{\"resultType\":\"vector\","
                        + "\"result\":[{\"value\":[1700000000,\"4.5\"]}]}}";
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            });
            MOCK_PROMETHEUS.start();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("durableflow.grpc.port", () -> "0");
        registry.add("durableflow.security.jwt-secret", () -> "test-jwt-secret-that-is-at-least-32-bytes-long");
        registry.add("durableflow.security.admin-user", () -> "admin");
        registry.add("durableflow.security.admin-password", () -> "admin-pass-123");
        registry.add("durableflow.prometheus.url", () -> "http://localhost:" + MOCK_PROMETHEUS.getAddress().getPort());
        registry.add("management.server.port", () -> "0");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private TaskQueue taskQueue;

    @Autowired
    private OrchestrationService orchestrationService;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void returnsGraphNodeStatesSearchFiltersAndClusterStats() {
        HttpHeaders headers = authHeaders(login("admin", "admin-pass-123"));

        String actType = "reserve-stock";
        WorkflowDefinition def = WorkflowDefinition.builder("graph-wf-" + UUID.randomUUID())
                .activity("s1", actType)
                .activity("skipped-step", actType, a -> a
                        .dependsOn("s1")
                        .condition(new ActivityCondition("s1", "go", ConditionOperator.EQUALS, BooleanNode.TRUE)))
                .activity("fail-step", actType, a -> a
                        .dependsOn("skipped-step")
                        .retryPolicy(RetryPolicy.builder().maxAttempts(2).initialIntervalMs(0).build()))
                .build();

        restTemplate.exchange("/api/v1/definitions", HttpMethod.POST, new HttpEntity<>(def, headers), String.class);
        ResponseEntity<JsonNode> startResp = restTemplate.exchange(
                "/api/v1/executions",
                HttpMethod.POST,
                new HttpEntity<>(new StartExecutionRequest(def.name(), objectMapper.createObjectNode()), headers),
                JsonNode.class);
        String execId = startResp.getBody().get("executionId").asText();

        // Complete s1 with go=false -> skipped-step is SKIPPED, fail-step is SCHEDULED
        QueuedTask t1 = taskQueue.poll(List.of(actType), "w1").orElseThrow();
        orchestrationService.onActivityStarted(t1.executionId(), t1.activityId(), t1.attempt(), "w1");
        orchestrationService.onActivityCompleted(t1.id(), objectMapper.createObjectNode().put("go", false));

        // Fail fail-step attempt 1 retryably -> re-scheduled attempt 2
        QueuedTask t2 = taskQueue.poll(List.of(actType), "w1").orElseThrow();
        orchestrationService.onActivityStarted(t2.executionId(), t2.activityId(), t2.attempt(), "w1");
        orchestrationService.onActivityFailed(t2.id(), "transient", true);

        // Claim and start attempt 2 so fail-step is RUNNING
        QueuedTask t2Retry = taskQueue.poll(List.of(actType), "w1").orElseThrow();
        orchestrationService.onActivityStarted(
                t2Retry.executionId(), t2Retry.activityId(), t2Retry.attempt(), "w1");

        ResponseEntity<JsonNode> graphResp = restTemplate.exchange(
                "/api/v1/executions/" + execId + "/graph", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(graphResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode nodes = graphResp.getBody().get("nodes");
        assertThat(nodes).hasSize(3);
        assertThat(nodes.get(0).get("status").asText()).isEqualTo("COMPLETED");
        assertThat(nodes.get(1).get("status").asText()).isEqualTo("SKIPPED");
        assertThat(nodes.get(2).get("status").asText()).isEqualTo("RUNNING");
        assertThat(nodes.get(2).get("attempts").asInt()).isEqualTo(2);

        // Search by prefix q and status=RUNNING
        ResponseEntity<JsonNode> searchResp = restTemplate.exchange(
                "/api/v1/executions?status=RUNNING&q=" + execId.substring(0, 8),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                JsonNode.class);
        assertThat(searchResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(searchResp.getBody()).hasSize(1);

        // Cluster stats with mock Prometheus
        ResponseEntity<JsonNode> statsResp = restTemplate.exchange(
                "/api/v1/cluster/stats", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(statsResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(statsResp.getBody().get("source").asText()).isEqualTo("prometheus");
        assertThat(statsResp.getBody().get("throughputWorkflowsPerSec").asDouble()).isEqualTo(4.5);
    }

    private String login(String username, String password) {
        ResponseEntity<JsonNode> resp = restTemplate.postForEntity(
                "/api/v1/auth/login", Map.of("username", username, "password", password), JsonNode.class);
        return resp.getBody().get("accessToken").asText();
    }

    private static HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
