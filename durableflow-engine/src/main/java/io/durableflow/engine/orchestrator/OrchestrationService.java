package io.durableflow.engine.orchestrator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import io.durableflow.engine.decider.ActivityStatus;
import io.durableflow.engine.decider.Command;
import io.durableflow.engine.decider.Decider;
import io.durableflow.engine.decider.ExecutionState;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.engine.decider.ReplayResult;
import io.durableflow.engine.decider.ReplayVerifier;
import io.durableflow.engine.dlq.DeadLetterRepository;
import io.durableflow.engine.dlq.DeadLetterTask;
import io.durableflow.engine.eventstore.ConcurrencyConflictException;
import io.durableflow.engine.eventstore.EventStore;
import io.durableflow.engine.signal.SignalRepository;
import io.durableflow.engine.taskqueue.QueuedTask;
import io.durableflow.engine.taskqueue.TaskQueue;
import io.durableflow.engine.timer.DurableTimer;
import io.durableflow.engine.timer.TimerRepository;
import io.durableflow.engine.tracing.DurableFlowTracing;
import io.opentelemetry.api.trace.SpanKind;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityCompleted;
import io.durableflow.model.event.ActivityFailed;
import io.durableflow.model.event.ActivityReclaimed;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.ActivitySkipped;
import io.durableflow.model.event.ActivityStarted;
import io.durableflow.model.event.ActivityTimedOut;
import io.durableflow.model.event.ChildWorkflowCompleted;
import io.durableflow.model.event.ChildWorkflowFailed;
import io.durableflow.model.event.ChildWorkflowStarted;
import io.durableflow.model.event.HistoryEvent;
import io.durableflow.model.event.SignalConsumed;
import io.durableflow.model.event.SignalReceived;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.model.event.TimerCancelled;
import io.durableflow.model.event.TimerFired;
import io.durableflow.model.event.TimerScheduled;
import io.durableflow.model.event.WorkflowCancelled;
import io.durableflow.model.event.WorkflowCompleted;
import io.durableflow.model.event.WorkflowFailed;
import io.durableflow.model.event.WorkflowStarted;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Coordinates workflow execution lifecycle across {@link EventStore}, {@link Decider},
 * {@link TaskQueue}, {@link TimerRepository}, {@link SignalRepository}, and PostgreSQL execution metadata.
 */
@Service
public class OrchestrationService {

    private static final Logger log = LoggerFactory.getLogger(OrchestrationService.class);
    private static final int MAX_CONCURRENCY_RETRIES = 5;

    private final WorkflowDefinitionRepository definitionRepository;
    private final EventStore eventStore;
    private final TaskQueue taskQueue;
    private final TimerRepository timerRepository;
    private final SignalRepository signalRepository;
    private final DeadLetterRepository deadLetterRepository;
    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    private final Counter executionsStartedCounter;
    private final Counter executionsCompletedCounter;
    private final Counter executionsFailedCounter;
    private final Counter tasksReclaimedCounter;
    private final Counter timersFiredCounter;
    private final Counter dlqEnqueuedCounter;
    private final Counter dlqReplayedCounter;
    private final Counter replayVerifiedCounter;

    public OrchestrationService(
            WorkflowDefinitionRepository definitionRepository,
            EventStore eventStore,
            TaskQueue taskQueue,
            TimerRepository timerRepository,
            SignalRepository signalRepository,
            DeadLetterRepository deadLetterRepository,
            JdbcClient jdbcClient,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this.definitionRepository = Objects.requireNonNull(definitionRepository);
        this.eventStore = Objects.requireNonNull(eventStore);
        this.taskQueue = Objects.requireNonNull(taskQueue);
        this.timerRepository = Objects.requireNonNull(timerRepository);
        this.signalRepository = Objects.requireNonNull(signalRepository);
        this.deadLetterRepository = Objects.requireNonNull(deadLetterRepository);
        this.jdbcClient = Objects.requireNonNull(jdbcClient);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));

        MeterRegistry meterRegistry = meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new);
        this.executionsStartedCounter = meterRegistry.counter("durableflow.executions.started");
        this.executionsCompletedCounter = meterRegistry.counter("durableflow.executions.completed");
        this.executionsFailedCounter = meterRegistry.counter("durableflow.executions.failed");
        this.tasksReclaimedCounter = meterRegistry.counter("durableflow.tasks.reclaimed");
        this.timersFiredCounter = meterRegistry.counter("durableflow.timers.fired");
        this.dlqEnqueuedCounter = meterRegistry.counter("durableflow.dlq.enqueued");
        this.dlqReplayedCounter = meterRegistry.counter("durableflow.dlq.replayed");
        this.replayVerifiedCounter = meterRegistry.counter("durableflow.replay.verified");
    }

    /**
     * Starts a new execution of the latest version of {@code definitionName} in the {@code default} namespace.
     */
    public WorkflowExecution startExecution(String definitionName, JsonNode input) {
        return startExecution("default", definitionName, null, input, null, null);
    }

    /**
     * Starts a new execution of the latest version of {@code definitionName} in {@code namespace}.
     */
    public WorkflowExecution startExecution(String namespace, String definitionName, JsonNode input) {
        return startExecution(namespace, definitionName, null, input, null, null);
    }

    /**
     * Starts a new execution (root or child workflow) in the {@code default} namespace.
     */
    public WorkflowExecution startExecution(
            String definitionName,
            Integer version,
            JsonNode input,
            UUID parentExecutionId,
            String parentActivityId
    ) {
        return startExecution("default", definitionName, version, input, parentExecutionId, parentActivityId);
    }

    /**
     * Starts a new execution (root or child workflow) in the specified {@code namespace}.
     */
    public WorkflowExecution startExecution(
            String namespace,
            String definitionName,
            Integer version,
            JsonNode input,
            UUID parentExecutionId,
            String parentActivityId
    ) {
        Objects.requireNonNull(definitionName, "definitionName must not be null");
        String ns = normalizeNamespace(namespace);
        JsonNode normalizedInput = input != null ? input : NullNode.getInstance();

        return DurableFlowTracing.inSpan(
                "io.durableflow.engine",
                "durableflow.workflow.start",
                SpanKind.SERVER,
                Map.of("durableflow.namespace", ns, "durableflow.definition.name", definitionName),
                () -> transactionTemplate.execute(status -> {
                    jdbcClient.sql("INSERT INTO namespaces (name) VALUES (:ns) ON CONFLICT DO NOTHING")
                            .param("ns", ns)
                            .update();
                    WorkflowDefinition definition = (version != null
                            ? definitionRepository.findByNameAndVersion(ns, definitionName, version)
                            : definitionRepository.findLatest(ns, definitionName))
                            .orElseThrow(() -> new NotFoundException(
                                    "Workflow definition not found: " + definitionName));

                    UUID executionId = UUID.randomUUID();
                    jdbcClient.sql("""
                                    INSERT INTO executions (
                                        id, namespace, definition_name, definition_version, status, input,
                                        parent_execution_id, parent_activity_id
                                    )
                                    VALUES (:id, :namespace, :defName, :defVersion, 'RUNNING', CAST(:input AS jsonb),
                                            :parentExecutionId, :parentActivityId)
                                    """)
                            .param("id", executionId)
                            .param("namespace", ns)
                            .param("defName", definition.name())
                            .param("defVersion", definition.version())
                            .param("input", toJson(normalizedInput))
                            .param("parentExecutionId", parentExecutionId)
                            .param("parentActivityId", parentActivityId)
                            .update();

                    executionsStartedCounter.increment();

                    WorkflowStarted started = new WorkflowStarted(normalizedInput);
                    List<Command> commands = Decider.decide(definition, List.of(started));

                    List<HistoryEvent> eventsToAppend = new ArrayList<>();
                    eventsToAppend.add(started);
                    applyCommands(ns, executionId, parentExecutionId, parentActivityId, commands, eventsToAppend);

                    eventStore.append(executionId, 0L, eventsToAppend);
                    log.info("Started execution {} (ns={}) for workflow {} v{}",
                            executionId, ns, definition.name(), definition.version());

                    return getExecution(executionId)
                            .orElseThrow(() -> new IllegalStateException(
                                    "Execution missing right after creation: " + executionId));
                }));
    }

    /**
     * Records that a worker has started executing a claimed task.
     */
    public void onActivityStarted(UUID executionId, String activityId, int attempt, String workerId) {
        retryOnConflict(() -> transactionTemplate.executeWithoutResult(status -> {
            List<StoredEvent> stored = eventStore.load(executionId);
            long lastSeq = stored.isEmpty() ? 0L : stored.getLast().sequenceNumber();
            eventStore.append(executionId, lastSeq, List.of(new ActivityStarted(activityId, attempt, workerId)));
        }));
    }

    /**
     * Marks a task completed, appends {@link ActivityCompleted}, runs the decider,
     * and persists any resulting commands.
     */
    public void onActivityCompleted(UUID taskId, JsonNode result) {
        QueuedTask task = taskQueue.findById(taskId)
                .orElseThrow(() -> new NotFoundException("Task not found: " + taskId));
        DurableFlowTracing.inSpan(
                "io.durableflow.engine",
                "durableflow.activity.completed",
                SpanKind.INTERNAL,
                Map.of(
                        "durableflow.execution.id", task.executionId().toString(),
                        "durableflow.activity.id", task.activityId(),
                        "durableflow.activity.type", task.activityType()
                ),
                () -> {
                    taskQueue.complete(taskId);
                    JsonNode normalizedResult = result != null ? result : NullNode.getInstance();
                    advanceExecution(task.executionId(), List.of(
                            new ActivityCompleted(task.activityId(), task.attempt(), normalizedResult)));
                    return null;
                });
    }

    /**
     * Marks a task failed, appends {@link ActivityFailed}, runs the decider,
     * and persists any resulting commands (including retry with backoff or workflow failure).
     */
    public void onActivityFailed(UUID taskId, String error, boolean retryable) {
        QueuedTask task = taskQueue.findById(taskId)
                .orElseThrow(() -> new NotFoundException("Task not found: " + taskId));
        taskQueue.fail(taskId);

        advanceExecution(task.executionId(), List.of(
                new ActivityFailed(task.activityId(), task.attempt(), error, retryable)));

        getExecution(task.executionId()).ifPresent(exec -> {
            if (exec.status() == ExecutionStatus.FAILED) {
                deadLetterRepository.record(
                        exec.namespace(),
                        task.id(),
                        task.executionId(),
                        task.activityId(),
                        task.activityType(),
                        task.attempt(),
                        error,
                        task.input());
                dlqEnqueuedCounter.increment();
            }
        });
    }

    /**
     * Reclaims an expired {@code RUNNING} task lease, records {@link ActivityTimedOut} and
     * {@link ActivityReclaimed}, and schedules a retry or fails the workflow.
     */
    public void onTaskLeaseExpired(QueuedTask task) {
        tasksReclaimedCounter.increment();
        String owner = task.leaseOwner() != null ? task.leaseOwner() : task.workerId();
        advanceExecution(task.executionId(), List.of(
                new ActivityTimedOut(task.activityId(), task.attempt(), "Task lease expired"),
                new ActivityReclaimed(task.activityId(), task.attempt(), owner)
        ));

        getExecution(task.executionId()).ifPresent(exec -> {
            if (exec.status() == ExecutionStatus.FAILED) {
                deadLetterRepository.record(
                        exec.namespace(),
                        task.id(),
                        task.executionId(),
                        task.activityId(),
                        task.activityType(),
                        task.attempt(),
                        "Task lease expired (owner=" + owner + ")",
                        task.input());
                dlqEnqueuedCounter.increment();
            }
        });
    }

    /**
     * Fires a due durable timer and advances the workflow execution.
     */
    public void onTimerFired(UUID executionId, String activityId, UUID timerId) {
        timersFiredCounter.increment();
        advanceExecution(executionId, List.of(new TimerFired(activityId, timerId)));
    }

    /**
     * Delivers an external signal to a workflow execution and advances any waiting activity.
     */
    public void sendSignal(UUID executionId, String signalName, JsonNode payload) {
        Objects.requireNonNull(executionId, "executionId must not be null");
        if (signalName == null || signalName.isBlank()) {
            throw new IllegalArgumentException("signalName must not be blank");
        }
        DurableFlowTracing.inSpan(
                "io.durableflow.engine",
                "durableflow.signal.send",
                SpanKind.INTERNAL,
                Map.of("durableflow.execution.id", executionId.toString(), "durableflow.signal.name", signalName),
                () -> {
                    WorkflowExecution execution = getExecution(executionId)
                            .orElseThrow(() -> new NotFoundException("Execution not found: " + executionId));
                    JsonNode normalizedPayload = payload != null ? payload : NullNode.getInstance();
                    signalRepository.record(execution.namespace(), executionId, signalName, normalizedPayload);
                    advanceExecution(executionId, List.of(new SignalReceived(signalName, normalizedPayload)));
                    return null;
                });
    }

    /**
     * Gracefully cancels a running workflow execution, cleaning up pending tasks and timers.
     */
    public WorkflowExecution cancelExecution(UUID executionId, String reason) {
        String effectiveReason = (reason == null || reason.isBlank()) ? "Cancelled by request" : reason;
        retryOnConflict(() -> transactionTemplate.executeWithoutResult(txStatus -> {
            WorkflowExecution execution = getExecution(executionId)
                    .orElseThrow(() -> new NotFoundException("Execution not found: " + executionId));
            if (execution.status() != ExecutionStatus.RUNNING) {
                return;
            }

            taskQueue.cancelByExecutionId(executionId);
            List<DurableTimer> cancelledTimers = timerRepository.cancelByExecutionId(executionId);

            List<StoredEvent> stored = eventStore.load(executionId);
            long lastSeq = stored.isEmpty() ? 0L : stored.getLast().sequenceNumber();

            List<HistoryEvent> cancelEvents = new ArrayList<>();
            for (DurableTimer timer : cancelledTimers) {
                cancelEvents.add(new TimerCancelled(timer.activityId(), timer.timerId()));
            }
            cancelEvents.add(new WorkflowCancelled(effectiveReason));

            eventStore.append(executionId, lastSeq, cancelEvents);
            updateExecutionStatus(executionId, ExecutionStatus.CANCELLED, null);
            notifyParentFailureIfChild(
                    execution.parentExecutionId(), execution.parentActivityId(), executionId, effectiveReason);
        }));

        return getExecution(executionId)
                .orElseThrow(() -> new NotFoundException("Execution not found: " + executionId));
    }

    public Optional<WorkflowExecution> getExecution(UUID executionId) {
        return jdbcClient.sql("""
                        SELECT id, namespace, definition_name, definition_version, status,
                               input::text AS input_json, result::text AS result_json,
                               created_at, updated_at, parent_execution_id, parent_activity_id
                        FROM executions
                        WHERE id = :id
                        """)
                .param("id", executionId)
                .query(this::mapExecution)
                .optional();
    }

    public List<StoredEvent> getHistory(UUID executionId) {
        if (getExecution(executionId).isEmpty()) {
            throw new NotFoundException("Execution not found: " + executionId);
        }
        return eventStore.load(executionId);
    }

    public List<WorkflowExecution> listExecutions(ExecutionStatus status, String definitionName, int page, int pageSize) {
        return listExecutions(null, status, definitionName, page, pageSize);
    }

    public List<WorkflowExecution> listExecutions(
            String namespace,
            ExecutionStatus status,
            String definitionName,
            int page,
            int pageSize
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        int offset = safePage * safeSize;

        StringBuilder sql = new StringBuilder("""
                SELECT id, namespace, definition_name, definition_version, status,
                       input::text AS input_json, result::text AS result_json,
                       created_at, updated_at, parent_execution_id, parent_activity_id
                FROM executions
                WHERE 1=1
                """);

        if (namespace != null && !namespace.isBlank()) {
            sql.append(" AND namespace = :namespace");
        }
        if (status != null) {
            sql.append(" AND status = :status");
        }
        if (definitionName != null && !definitionName.isBlank()) {
            sql.append(" AND definition_name = :definitionName");
        }
        sql.append(" ORDER BY created_at DESC LIMIT :limit OFFSET :offset");

        JdbcClient.StatementSpec spec = jdbcClient.sql(sql.toString())
                .param("limit", safeSize)
                .param("offset", offset);

        if (namespace != null && !namespace.isBlank()) {
            spec = spec.param("namespace", namespace.trim());
        }
        if (status != null) {
            spec = spec.param("status", status.name());
        }
        if (definitionName != null && !definitionName.isBlank()) {
            spec = spec.param("definitionName", definitionName);
        }

        return spec.query(this::mapExecution).list();
    }

    /**
     * Searches executions within {@code namespace} with optional status, definition, time-range,
     * prefix/query, and sort parameters.
     */
    public List<WorkflowExecution> searchExecutions(
            String namespace,
            List<ExecutionStatus> statuses,
            String definitionName,
            Instant from,
            Instant to,
            String query,
            String sort,
            int page,
            int pageSize
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        int offset = safePage * safeSize;
        String ns = normalizeNamespace(namespace);

        StringBuilder sql = new StringBuilder("""
                SELECT id, namespace, definition_name, definition_version, status,
                       input::text AS input_json, result::text AS result_json,
                       created_at, updated_at, parent_execution_id, parent_activity_id
                FROM executions
                WHERE namespace = :namespace
                """);

        if (statuses != null && !statuses.isEmpty()) {
            sql.append(" AND status IN (:statuses)");
        }
        if (definitionName != null && !definitionName.isBlank()) {
            sql.append(" AND definition_name = :definitionName");
        }
        if (from != null) {
            sql.append(" AND created_at >= :fromTs");
        }
        if (to != null) {
            sql.append(" AND created_at <= :toTs");
        }
        if (query != null && !query.isBlank()) {
            sql.append(" AND (id::text ILIKE :q OR definition_name ILIKE :q)");
        }

        String orderClause = "created_asc".equalsIgnoreCase(sort)
                ? " ORDER BY created_at ASC"
                : " ORDER BY created_at DESC";
        sql.append(orderClause).append(" LIMIT :limit OFFSET :offset");

        JdbcClient.StatementSpec spec = jdbcClient.sql(sql.toString())
                .param("namespace", ns)
                .param("limit", safeSize)
                .param("offset", offset);

        if (statuses != null && !statuses.isEmpty()) {
            spec = spec.param("statuses", statuses.stream().map(Enum::name).toList());
        }
        if (definitionName != null && !definitionName.isBlank()) {
            spec = spec.param("definitionName", definitionName.trim());
        }
        if (from != null) {
            spec = spec.param("fromTs", Timestamp.from(from));
        }
        if (to != null) {
            spec = spec.param("toTs", Timestamp.from(to));
        }
        if (query != null && !query.isBlank()) {
            spec = spec.param("q", "%" + query.trim() + "%");
        }

        return spec.query(this::mapExecution).list();
    }

    /**
     * Builds an {@link ExecutionGraph} by replaying stored history with {@link Decider}.
     */
    public ExecutionGraph getExecutionGraph(UUID executionId) {
        WorkflowExecution execution = getExecution(executionId)
                .orElseThrow(() -> new NotFoundException("Execution not found: " + executionId));
        WorkflowDefinition definition = definitionRepository
                .findByNameAndVersion(execution.namespace(), execution.definitionName(), execution.definitionVersion())
                .orElseThrow(() -> new IllegalStateException(
                        "Pinned definition not found: " + execution.definitionName()
                                + " v" + execution.definitionVersion()));

        List<StoredEvent> stored = eventStore.load(executionId);
        List<HistoryEvent> events = stored.stream().map(StoredEvent::payload).toList();
        ExecutionState state = Decider.replay(definition, events);

        java.util.Map<String, Instant> startedAtMap = new java.util.HashMap<>();
        java.util.Map<String, Instant> completedAtMap = new java.util.HashMap<>();
        java.util.Map<String, String> lastErrorMap = new java.util.HashMap<>();

        for (StoredEvent se : stored) {
            switch (se.payload()) {
                case ActivityStarted s -> startedAtMap.putIfAbsent(s.activityId(), se.timestamp());
                case TimerScheduled s -> startedAtMap.putIfAbsent(s.activityId(), se.timestamp());
                case ActivityCompleted c -> completedAtMap.put(c.activityId(), se.timestamp());
                case TimerFired f -> completedAtMap.put(f.activityId(), se.timestamp());
                case SignalConsumed sc -> completedAtMap.put(sc.activityId(), se.timestamp());
                case ActivitySkipped sk -> completedAtMap.put(sk.activityId(), se.timestamp());
                case ActivityFailed f -> lastErrorMap.put(f.activityId(), f.error());
                case ActivityTimedOut t -> lastErrorMap.put(t.activityId(), t.reason());
                default -> {
                }
            }
        }

        List<ExecutionGraph.GraphNode> nodes = new ArrayList<>();
        List<ExecutionGraph.GraphEdge> edges = new ArrayList<>();
        for (var act : definition.activities()) {
            String kind = act.isTimerActivity() ? "TIMER"
                    : act.isSignalWaitActivity() ? "SIGNAL"
                    : act.isChildWorkflowActivity() ? "CHILD_WORKFLOW"
                    : "ACTIVITY";
            Instant start = startedAtMap.get(act.id());
            Instant end = completedAtMap.get(act.id());
            Long durationMs = (start != null && end != null)
                    ? java.time.Duration.between(start, end).toMillis()
                    : null;
            nodes.add(new ExecutionGraph.GraphNode(
                    act.id(),
                    act.type(),
                    kind,
                    state.activityStatuses().getOrDefault(act.id(), ActivityStatus.NOT_SCHEDULED),
                    state.activityAttempts().getOrDefault(act.id(), 0),
                    start,
                    end,
                    durationMs,
                    lastErrorMap.get(act.id())
            ));
            for (String dep : act.dependsOn()) {
                edges.add(new ExecutionGraph.GraphEdge(dep, act.id()));
            }
        }

        return new ExecutionGraph(
                definition.name(),
                definition.version(),
                state.status(),
                List.copyOf(nodes),
                List.copyOf(edges)
        );
    }

    /**
     * Performs a non-destructive deterministic replay check on {@code executionId}.
     */
    public ReplayResult verifyReplay(UUID executionId) {
        WorkflowExecution execution = getExecution(executionId)
                .orElseThrow(() -> new NotFoundException("Execution not found: " + executionId));
        WorkflowDefinition definition = definitionRepository
                .findByNameAndVersion(execution.namespace(), execution.definitionName(), execution.definitionVersion())
                .orElseThrow(() -> new IllegalStateException(
                        "Pinned definition not found: " + execution.definitionName() + " v" + execution.definitionVersion()));
        List<StoredEvent> stored = eventStore.load(executionId);
        replayVerifiedCounter.increment();
        return ReplayVerifier.verify(executionId, definition, execution.status(), stored);
    }

    /**
     * Lists dead-lettered tasks, optionally filtered by {@code namespace}.
     */
    public List<DeadLetterTask> listDeadLetterTasks(String namespace, int page, int pageSize) {
        return deadLetterRepository.list(namespace, page, pageSize);
    }

    /**
     * Replays a dead-lettered task by marking it replayed, restoring the execution to {@code RUNNING}
     * if it was {@code FAILED}, appending {@link ActivityScheduled} for the next attempt, and re-enqueuing the task.
     */
    public DeadLetterTask replayDeadLetterTask(UUID dlqId) {
        return transactionTemplate.execute(status -> {
            DeadLetterTask dlq = deadLetterRepository.findById(dlqId)
                    .orElseThrow(() -> new NotFoundException("Dead-letter task not found: " + dlqId));
            if (dlq.replayedAt() != null) {
                throw new IllegalArgumentException("Dead-letter task already replayed: " + dlqId);
            }

            deadLetterRepository.markReplayed(dlqId);

            WorkflowExecution execution = getExecution(dlq.executionId())
                    .orElseThrow(() -> new NotFoundException("Execution not found: " + dlq.executionId()));

            int nextAttempt = dlq.attempt() + 1;
            if (execution.status() == ExecutionStatus.FAILED) {
                updateExecutionStatus(execution.id(), ExecutionStatus.RUNNING, null);
            }

            List<StoredEvent> stored = eventStore.load(execution.id());
            long lastSeq = stored.isEmpty() ? 0L : stored.getLast().sequenceNumber();
            eventStore.append(execution.id(), lastSeq, List.of(
                    new ActivityScheduled(dlq.activityId(), dlq.activityType(), nextAttempt, dlq.payload())));

            taskQueue.enqueue(
                    dlq.namespace(),
                    dlq.executionId(),
                    dlq.activityId(),
                    dlq.activityType(),
                    nextAttempt,
                    dlq.payload(),
                    Instant.now());

            dlqReplayedCounter.increment();
            return deadLetterRepository.findById(dlqId).orElse(dlq);
        });
    }

    private void advanceExecution(UUID executionId, List<HistoryEvent> triggerEvents) {
        retryOnConflict(() -> transactionTemplate.executeWithoutResult(txStatus -> {
            WorkflowExecution execution = getExecution(executionId)
                    .orElseThrow(() -> new NotFoundException("Execution not found: " + executionId));
            if (execution.status() != ExecutionStatus.RUNNING) {
                log.debug("Ignoring events for terminal execution {}", executionId);
                return;
            }

            WorkflowDefinition definition = definitionRepository
                    .findByNameAndVersion(execution.namespace(), execution.definitionName(), execution.definitionVersion())
                    .orElseThrow(() -> new IllegalStateException(
                            "Pinned definition not found: " + execution.definitionName() + " v" + execution.definitionVersion()));

            List<StoredEvent> stored = eventStore.load(executionId);
            long lastSeq = stored.isEmpty() ? 0L : stored.getLast().sequenceNumber();

            List<HistoryEvent> fullHistory = new ArrayList<>(stored.size() + triggerEvents.size());
            for (StoredEvent se : stored) {
                fullHistory.add(se.payload());
            }
            fullHistory.addAll(triggerEvents);

            List<Command> commands = Decider.decide(definition, fullHistory);

            List<HistoryEvent> newEvents = new ArrayList<>(triggerEvents);
            applyCommands(
                    execution.namespace(),
                    executionId,
                    execution.parentExecutionId(),
                    execution.parentActivityId(),
                    commands,
                    newEvents);

            eventStore.append(executionId, lastSeq, newEvents);
        }));
    }

    private void applyCommands(
            String namespace,
            UUID executionId,
            UUID parentExecutionId,
            String parentActivityId,
            List<Command> commands,
            List<HistoryEvent> eventsOut
    ) {
        for (Command command : commands) {
            switch (command) {
                case Command.ScheduleActivity schedule -> {
                    eventsOut.add(new ActivityScheduled(
                            schedule.activityId(),
                            schedule.activityType(),
                            schedule.attempt(),
                            schedule.input()));
                    Instant availableAt = Instant.now().plusMillis(Math.max(0L, schedule.delayMs()));
                    taskQueue.enqueue(
                            namespace,
                            executionId,
                            schedule.activityId(),
                            schedule.activityType(),
                            schedule.attempt(),
                            schedule.input(),
                            availableAt);
                }
                case Command.ScheduleTimer timerCmd -> {
                    Instant fireAt = Instant.now().plusSeconds(Math.max(0, timerCmd.delaySeconds()));
                    UUID timerId = timerRepository.schedule(namespace, executionId, timerCmd.activityId(), fireAt);
                    eventsOut.add(new TimerScheduled(timerCmd.activityId(), timerId, fireAt));
                }
                case Command.WaitForSignal waitCmd -> {
                    if (waitCmd.timeoutSeconds() != null && waitCmd.timeoutSeconds() > 0) {
                        Instant fireAt = Instant.now().plusSeconds(waitCmd.timeoutSeconds());
                        UUID timerId = timerRepository.schedule(namespace, executionId, waitCmd.activityId(), fireAt);
                        eventsOut.add(new TimerScheduled(waitCmd.activityId(), timerId, fireAt));
                    }
                }
                case Command.ConsumeSignal consumeCmd -> {
                    signalRepository.markOldestConsumed(executionId, consumeCmd.signalName());
                    List<DurableTimer> cancelled = timerRepository.cancelByActivity(executionId, consumeCmd.activityId());
                    for (DurableTimer t : cancelled) {
                        eventsOut.add(new TimerCancelled(t.activityId(), t.timerId()));
                    }
                    eventsOut.add(new SignalConsumed(
                            consumeCmd.activityId(), consumeCmd.signalName(), consumeCmd.payload()));
                }
                case Command.StartChildWorkflow childCmd -> {
                    WorkflowExecution childExec = startExecution(
                            namespace,
                            childCmd.definitionName(),
                            childCmd.version(),
                            childCmd.input(),
                            executionId,
                            childCmd.activityId());
                    eventsOut.add(new ChildWorkflowStarted(
                            childCmd.activityId(),
                            childExec.id(),
                            childExec.definitionName(),
                            childExec.definitionVersion()));
                }
                case Command.SkipActivity skip ->
                        eventsOut.add(new ActivitySkipped(skip.activityId()));
                case Command.CompleteWorkflow complete -> {
                    eventsOut.add(new WorkflowCompleted(complete.result()));
                    updateExecutionStatus(executionId, ExecutionStatus.COMPLETED, complete.result());
                    executionsCompletedCounter.increment();
                    if (parentExecutionId != null && parentActivityId != null) {
                        advanceExecution(parentExecutionId, List.of(
                                new ChildWorkflowCompleted(parentActivityId, executionId, complete.result())));
                    }
                }
                case Command.FailWorkflow fail -> {
                    eventsOut.add(new WorkflowFailed(fail.reason()));
                    updateExecutionStatus(executionId, ExecutionStatus.FAILED, null);
                    executionsFailedCounter.increment();
                    notifyParentFailureIfChild(parentExecutionId, parentActivityId, executionId, fail.reason());
                }
            }
        }
    }

    private void notifyParentFailureIfChild(
            UUID parentExecutionId,
            String parentActivityId,
            UUID childExecutionId,
            String reason
    ) {
        if (parentExecutionId != null && parentActivityId != null) {
            advanceExecution(parentExecutionId, List.of(
                    new ChildWorkflowFailed(parentActivityId, childExecutionId, reason)));
        }
    }

    private void updateExecutionStatus(UUID executionId, ExecutionStatus status, JsonNode result) {
        jdbcClient.sql("""
                        UPDATE executions
                        SET status = :status,
                            result = CAST(:result AS jsonb),
                            updated_at = NOW()
                        WHERE id = :id
                        """)
                .param("status", status.name())
                .param("result", result != null ? toJson(result) : null)
                .param("id", executionId)
                .update();
    }

    private void retryOnConflict(Runnable action) {
        ConcurrencyConflictException lastConflict = null;
        for (int attempt = 1; attempt <= MAX_CONCURRENCY_RETRIES; attempt++) {
            try {
                action.run();
                return;
            } catch (ConcurrencyConflictException ex) {
                lastConflict = ex;
                log.warn("Optimistic concurrency conflict on execution {} (attempt {}/{})",
                        ex.getExecutionId(), attempt, MAX_CONCURRENCY_RETRIES);
            }
        }
        throw lastConflict;
    }

    private WorkflowExecution mapExecution(ResultSet rs, int rowNum) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        String namespace = rs.getString("namespace");
        String defName = rs.getString("definition_name");
        int defVersion = rs.getInt("definition_version");
        ExecutionStatus status = ExecutionStatus.valueOf(rs.getString("status"));
        JsonNode input = fromJson(rs.getString("input_json"));
        JsonNode result = fromJson(rs.getString("result_json"));
        Timestamp createdTs = rs.getTimestamp("created_at");
        Timestamp updatedTs = rs.getTimestamp("updated_at");
        UUID parentExecutionId = rs.getObject("parent_execution_id", UUID.class);
        String parentActivityId = rs.getString("parent_activity_id");
        return new WorkflowExecution(
                id,
                namespace,
                defName,
                defVersion,
                status,
                input,
                result,
                createdTs != null ? createdTs.toInstant() : null,
                updatedTs != null ? updatedTs.toInstant() : null,
                parentExecutionId,
                parentActivityId
        );
    }

    private static String normalizeNamespace(String namespace) {
        return (namespace == null || namespace.isBlank()) ? "default" : namespace.trim();
    }

    private String toJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize JSON", e);
        }
    }

    private JsonNode fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to deserialize JSON", e);
        }
    }
}
