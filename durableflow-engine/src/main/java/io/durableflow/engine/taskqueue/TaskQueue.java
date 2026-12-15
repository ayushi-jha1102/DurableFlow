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
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL-backed task queue using {@code SELECT ... FOR UPDATE SKIP LOCKED}
 * with lease ownership, heartbeats, and delayed availability for retry backoff.
 */
@Repository
public class TaskQueue {

    public static final Duration DEFAULT_LEASE_DURATION = Duration.ofSeconds(30);

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public TaskQueue(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    /**
     * Enqueues a new {@code PENDING} task available immediately in the {@code default} namespace.
     */
    @Transactional
    public UUID enqueue(UUID executionId, String activityId, String activityType, int attempt, JsonNode input) {
        return enqueue("default", executionId, activityId, activityType, attempt, input, Instant.now());
    }

    /**
     * Enqueues a new {@code PENDING} task that becomes pollable at {@code availableAt} in the {@code default} namespace.
     */
    @Transactional
    public UUID enqueue(
            UUID executionId,
            String activityId,
            String activityType,
            int attempt,
            JsonNode input,
            Instant availableAt
    ) {
        return enqueue("default", executionId, activityId, activityType, attempt, input, availableAt);
    }

    /**
     * Enqueues a new {@code PENDING} task in the given {@code namespace} that becomes pollable at {@code availableAt}.
     */
    @Transactional
    public UUID enqueue(
            String namespace,
            UUID executionId,
            String activityId,
            String activityType,
            int attempt,
            JsonNode input,
            Instant availableAt
    ) {
        UUID taskId = UUID.randomUUID();
        String ns = normalizeNamespace(namespace);
        String inputJson = serializeInput(input);
        Instant effectiveAvailableAt = availableAt != null ? availableAt : Instant.now();
        jdbcClient.sql("""
                        INSERT INTO tasks (
                            id, namespace, execution_id, activity_id, activity_type,
                            attempt, status, input, available_at
                        )
                        VALUES (
                            :id, :namespace, :executionId, :activityId, :activityType,
                            :attempt, 'PENDING', CAST(:input AS jsonb), :availableAt
                        )
                        """)
                .param("id", taskId)
                .param("namespace", ns)
                .param("executionId", executionId)
                .param("activityId", activityId)
                .param("activityType", activityType)
                .param("attempt", attempt)
                .param("input", inputJson)
                .param("availableAt", Timestamp.from(effectiveAvailableAt))
                .update();
        return taskId;
    }

    /**
     * Atomically claims one ready {@code PENDING} task in the {@code default} namespace.
     */
    @Transactional
    public Optional<QueuedTask> poll(List<String> activityTypes, String workerId) {
        return poll("default", activityTypes, workerId, DEFAULT_LEASE_DURATION);
    }

    /**
     * Atomically claims one ready {@code PENDING} task in the {@code default} namespace with a custom lease duration.
     */
    @Transactional
    public Optional<QueuedTask> poll(List<String> activityTypes, String workerId, Duration leaseDuration) {
        return poll("default", activityTypes, workerId, leaseDuration);
    }

    /**
     * Atomically claims one ready {@code PENDING} task matching {@code namespace} and {@code activityTypes}
     * with a custom lease duration.
     */
    @Transactional
    public Optional<QueuedTask> poll(
            String namespace,
            List<String> activityTypes,
            String workerId,
            Duration leaseDuration
    ) {
        Objects.requireNonNull(workerId, "workerId must not be null");
        if (activityTypes == null || activityTypes.isEmpty()) {
            return Optional.empty();
        }

        String ns = normalizeNamespace(namespace);
        Instant now = Instant.now();
        Optional<QueuedTask> candidate = jdbcClient.sql("""
                        SELECT id, namespace, execution_id, activity_id, activity_type, attempt, status,
                               input::text AS input_json, scheduled_at, started_at, worker_id,
                               lease_owner, lease_expires_at, heartbeat_at
                        FROM tasks
                        WHERE namespace = :namespace
                          AND status = 'PENDING'
                          AND available_at <= :now
                          AND activity_type IN (:activityTypes)
                        ORDER BY available_at ASC, scheduled_at ASC
                        FOR UPDATE SKIP LOCKED
                        LIMIT 1
                        """)
                .param("namespace", ns)
                .param("now", Timestamp.from(now))
                .param("activityTypes", activityTypes)
                .query(this::mapRow)
                .optional();

        if (candidate.isEmpty()) {
            return Optional.empty();
        }

        QueuedTask task = candidate.get();
        Instant leaseExpiresAt = now.plus(leaseDuration != null ? leaseDuration : DEFAULT_LEASE_DURATION);
        jdbcClient.sql("""
                        UPDATE tasks
                        SET status = 'RUNNING',
                            started_at = :now,
                            worker_id = :workerId,
                            lease_owner = :workerId,
                            heartbeat_at = :now,
                            lease_expires_at = :leaseExpiresAt
                        WHERE id = :taskId
                        """)
                .param("now", Timestamp.from(now))
                .param("workerId", workerId)
                .param("leaseExpiresAt", Timestamp.from(leaseExpiresAt))
                .param("taskId", task.id())
                .update();

        return Optional.of(new QueuedTask(
                task.id(),
                task.namespace(),
                task.executionId(),
                task.activityId(),
                task.activityType(),
                task.attempt(),
                TaskStatus.RUNNING,
                task.input(),
                task.scheduledAt(),
                now,
                workerId,
                workerId,
                leaseExpiresAt,
                now
        ));
    }

    /**
     * Extends the lease of a {@code RUNNING} task on heartbeat.
     *
     * @return {@code true} if the task is still {@code RUNNING} and its lease was extended
     */
    @Transactional
    public boolean heartbeat(UUID taskId, Duration leaseDuration) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(leaseDuration != null ? leaseDuration : DEFAULT_LEASE_DURATION);
        int updated = jdbcClient.sql("""
                        UPDATE tasks
                        SET heartbeat_at = :now,
                            lease_expires_at = :expiresAt
                        WHERE id = :taskId AND status = 'RUNNING'
                        """)
                .param("now", Timestamp.from(now))
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("taskId", taskId)
                .update();
        return updated > 0;
    }

    /**
     * Claims up to {@code limit} expired {@code RUNNING} tasks and marks them {@code FAILED}
     * so they can be reclaimed and retried or failed by the orchestrator.
     */
    @Transactional
    public List<QueuedTask> claimExpiredTasks(int limit) {
        Timestamp now = Timestamp.from(Instant.now());
        List<QueuedTask> expired = jdbcClient.sql("""
                        SELECT id, namespace, execution_id, activity_id, activity_type, attempt, status,
                               input::text AS input_json, scheduled_at, started_at, worker_id,
                               lease_owner, lease_expires_at, heartbeat_at
                        FROM tasks
                        WHERE status = 'RUNNING'
                          AND lease_expires_at IS NOT NULL
                          AND lease_expires_at < :now
                        ORDER BY lease_expires_at ASC
                        FOR UPDATE SKIP LOCKED
                        LIMIT :limit
                        """)
                .param("now", now)
                .param("limit", limit)
                .query(this::mapRow)
                .list();

        for (QueuedTask task : expired) {
            jdbcClient.sql("UPDATE tasks SET status = 'FAILED' WHERE id = :taskId")
                    .param("taskId", task.id())
                    .update();
        }
        return expired;
    }

    /**
     * Marks all {@code PENDING} or {@code RUNNING} tasks for an execution as {@code FAILED} on cancellation.
     */
    @Transactional
    public void cancelByExecutionId(UUID executionId) {
        jdbcClient.sql("""
                        UPDATE tasks
                        SET status = 'FAILED'
                        WHERE execution_id = :executionId AND status IN ('PENDING', 'RUNNING')
                        """)
                .param("executionId", executionId)
                .update();
    }

    @Transactional
    public void complete(UUID taskId) {
        jdbcClient.sql("UPDATE tasks SET status = 'COMPLETED' WHERE id = :taskId")
                .param("taskId", taskId)
                .update();
    }

    @Transactional
    public void fail(UUID taskId) {
        jdbcClient.sql("UPDATE tasks SET status = 'FAILED' WHERE id = :taskId")
                .param("taskId", taskId)
                .update();
    }

    @Transactional(readOnly = true)
    public Optional<QueuedTask> findById(UUID taskId) {
        return jdbcClient.sql("""
                        SELECT id, namespace, execution_id, activity_id, activity_type, attempt, status,
                               input::text AS input_json, scheduled_at, started_at, worker_id,
                               lease_owner, lease_expires_at, heartbeat_at
                        FROM tasks
                        WHERE id = :taskId
                        """)
                .param("taskId", taskId)
                .query(this::mapRow)
                .optional();
    }

    private QueuedTask mapRow(ResultSet rs, int rowNum) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        String namespace = rs.getString("namespace");
        UUID executionId = rs.getObject("execution_id", UUID.class);
        String activityId = rs.getString("activity_id");
        String activityType = rs.getString("activity_type");
        int attempt = rs.getInt("attempt");
        TaskStatus status = TaskStatus.valueOf(rs.getString("status"));
        JsonNode input = deserializeInput(rs.getString("input_json"));
        Timestamp scheduledTs = rs.getTimestamp("scheduled_at");
        Timestamp startedTs = rs.getTimestamp("started_at");
        String workerId = rs.getString("worker_id");
        String leaseOwner = rs.getString("lease_owner");
        Timestamp leaseExpiresTs = rs.getTimestamp("lease_expires_at");
        Timestamp heartbeatTs = rs.getTimestamp("heartbeat_at");
        return new QueuedTask(
                id,
                namespace,
                executionId,
                activityId,
                activityType,
                attempt,
                status,
                input,
                scheduledTs != null ? scheduledTs.toInstant() : null,
                startedTs != null ? startedTs.toInstant() : null,
                workerId,
                leaseOwner,
                leaseExpiresTs != null ? leaseExpiresTs.toInstant() : null,
                heartbeatTs != null ? heartbeatTs.toInstant() : null
        );
    }

    private static String normalizeNamespace(String namespace) {
        return (namespace == null || namespace.isBlank()) ? "default" : namespace.trim();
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
