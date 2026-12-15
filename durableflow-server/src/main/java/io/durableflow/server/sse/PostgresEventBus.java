package io.durableflow.server.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.engine.eventstore.EventStore;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.orchestrator.WorkflowExecution;
import io.durableflow.model.event.StoredEvent;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cross-node SSE event bus backed by PostgreSQL {@code LISTEN/NOTIFY} on channel {@code durableflow_events}.
 */
@Component
public class PostgresEventBus implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PostgresEventBus.class);
    private static final long SSE_TIMEOUT_MS = 0L; // Managed via heartbeats and client disconnects

    private final DataSource dataSource;
    private final EventStore eventStore;
    private final OrchestrationService orchestrationService;
    private final ObjectMapper objectMapper;

    private final Set<ExecutionSubscriber> executionSubscribers = ConcurrentHashMap.newKeySet();
    private final Set<SummarySubscriber> summarySubscribers = ConcurrentHashMap.newKeySet();

    private volatile boolean running;
    private Thread listenerThread;

    public PostgresEventBus(
            DataSource dataSource,
            EventStore eventStore,
            OrchestrationService orchestrationService,
            ObjectMapper objectMapper
    ) {
        this.dataSource = dataSource;
        this.eventStore = eventStore;
        this.orchestrationService = orchestrationService;
        this.objectMapper = objectMapper;
    }

    public SseEmitter subscribeExecution(UUID executionId, String namespace, long lastEventId) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        ExecutionSubscriber sub = new ExecutionSubscriber(
                executionId, namespace, emitter, new AtomicLong(lastEventId));

        emitter.onCompletion(() -> executionSubscribers.remove(sub));
        emitter.onTimeout(() -> executionSubscribers.remove(sub));
        emitter.onError(e -> executionSubscribers.remove(sub));

        executionSubscribers.add(sub);

        // Catch up any events already committed after Last-Event-ID
        List<StoredEvent> existing = eventStore.load(executionId);
        for (StoredEvent event : existing) {
            if (event.sequenceNumber() > lastEventId) {
                sendExecutionEvent(sub, event);
            }
        }
        return emitter;
    }

    public SseEmitter subscribeNamespaceSummary(String namespace) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        SummarySubscriber sub = new SummarySubscriber(namespace, emitter);
        emitter.onCompletion(() -> summarySubscribers.remove(sub));
        emitter.onTimeout(() -> summarySubscribers.remove(sub));
        emitter.onError(e -> summarySubscribers.remove(sub));
        summarySubscribers.add(sub);
        return emitter;
    }

    @Scheduled(fixedRate = 15_000L)
    public void sendHeartbeats() {
        for (ExecutionSubscriber sub : executionSubscribers) {
            try {
                sub.emitter().send(SseEmitter.event().comment("heartbeat"));
            } catch (IOException | IllegalStateException e) {
                executionSubscribers.remove(sub);
            }
        }
        for (SummarySubscriber sub : summarySubscribers) {
            try {
                sub.emitter().send(SseEmitter.event().comment("heartbeat"));
            } catch (IOException | IllegalStateException e) {
                summarySubscribers.remove(sub);
            }
        }
    }

    @Override
    public void start() {
        if (running) {
            return;
        }
        running = true;
        listenerThread = new Thread(this::listenLoop, "durableflow-pg-listen");
        listenerThread.setDaemon(true);
        listenerThread.start();
    }

    @Override
    public void stop() {
        running = false;
        if (listenerThread != null) {
            listenerThread.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void listenLoop() {
        while (running && !Thread.currentThread().isInterrupted()) {
            try (Connection conn = dataSource.getConnection();
                 Statement stmt = conn.createStatement()) {
                stmt.execute("LISTEN durableflow_events");
                PGConnection pgConn = conn.unwrap(PGConnection.class);
                log.info("PostgresEventBus listening on channel durableflow_events");

                while (running && !Thread.currentThread().isInterrupted()) {
                    PGNotification[] notifications = pgConn.getNotifications(300);
                    if (notifications != null) {
                        for (PGNotification n : notifications) {
                            handleNotification(n.getParameter());
                        }
                    }
                }
            } catch (Exception e) {
                if (running) {
                    log.warn("PostgresEventBus listener reconnecting after error: {}", e.getMessage());
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
    }

    private void handleNotification(String rawJson) {
        try {
            JsonNode node = objectMapper.readTree(rawJson);
            UUID executionId = UUID.fromString(node.get("executionId").asText());
            String namespace = node.has("namespace") ? node.get("namespace").asText() : "default";

            List<StoredEvent> events = eventStore.load(executionId);
            if (events.isEmpty()) {
                return;
            }

            for (ExecutionSubscriber sub : executionSubscribers) {
                if (sub.executionId().equals(executionId) && sub.namespace().equals(namespace)) {
                    for (StoredEvent event : events) {
                        if (event.sequenceNumber() > sub.lastSequence().get()) {
                            sendExecutionEvent(sub, event);
                        }
                    }
                }
            }

            if (!summarySubscribers.isEmpty()) {
                Optional<WorkflowExecution> execOpt = orchestrationService.getExecution(executionId);
                if (execOpt.isPresent()) {
                    WorkflowExecution exec = execOpt.get();
                    StoredEvent latest = events.getLast();
                    Map<String, Object> summary = Map.of(
                            "executionId", exec.id().toString(),
                            "namespace", exec.namespace(),
                            "definitionName", exec.definitionName(),
                            "definitionVersion", exec.definitionVersion(),
                            "status", exec.status().name(),
                            "sequenceNumber", latest.sequenceNumber(),
                            "eventType", latest.type(),
                            "timestamp", latest.timestamp().toString()
                    );
                    for (SummarySubscriber sub : summarySubscribers) {
                        if (sub.namespace().equals(exec.namespace())) {
                            try {
                                sub.emitter().send(SseEmitter.event()
                                        .name("execution-update")
                                        .id(String.valueOf(latest.sequenceNumber()))
                                        .data(summary));
                            } catch (IOException | IllegalStateException e) {
                                summarySubscribers.remove(sub);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Failed to process pg_notify payload '{}': {}", rawJson, e.getMessage());
        }
    }

    private void sendExecutionEvent(ExecutionSubscriber sub, StoredEvent event) {
        long prev = sub.lastSequence().get();
        if (event.sequenceNumber() <= prev) {
            return;
        }
        try {
            sub.emitter().send(SseEmitter.event()
                    .name("history-event")
                    .id(String.valueOf(event.sequenceNumber()))
                    .data(event));
            sub.lastSequence().set(event.sequenceNumber());
        } catch (IOException | IllegalStateException e) {
            executionSubscribers.remove(sub);
        }
    }

    private record ExecutionSubscriber(
            UUID executionId,
            String namespace,
            SseEmitter emitter,
            AtomicLong lastSequence
    ) {
    }

    private record SummarySubscriber(String namespace, SseEmitter emitter) {
    }
}
