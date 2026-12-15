package io.durableflow.aieval.analyze;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.EventSerializer;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Executes the 30 failure scenarios against a running DurableFlow stack (or produces deterministic
 * offline fake outputs when {@code --provider fake} is used) and writes {@code failure-analysis.csv}
 * (with an empty {@code correct} column for human scoring) plus {@code failure-analysis-review.md}.
 */
public final class FailureAnalysisEvalRunner {

    public record FailureScenario(String id, String category, String trueCause, String injection) {
    }

    private final String serverUrl;
    private final String username;
    private final String password;
    private final boolean fakeMode;
    private final ObjectMapper objectMapper = EventSerializer.createDefaultObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public FailureAnalysisEvalRunner(String serverUrl, String username, String password, boolean fakeMode) {
        this.serverUrl = serverUrl.replaceAll("/+$", "");
        this.username = username;
        this.password = password;
        this.fakeMode = fakeMode;
    }

    public List<FailureScenario> loadScenarios() {
        try (InputStream is = getClass().getResourceAsStream("/eval/failure-scenarios.json")) {
            return objectMapper.readValue(
                    Objects.requireNonNull(is, "Missing /eval/failure-scenarios.json"),
                    new TypeReference<>() {
                    });
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load failure-scenarios.json", e);
        }
    }

    public void run(Path outDir) {
        List<FailureScenario> scenarios = loadScenarios();
        StringBuilder csv = new StringBuilder(
                "scenarioId,category,trueCause,rootCauseSummary,suggestedFix,categoryPredicted,confidence,correct,notes\n");
        StringBuilder review = new StringBuilder("# Failure Analysis Review\n\n");

        String token = fakeMode ? null : login();
        if (!fakeMode) {
            registerScenarioDefinition(token);
        }

        for (FailureScenario sc : scenarios) {
            String rootCause;
            String suggestedFix;
            String predictedCat;
            String confidence;

            if (fakeMode) {
                predictedCat = sc.category().toUpperCase().replace('-', '_');
                rootCause = "Simulated analysis for " + sc.trueCause();
                suggestedFix = "Apply remediation for " + sc.category();
                confidence = "HIGH";
            } else {
                String execId = startScenarioExecution(token, sc);
                awaitFailure(token, execId, Duration.ofSeconds(45));
                JsonNode analysis = analyzeExecution(token, execId);
                rootCause = analysis.path("rootCause").asText("");
                suggestedFix = analysis.path("suggestedFix").asText("");
                predictedCat = analysis.path("category").asText("UNKNOWN");
                confidence = analysis.path("confidence").asText("LOW");
            }

            csv.append(csvCell(sc.id())).append(',')
                    .append(csvCell(sc.category())).append(',')
                    .append(csvCell(sc.trueCause())).append(',')
                    .append(csvCell(rootCause)).append(',')
                    .append(csvCell(suggestedFix)).append(',')
                    .append(csvCell(predictedCat)).append(',')
                    .append(csvCell(confidence)).append(',')
                    .append(',') // Leave 'correct' EMPTY for human yes/no scoring
                    .append('\n');

            review.append("## ").append(sc.id()).append(" (").append(sc.category()).append(")\n")
                    .append("- **True Cause:** ").append(sc.trueCause()).append('\n')
                    .append("- **Predicted Category:** ").append(predictedCat)
                    .append(" (").append(confidence).append(")\n")
                    .append("- **Root Cause:** ").append(rootCause).append('\n')
                    .append("- **Suggested Fix:** ").append(suggestedFix).append("\n\n");
        }

        try {
            Files.createDirectories(outDir);
            Files.writeString(outDir.resolve("failure-analysis.csv"), csv.toString());
            Files.writeString(outDir.resolve("failure-analysis-review.md"), review.toString());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to write failure analysis outputs", e);
        }
    }

    private String login() {
        try {
            String body = objectMapper.writeValueAsString(Map.of("username", username, "password", password));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(serverUrl + "/api/v1/auth/login"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("Login failed: " + resp.statusCode());
            }
            return objectMapper.readTree(resp.body()).get("accessToken").asText();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to log in to " + serverUrl, e);
        }
    }

    private void registerScenarioDefinition(String token) {
        try {
            WorkflowDefinition def = WorkflowDefinition.builder("eval-failure-workflow")
                    .activity("fail-step", "eval-failure-activity")
                    .build();
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(serverUrl + "/api/v1/definitions"))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(def)))
                    .build();
            httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to register eval-failure-workflow", e);
        }
    }

    private String startScenarioExecution(String token, FailureScenario sc) {
        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "definition", "eval-failure-workflow",
                    "input", Map.of("scenarioId", sc.id(), "injection", sc.injection())));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(serverUrl + "/api/v1/executions"))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            return objectMapper.readTree(resp.body()).get("executionId").asText();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to start scenario " + sc.id(), e);
        }
    }

    private void awaitFailure(String token, String executionId, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            try {
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(serverUrl + "/api/v1/executions/" + executionId))
                        .header("Authorization", "Bearer " + token)
                        .GET()
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                String status = objectMapper.readTree(resp.body()).get("status").asText();
                if ("FAILED".equals(status)) {
                    return;
                }
                Thread.sleep(200);
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private JsonNode analyzeExecution(String token, String executionId) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(serverUrl + "/api/v1/ai/executions/" + executionId + "/analyze"))
                    .header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            return objectMapper.readTree(resp.body());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to analyze execution " + executionId, e);
        }
    }

    private static String csvCell(String value) {
        String safe = value == null ? "" : value.replace("\"", "\"\"").replace("\n", " ");
        return "\"" + safe + "\"";
    }
}
