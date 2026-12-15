package io.durableflow.engine.taskqueue;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL-backed task queue using {@code SELECT ... FOR UPDATE SKIP LOCKED}
 * to guarantee at-most-once claiming across concurrent workers.
 */
@Repository
public class TaskQueue {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public TaskQueue(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    /**
     * Enqueues a new {@code PENDING} task for worker execution.
     *
     * @param executionId  workflow execution id
     * @param activityId   activity id
     * @param activityType activity type
     * @param attempt      1-based attempt number
     * @param input        JSON input payload
     * @return generated task id
     */
    @Transactional
    public UUID enqueue(UUID executionId, String activityId, String activityType, int attempt, JsonNode input) {
        UUID taskId = UUID.randomUUID();
        String inputJson = serializeInput(input);
        jdbcClient.sql("""
                        INSERT INTO tasks (id, execution_id, activity_id, activity_type, attempt, status, input)
                        VALUES (:id, :executionId, :activityId, :activityType, :attempt, 'PENDING', CAST(:input AS jsonb))
                        """)
                .param("id", taskId)
                .param("executionId", executionId)
                .param("activityId", activityId)
                .param("activityType", activityType)
                .param("attempt", attempt)
                .param("input", inputJson)
                .update();
        return taskId;
    }

    /**
     * Atomically claims one {@code PENDING} task matching {@code activityTypes} and marks it {@code RUNNING}.
     *
     * @param activityTypes non-empty list of activity types the worker can execute
     * @param workerId      worker identifier
     * @return claimed task, or empty if none is available
     */
    @Transactional
    public Optional<QueuedTask> poll(List<String> activityTypes, String workerId) {
        Objects.requireNonNull(workerId, "workerId must not be null");
        if (activityTypes == null || activityTypes.isEmpty()) {
            return Optional.empty();
        }

        Optional<QueuedTask> candidate = jdbcClient.sql("""
                        SELECT id, execution_id, activity_id, activity_type, attempt, status,
                               input::text AS input_json, scheduled_at, started_at, worker_id
                        FROM tasks
                        WHERE status = 'PENDING' AND activity_type IN (:activityTypes)
                        ORDER BY scheduled_at ASC
                        FOR UPDATE SKIP LOCKED
                        LIMIT 1
                        """)
                .param("activityTypes", activityTypes)
                .query(this::mapRow)
                .optional();

        if (candidate.isEmpty()) {
            return Optional.empty();
        }

        QueuedTask task = candidate.get();
        Instant now = Instant.now();
        jdbcClient.sql("""
                        UPDATE tasks
                        SET status = 'RUNNING', started_at = :startedAt, worker_id = :workerId
                        WHERE id = :taskId
                        """)
                .param("startedAt", Timestamp.from(now))
                .param("workerId", workerId)
                .param("taskId", task.id())
                .update();

        return Optional.of(new QueuedTask(
                task.id(),
                task.executionId(),
                task.activityId(),
                task.activityType(),
                task.attempt(),
                TaskStatus.RUNNING,
                task.input(),
                task.scheduledAt(),
                now,
                workerId
        ));
    }

    /**
     * Marks a task as {@code COMPLETED}.
     *
     * @param taskId task id
     */
    @Transactional
    public void complete(UUID taskId) {
        jdbcClient.sql("UPDATE tasks SET status = 'COMPLETED' WHERE id = :taskId")
                .param("taskId", taskId)
                .update();
    }

    /**
     * Marks a task as {@code FAILED}.
     *
     * @param taskId task id
     */
    @Transactional
    public void fail(UUID taskId) {
        jdbcClient.sql("UPDATE tasks SET status = 'FAILED' WHERE id = :taskId")
                .param("taskId", taskId)
                .update();
    }

    /**
     * Finds a task by its id.
     *
     * @param taskId task id
     * @return task if found
     */
    @Transactional(readOnly = true)
    public Optional<QueuedTask> findById(UUID taskId) {
        return jdbcClient.sql("""
                        SELECT id, execution_id, activity_id, activity_type, attempt, status,
                               input::text AS input_json, scheduled_at, started_at, worker_id
                        FROM tasks
                        WHERE id = :taskId
                        """)
                .param("taskId", taskId)
                .query(this::mapRow)
                .optional();
    }

    private QueuedTask mapRow(ResultSet rs, int rowNum) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        UUID executionId = rs.getObject("execution_id", UUID.class);
        String activityId = rs.getString("activity_id");
        String activityType = rs.getString("activity_type");
        int attempt = rs.getInt("attempt");
        TaskStatus status = TaskStatus.valueOf(rs.getString("status"));
        JsonNode input = deserializeInput(rs.getString("input_json"));
        Timestamp scheduledTs = rs.getTimestamp("scheduled_at");
        Timestamp startedTs = rs.getTimestamp("started_at");
        String workerId = rs.getString("worker_id");
        return new QueuedTask(
                id,
                executionId,
                activityId,
                activityType,
                attempt,
                status,
                input,
                scheduledTs != null ? scheduledTs.toInstant() : null,
                startedTs != null ? startedTs.toInstant() : null,
                workerId
        );
    }

    private String serializeInput(JsonNode input) {
        try {
            return objectMapper.writeValueAsString(input != null ? input : NullNode.getInstance());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize task input", e);
        }
    }

    private JsonNode deserializeInput(String json) {
        if (json == null || json.isBlank()) {
            return NullNode.getInstance();
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to deserialize task input", e);
        }
    }
}
