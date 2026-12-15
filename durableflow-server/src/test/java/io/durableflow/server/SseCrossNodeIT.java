package io.durableflow.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.orchestrator.WorkflowDefinitionRepository;
import io.durableflow.engine.orchestrator.WorkflowExecution;
import io.durableflow.engine.taskqueue.QueuedTask;
import io.durableflow.engine.taskqueue.TaskQueue;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.server.security.JwtService;
import io.durableflow.server.security.Role;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class SseCrossNodeIT {

    private static final String JWT_SECRET = "test-jwt-secret-that-is-at-least-32-bytes-long";

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("durableflow")
            .withUsername("durableflow")
            .withPassword("durableflow");

    static {
        POSTGRES.start();
        Runtime.getRuntime().addShutdownHook(new Thread(POSTGRES::stop));
    }

    @Test
    void eventCommittedOnNodeAReachesSseClientConnectedToNodeBAndResumesFromLastEventId() throws Exception {
        try (ConfigurableApplicationContext nodeA = startNode();
             ConfigurableApplicationContext nodeB = startNode()) {

            int portB = Integer.parseInt(nodeB.getEnvironment().getProperty("local.server.port"));
            JwtService jwtB = nodeB.getBean(JwtService.class);
            String tokenDefault = jwtB.issueToken("admin", Role.ADMIN, "default");

            WorkflowDefinitionRepository defRepoA = nodeA.getBean(WorkflowDefinitionRepository.class);
            OrchestrationService orchA = nodeA.getBean(OrchestrationService.class);
            TaskQueue queueA = nodeA.getBean(TaskQueue.class);
            ObjectMapper mapper = nodeA.getBean(ObjectMapper.class);

            String defName = "sse-wf-" + UUID.randomUUID();
            defRepoA.register("default", WorkflowDefinition.builder(defName).activity("a1", "reserve-stock").build(),
                    Set.of("reserve-stock"));

            WorkflowExecution exec = orchA.startExecution("default", defName, mapper.createObjectNode());

            // Connect SSE client to Node B with Last-Event-ID: 1 (so seq 2 replays and seq 3+ arrives live)
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest sseReq = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + portB + "/api/v1/executions/" + exec.id() + "/stream"))
                    .header("Authorization", "Bearer " + tokenDefault)
                    .header("Last-Event-ID", "1")
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();

            CompletableFuture<List<String>> receivedFuture = CompletableFuture.supplyAsync(() -> {
                try {
                    HttpResponse<java.io.InputStream> resp =
                            client.send(sseReq, HttpResponse.BodyHandlers.ofInputStream());
                    assertThat(resp.statusCode()).isEqualTo(200);
                    List<String> lines = new java.util.ArrayList<>();
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (line.startsWith("data:") || line.startsWith("id:")) {
                                lines.add(line);
                                if (line.contains("WorkflowCompleted")) {
                                    break;
                                }
                            }
                        }
                    }
                    return lines;
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            Thread.sleep(500);
            // Mutate execution on Node A -> pg_notify -> Node B SSE stream
            QueuedTask task = queueA.poll("default", List.of("reserve-stock"), "w1", Duration.ofSeconds(30))
                    .orElseThrow();
            orchA.onActivityStarted(task.executionId(), task.activityId(), task.attempt(), "w1");
            orchA.onActivityCompleted(task.id(), mapper.createObjectNode().put("ok", true));

            List<String> sseLines = receivedFuture.get(10, TimeUnit.SECONDS);
            assertThat(sseLines).anyMatch(l -> l.equals("id:2"));
            assertThat(sseLines).anyMatch(l -> l.contains("WorkflowCompleted"));
            assertThat(sseLines).noneMatch(l -> l.equals("id:1"));

            // Client in another namespace gets 404 (cannot subscribe to default namespace execution)
            String tokenOtherNs = jwtB.issueToken("other", Role.VIEWER, "other-ns");
            HttpResponse<String> crossNs = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + portB + "/api/v1/executions/" + exec.id() + "/stream"))
                            .header("Authorization", "Bearer " + tokenOtherNs)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(crossNs.statusCode()).isEqualTo(404);
        }
    }

    private static ConfigurableApplicationContext startNode() {
        return new SpringApplicationBuilder(DurableFlowServerApplication.class)
                .run(
                        "--server.port=0",
                        "--management.server.port=0",
                        "--durableflow.grpc.port=0",
                        "--durableflow.security.jwt-secret=" + JWT_SECRET,
                        "--durableflow.security.admin-user=admin",
                        "--durableflow.security.admin-password=admin-pass-123",
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword()
                );
    }
}
