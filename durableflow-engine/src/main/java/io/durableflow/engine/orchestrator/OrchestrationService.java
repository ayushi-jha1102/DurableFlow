package io.durableflow.engine.orchestrator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import io.durableflow.engine.decider.Command;
import io.durableflow.engine.decider.Decider;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.engine.eventstore.ConcurrencyConflictException;
import io.durableflow.engine.eventstore.EventStore;
import io.durableflow.engine.taskqueue.QueuedTask;
import io.durableflow.engine.taskqueue.TaskQueue;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityCompleted;
import io.durableflow.model.event.ActivityFailed;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.ActivitySkipped;
import io.durableflow.model.event.ActivityStarted;
import io.durableflow.model.event.HistoryEvent;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.model.event.WorkflowCompleted;
import io.durableflow.model.event.WorkflowFailed;
import io.durableflow.model.event.WorkflowStarted;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Coordinates workflow execution lifecycle across {@link EventStore}, {@link Decider},
 * {@link TaskQueue}, and PostgreSQL execution metadata.
 */
@Service
public class OrchestrationService {

    private static final Logger log = LoggerFactory.getLogger(OrchestrationService.class);
    private static final int MAX_CONCURRENCY_RETRIES = 5;

    private final WorkflowDefinitionRepository definitionRepository;
    private final EventStore eventStore;
    private final TaskQueue taskQueue;
    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public OrchestrationService(
            WorkflowDefinitionRepository definitionRepository,
            EventStore eventStore,
            TaskQueue taskQueue,
            JdbcClient jdbcClient,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.definitionRepository = Objects.requireNonNull(definitionRepository);
        this.eventStore = Objects.requireNonNull(eventStore);
        this.taskQueue = Objects.requireNonNull(taskQueue);
        this.jdbcClient = Objects.requireNonNull(jdbcClient);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    /**
     * Starts a new execution of the latest version of {@code definitionName}.
     *
     * @param definitionName workflow definition name
     * @param input          initial JSON input
     * @return created workflow execution
     */
    public WorkflowExecution startExecution(String definitionName, JsonNode input) {
        Objects.requireNonNull(definitionName, "definitionName must not be null");
        JsonNode normalizedInput = input != null ? input : NullNode.getInstance();

        return transactionTemplate.execute(status -> {
            WorkflowDefinition definition = definitionRepository.findLatest(definitionName)
                    .orElseThrow(() -> new NotFoundException("Workflow definition not found: " + definitionName));

            UUID executionId = UUID.randomUUID();
            jdbcClient.sql("""
                            INSERT INTO executions (id, definition_name, definition_version, status, input)
                            VALUES (:id, :defName, :defVersion, 'RUNNING', CAST(:input AS jsonb))
                            """)
                    .param("id", executionId)
                    .param("defName", definition.name())
                    .param("defVersion", definition.version())
                    .param("input", toJson(normalizedInput))
                    .update();

            WorkflowStarted started = new WorkflowStarted(normalizedInput);
            List<Command> commands = Decider.decide(definition, List.of(started));

            List<HistoryEvent> eventsToAppend = new ArrayList<>();
            eventsToAppend.add(started);
            applyCommands(executionId, commands, eventsToAppend);

            eventStore.append(executionId, 0L, eventsToAppend);
            log.info("Started execution {} for workflow {} v{}", executionId, definition.name(), definition.version());

            return getExecution(executionId)
                    .orElseThrow(() -> new IllegalStateException("Execution missing right after creation: " + executionId));
        });
    }

    /**
     * Records that a worker has started executing a claimed task.
     *
     * @param executionId execution id
     * @param activityId  activity id
     * @param attempt     attempt number
     * @param workerId    worker identifier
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
     *
     * @param taskId task id
     * @param result JSON result produced by the worker
     */
    public void onActivityCompleted(UUID taskId, JsonNode result) {
        QueuedTask task = taskQueue.findById(taskId)
                .orElseThrow(() -> new NotFoundException("Task not found: " + taskId));
        taskQueue.complete(taskId);

        JsonNode normalizedResult = result != null ? result : NullNode.getInstance();
        advanceExecution(task.executionId(), new ActivityCompleted(task.activityId(), task.attempt(), normalizedResult));
    }

    /**
     * Marks a task failed, appends {@link ActivityFailed}, runs the decider
     * (re-scheduling immediately if retryable and attempts remain, or failing the workflow),
     * and persists any resulting commands.
     *
     * @param taskId    task id
     * @param error     error message
     * @param retryable whether the error is retryable
     */
    public void onActivityFailed(UUID taskId, String error, boolean retryable) {
        QueuedTask task = taskQueue.findById(taskId)
                .orElseThrow(() -> new NotFoundException("Task not found: " + taskId));
        taskQueue.fail(taskId);

        advanceExecution(task.executionId(), new ActivityFailed(task.activityId(), task.attempt(), error, retryable));
    }

    /**
     * Retrieves a workflow execution by id.
     *
     * @param executionId execution id
     * @return execution if found
     */
    public Optional<WorkflowExecution> getExecution(UUID executionId) {
        return jdbcClient.sql("""
                        SELECT id, definition_name, definition_version, status,
                               input::text AS input_json, result::text AS result_json,
                               created_at, updated_at
                        FROM executions
                        WHERE id = :id
                        """)
                .param("id", executionId)
                .query(this::mapExecution)
                .optional();
    }

    /**
     * Retrieves the ordered event history for an execution.
     *
     * @param executionId execution id
     * @return ordered list of stored events
     */
    public List<StoredEvent> getHistory(UUID executionId) {
        if (getExecution(executionId).isEmpty()) {
            throw new NotFoundException("Execution not found: " + executionId);
        }
        return eventStore.load(executionId);
    }

    /**
     * Lists workflow executions with optional status and definition name filters.
     *
     * @param status         optional status filter
     * @param definitionName optional definition name filter
     * @param page           0-based page index
     * @param pageSize       page size (1..100)
     * @return matching executions ordered by creation time descending
     */
    public List<WorkflowExecution> listExecutions(ExecutionStatus status, String definitionName, int page, int pageSize) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        int offset = safePage * safeSize;

        StringBuilder sql = new StringBuilder("""
                SELECT id, definition_name, definition_version, status,
                       input::text AS input_json, result::text AS result_json,
                       created_at, updated_at
                FROM executions
                WHERE 1=1
                """);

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

        if (status != null) {
            spec = spec.param("status", status.name());
        }
        if (definitionName != null && !definitionName.isBlank()) {
            spec = spec.param("definitionName", definitionName);
        }

        return spec.query(this::mapExecution).list();
    }

    private void advanceExecution(UUID executionId, HistoryEvent triggerEvent) {
        retryOnConflict(() -> transactionTemplate.executeWithoutResult(txStatus -> {
            WorkflowExecution execution = getExecution(executionId)
                    .orElseThrow(() -> new NotFoundException("Execution not found: " + executionId));
            if (execution.status() != ExecutionStatus.RUNNING) {
                log.debug("Ignoring event {} for terminal execution {}", triggerEvent.eventType(), executionId);
                return;
            }

            WorkflowDefinition definition = definitionRepository
                    .findByNameAndVersion(execution.definitionName(), execution.definitionVersion())
                    .orElseThrow(() -> new IllegalStateException(
                            "Pinned definition not found: " + execution.definitionName() + " v" + execution.definitionVersion()));

            List<StoredEvent> stored = eventStore.load(executionId);
            long lastSeq = stored.isEmpty() ? 0L : stored.getLast().sequenceNumber();

            List<HistoryEvent> fullHistory = new ArrayList<>(stored.size() + 1);
            for (StoredEvent se : stored) {
                fullHistory.add(se.payload());
            }
            fullHistory.add(triggerEvent);

            List<Command> commands = Decider.decide(definition, fullHistory);

            List<HistoryEvent> newEvents = new ArrayList<>();
            newEvents.add(triggerEvent);
            applyCommands(executionId, commands, newEvents);

            eventStore.append(executionId, lastSeq, newEvents);
        }));
    }

    private void applyCommands(UUID executionId, List<Command> commands, List<HistoryEvent> eventsOut) {
        for (Command command : commands) {
            switch (command) {
                case Command.ScheduleActivity schedule -> {
                    eventsOut.add(new ActivityScheduled(
                            schedule.activityId(),
                            schedule.activityType(),
                            schedule.attempt(),
                            schedule.input()));
                    taskQueue.enqueue(
                            executionId,
                            schedule.activityId(),
                            schedule.activityType(),
                            schedule.attempt(),
                            schedule.input());
                }
                case Command.SkipActivity skip ->
                        eventsOut.add(new ActivitySkipped(skip.activityId()));
                case Command.CompleteWorkflow complete -> {
                    eventsOut.add(new WorkflowCompleted(complete.result()));
                    updateExecutionStatus(executionId, ExecutionStatus.COMPLETED, complete.result());
                }
                case Command.FailWorkflow fail -> {
                    eventsOut.add(new WorkflowFailed(fail.reason()));
                    updateExecutionStatus(executionId, ExecutionStatus.FAILED, null);
                }
            }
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
        String defName = rs.getString("definition_name");
        int defVersion = rs.getInt("definition_version");
        ExecutionStatus status = ExecutionStatus.valueOf(rs.getString("status"));
        JsonNode input = fromJson(rs.getString("input_json"));
        JsonNode result = fromJson(rs.getString("result_json"));
        Timestamp createdTs = rs.getTimestamp("created_at");
        Timestamp updatedTs = rs.getTimestamp("updated_at");
        return new WorkflowExecution(
                id,
                defName,
                defVersion,
                status,
                input,
                result,
                createdTs != null ? createdTs.toInstant() : null,
                updatedTs != null ? updatedTs.toInstant() : null
        );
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
