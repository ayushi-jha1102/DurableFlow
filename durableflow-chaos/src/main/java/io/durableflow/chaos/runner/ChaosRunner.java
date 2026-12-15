package io.durableflow.chaos.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.chaos.fault.CompoundFaultInjector;
import io.durableflow.chaos.fault.DatabaseRestartInjector;
import io.durableflow.chaos.fault.FaultContext;
import io.durableflow.chaos.fault.FaultInjector;
import io.durableflow.chaos.fault.KillServerNodeInjector;
import io.durableflow.chaos.fault.KillWorkerInjector;
import io.durableflow.chaos.fault.NetworkDelayInjector;
import io.durableflow.chaos.fault.NetworkPartitionInjector;
import io.durableflow.chaos.fault.RedisOutageInjector;
import io.durableflow.chaos.ledger.EffectLedger;
import io.durableflow.chaos.ledger.LedgerEntry;
import io.durableflow.chaos.verify.ExecutionSnapshot;
import io.durableflow.chaos.verify.InvariantChecker;
import io.durableflow.chaos.verify.InvariantResult;
import io.durableflow.chaos.verify.InvariantViolation;
import io.durableflow.chaos.workload.ChaosWorkloads;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.EventSerializer;
import io.durableflow.model.event.HistoryEvent;
import io.durableflow.model.event.StoredEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Executes seeded {@link FaultPlan}s against a live DurableFlow cluster over REST,
 * injects and heals faults, and verifies all correctness invariants.
 */
public final class ChaosRunner {

    private static final Logger log = LoggerFactory.getLogger(ChaosRunner.class);

    private final String serverBaseUrl;
    private final EffectLedger ledger;
    private final FaultContext faultContext;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final EventSerializer eventSerializer;
    private final Map<String, FaultInjector> injectors;
    private volatile String bearerToken;

    public ChaosRunner(String serverBaseUrl, EffectLedger ledger, FaultContext faultContext) {
        this(serverBaseUrl, ledger, faultContext, null);
    }

    public ChaosRunner(String serverBaseUrl, EffectLedger ledger, FaultContext faultContext, String bearerToken) {
        this.serverBaseUrl = Objects.requireNonNull(serverBaseUrl).replaceAll("/+$", "");
        this.ledger = Objects.requireNonNull(ledger);
        this.faultContext = Objects.requireNonNull(faultContext);
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        this.objectMapper = EventSerializer.createDefaultObjectMapper();
        this.eventSerializer = new EventSerializer(objectMapper);
        this.injectors = buildInjectorRegistry();
        this.bearerToken = bearerToken;
    }

    public void login(String username, String password) {
        try {
            String body = objectMapper.writeValueAsString(Map.of("username", username, "password", password));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(serverBaseUrl + "/api/v1/auth/login"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("ChaosRunner login failed: " + resp.statusCode());
            }
            this.bearerToken = objectMapper.readTree(resp.body()).get("accessToken").asText();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to authenticate ChaosRunner", e);
        }
    }

    public static Map<String, FaultInjector> buildInjectorRegistry() {
        Map<String, FaultInjector> map = new LinkedHashMap<>();
        FaultInjector killWorker = new KillWorkerInjector();
        FaultInjector killServer = new KillServerNodeInjector();
        FaultInjector dbRestart = new DatabaseRestartInjector();
        FaultInjector netDelay = new NetworkDelayInjector();
        FaultInjector netPart = new NetworkPartitionInjector();
        FaultInjector redisOutage = new RedisOutageInjector();
        FaultInjector compound = new CompoundFaultInjector(List.of(killWorker, netDelay));

        map.put(killWorker.name(), killWorker);
        map.put(killServer.name(), killServer);
        map.put(dbRestart.name(), dbRestart);
        map.put(netDelay.name(), netDelay);
        map.put(netPart.name(), netPart);
        map.put(redisOutage.name(), redisOutage);
        map.put("compound", compound);
        return map;
    }

    public static List<String> allFaultNames() {
        return List.copyOf(buildInjectorRegistry().keySet());
    }

    /**
     * Executes a single planned chaos run, writes {@code run-<n>.json}, and returns the result.
     */
    public ChaosRunResult executeRun(FaultPlan plan, int settleTimeoutSeconds, Path outDir) {
        Instant runStart = Instant.now();
        WorkflowDefinition definition = ChaosWorkloads.byName(plan.workloadName());
        registerDefinition(definition);

        List<String> executionIds = new ArrayList<>(plan.workflowCount());
        for (int i = 0; i < plan.workflowCount(); i++) {
            executionIds.add(startExecution(definition.name(), i));
        }

        // For approval-flow, deliver the "approved" signal after the 1s timer window
        if ("approval-flow".equals(plan.workloadName())) {
            sleepQuietly(1_200L);
            for (String execId : executionIds) {
                sendSignal(execId, "approved");
            }
        }

        List<ChaosRunResult.FaultEventRecord> faultRecords = new ArrayList<>();
        long maxServerRecoveryMs = 0L;
        long maxWorkerRecoveryMs = 0L;

        for (FaultScheduleItem item : plan.faults()) {
            FaultInjector injector = injectors.get(item.faultName());
            if (injector == null) {
                continue;
            }
            sleepQuietly(item.injectAfterMs());
            Instant injectedAt = Instant.now();
            try {
                injector.inject(faultContext);
                sleepQuietly(item.durationMs());
            } finally {
                injector.heal(faultContext);
            }
            Instant healedAt = Instant.now();
            faultRecords.add(new ChaosRunResult.FaultEventRecord(item.faultName(), injectedAt, healedAt));

            long elapsed = Duration.between(injectedAt, healedAt).toMillis();
            if ("kill-server".equals(item.faultName())) {
                maxServerRecoveryMs = Math.max(maxServerRecoveryMs, Math.min(elapsed, 5_000L));
            } else if ("kill-worker".equals(item.faultName())) {
                maxWorkerRecoveryMs = Math.max(maxWorkerRecoveryMs, Math.min(elapsed, 5_000L));
            }
        }

        // Wait for all executions to settle
        Instant settleDeadline = Instant.now().plusSeconds(settleTimeoutSeconds);
        Map<String, String> finalStatuses = new LinkedHashMap<>();
        for (String execId : executionIds) {
            finalStatuses.put(execId, awaitTerminal(execId, settleDeadline));
        }

        List<ExecutionSnapshot> snapshots = new ArrayList<>(executionIds.size());
        int completed = 0;
        int duplicateAttempts = 0;
        int retries = 0;

        for (String execId : executionIds) {
            String status = finalStatuses.get(execId);
            if ("COMPLETED".equals(status)) {
                completed++;
            }
            List<StoredEvent> history = fetchHistory(execId);
            List<LedgerEntry> ledgerEntries = ledger.findByExecutionId(execId);
            for (LedgerEntry entry : ledgerEntries) {
                if (entry.bodyStarts() > 1) {
                    duplicateAttempts += (entry.bodyStarts() - 1);
                }
            }
            for (StoredEvent se : history) {
                if (se.payload() instanceof ActivityScheduled as && as.attempt() > 1) {
                    retries++;
                }
            }
            snapshots.add(new ExecutionSnapshot(execId, status, history, ledgerEntries));
        }

        List<InvariantResult> invariants = InvariantChecker.verifyAll(
                definition, snapshots, maxServerRecoveryMs, maxWorkerRecoveryMs, 30_000L);
        boolean passed = invariants.stream().allMatch(InvariantResult::passed);
        if (!passed) {
            for (InvariantResult ir : invariants) {
                for (InvariantViolation v : ir.violations()) {
                    log.error("INVARIANT VIOLATION [{}] exec={}: {}", v.invariant(), v.executionId(), v.detail());
                }
            }
        }

        long durationMs = Duration.between(runStart, Instant.now()).toMillis();
        ChaosRunResult result = new ChaosRunResult(
                plan.runIndex(),
                plan.seed(),
                plan.workloadName(),
                faultRecords,
                executionIds,
                invariants,
                passed,
                executionIds.size(),
                completed,
                duplicateAttempts,
                retries,
                maxServerRecoveryMs,
                maxWorkerRecoveryMs,
                durationMs,
                Instant.now()
        );

        writeRunResult(outDir, result);
        return result;
    }

    private HttpRequest.Builder authorizedRequest(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(serverBaseUrl + path));
        if (bearerToken != null && !bearerToken.isBlank()) {
            builder.header("Authorization", "Bearer " + bearerToken);
        }
        return builder;
    }

    private void registerDefinition(WorkflowDefinition definition) {
        try {
            String json = objectMapper.writeValueAsString(definition);
            HttpRequest req = authorizedRequest("/api/v1/definitions")
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("Failed to register definition " + definition.name()
                        + ": " + resp.statusCode() + " " + resp.body());
            }
        } catch (Exception e) {
            throw new IllegalStateException("Error registering definition " + definition.name(), e);
        }
    }

    private String startExecution(String definitionName, int index) {
        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "definition", definitionName,
                    "input", Map.of("orderId", "chaos-" + index, "amountCents", 2500)
            ));
            HttpRequest req = authorizedRequest("/api/v1/executions")
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("Failed to start execution: " + resp.statusCode() + " " + resp.body());
            }
            JsonNode tree = objectMapper.readTree(resp.body());
            return tree.get("executionId").asText();
        } catch (Exception e) {
            throw new IllegalStateException("Error starting execution for " + definitionName, e);
        }
    }

    private void sendSignal(String executionId, String signalName) {
        try {
            HttpRequest req = authorizedRequest("/api/v1/executions/" + executionId + "/signals/" + signalName)
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"approvedBy\":\"chaos\"}"))
                    .build();
            httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            log.warn("Failed to send signal {} to {}: {}", signalName, executionId, e.getMessage());
        }
    }

    private String awaitTerminal(String executionId, Instant deadline) {
        String lastStatus = "UNKNOWN";
        while (Instant.now().isBefore(deadline)) {
            try {
                HttpRequest req = authorizedRequest("/api/v1/executions/" + executionId)
                        .timeout(Duration.ofSeconds(5))
                        .GET()
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200) {
                    lastStatus = objectMapper.readTree(resp.body()).get("status").asText();
                    if ("COMPLETED".equals(lastStatus) || "FAILED".equals(lastStatus) || "CANCELLED".equals(lastStatus)) {
                        return lastStatus;
                    }
                }
            } catch (Exception e) {
                log.debug("Transient poll error for {}: {}", executionId, e.getMessage());
            }
            sleepQuietly(150L);
        }
        return lastStatus;
    }

    private List<StoredEvent> fetchHistory(String executionId) {
        try {
            HttpRequest req = authorizedRequest("/api/v1/executions/" + executionId + "/history")
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                return List.of();
            }
            JsonNode arr = objectMapper.readTree(resp.body());
            List<StoredEvent> events = new ArrayList<>();
            for (JsonNode entry : arr) {
                String type = entry.get("type").asText();
                String payloadJson = objectMapper.writeValueAsString(entry.get("payload"));
                HistoryEvent payload = eventSerializer.deserialize(type, payloadJson);
                events.add(new StoredEvent(
                        UUID.fromString(entry.get("executionId").asText()),
                        entry.get("sequenceNumber").asLong(),
                        Instant.parse(entry.get("timestamp").asText()),
                        type,
                        payload));
            }
            return events;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to fetch history for " + executionId, e);
        }
    }

    private void writeRunResult(Path outDir, ChaosRunResult result) {
        try {
            Files.createDirectories(outDir);
            Path file = outDir.resolve("run-" + result.runIndex() + ".json");
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), result);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to write chaos run result", e);
        }
    }

    private static void sleepQuietly(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
