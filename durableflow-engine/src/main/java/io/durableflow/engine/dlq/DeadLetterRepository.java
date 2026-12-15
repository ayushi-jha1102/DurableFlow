package io.durableflow.engine.dlq;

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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL-backed repository for {@code dead_letter_tasks}.
 */
@Repository
public class DeadLetterRepository {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public DeadLetterRepository(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Transactional
    public UUID record(
            String namespace,
            UUID taskId,
            UUID executionId,
            String activityId,
            String activityType,
            int attempt,
            String lastError,
            JsonNode payload
    ) {
        UUID dlqId = UUID.randomUUID();
        String ns = (namespace == null || namespace.isBlank()) ? "default" : namespace;
        String payloadJson = toJson(payload != null ? payload : NullNode.getInstance());
        jdbcClient.sql("""
                        INSERT INTO dead_letter_tasks (
                            dlq_id, namespace, task_id, execution_id, activity_id,
                            activity_type, attempt, last_error, payload
                        )
                        VALUES (
                            :dlqId, :namespace, :taskId, :executionId, :activityId,
                            :activityType, :attempt, :lastError, CAST(:payload AS jsonb)
                        )
                        """)
                .param("dlqId", dlqId)
                .param("namespace", ns)
                .param("taskId", taskId)
                .param("executionId", executionId)
                .param("activityId", activityId)
                .param("activityType", activityType)
                .param("attempt", attempt)
                .param("lastError", lastError)
                .param("payload", payloadJson)
                .update();
        return dlqId;
    }

    @Transactional(readOnly = true)
    public Optional<DeadLetterTask> findById(UUID dlqId) {
        return jdbcClient.sql("""
                        SELECT dlq_id, namespace, task_id, execution_id, activity_id,
                               activity_type, attempt, last_error, payload::text AS payload_json,
                               failed_at, replayed_at
                        FROM dead_letter_tasks
                        WHERE dlq_id = :dlqId
                        """)
                .param("dlqId", dlqId)
                .query(this::mapRow)
                .optional();
    }

    @Transactional(readOnly = true)
    public List<DeadLetterTask> list(String namespace, int page, int pageSize) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        int offset = safePage * safeSize;

        StringBuilder sql = new StringBuilder("""
                SELECT dlq_id, namespace, task_id, execution_id, activity_id,
                       activity_type, attempt, last_error, payload::text AS payload_json,
                       failed_at, replayed_at
                FROM dead_letter_tasks
                WHERE 1=1
                """);
        if (namespace != null && !namespace.isBlank()) {
            sql.append(" AND namespace = :namespace");
        }
        sql.append(" ORDER BY failed_at DESC LIMIT :limit OFFSET :offset");

        JdbcClient.StatementSpec spec = jdbcClient.sql(sql.toString())
                .param("limit", safeSize)
                .param("offset", offset);
        if (namespace != null && !namespace.isBlank()) {
            spec = spec.param("namespace", namespace);
        }
        return spec.query(this::mapRow).list();
    }

    @Transactional
    public boolean markReplayed(UUID dlqId) {
        int updated = jdbcClient.sql("""
                        UPDATE dead_letter_tasks
                        SET replayed_at = NOW()
                        WHERE dlq_id = :dlqId AND replayed_at IS NULL
                        """)
                .param("dlqId", dlqId)
                .update();
        return updated > 0;
    }

    private DeadLetterTask mapRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp failedTs = rs.getTimestamp("failed_at");
        Timestamp replayedTs = rs.getTimestamp("replayed_at");
        return new DeadLetterTask(
                rs.getObject("dlq_id", UUID.class),
                rs.getString("namespace"),
                rs.getObject("task_id", UUID.class),
                rs.getObject("execution_id", UUID.class),
                rs.getString("activity_id"),
                rs.getString("activity_type"),
                rs.getInt("attempt"),
                rs.getString("last_error"),
                fromJson(rs.getString("payload_json")),
                failedTs != null ? failedTs.toInstant() : null,
                replayedTs != null ? replayedTs.toInstant() : null
        );
    }

    private String toJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize DLQ payload", e);
        }
    }

    private JsonNode fromJson(String json) {
        if (json == null || json.isBlank()) {
            return NullNode.getInstance();
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to deserialize DLQ payload", e);
        }
    }
}
