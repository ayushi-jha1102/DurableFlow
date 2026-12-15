package io.durableflow.engine.signal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * PostgreSQL-backed repository for external {@code workflow_signals}.
 */
@Repository
public class SignalRepository {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public SignalRepository(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Transactional
    public UUID record(UUID executionId, String signalName, JsonNode payload) {
        return record("default", executionId, signalName, payload);
    }

    @Transactional
    public UUID record(String namespace, UUID executionId, String signalName, JsonNode payload) {
        UUID signalId = UUID.randomUUID();
        String ns = (namespace == null || namespace.isBlank()) ? "default" : namespace.trim();
        String json = toJson(payload != null ? payload : NullNode.getInstance());
        jdbcClient.sql("""
                        INSERT INTO workflow_signals (signal_id, namespace, execution_id, signal_name, payload)
                        VALUES (:signalId, :namespace, :executionId, :signalName, CAST(:payload AS jsonb))
                        """)
                .param("signalId", signalId)
                .param("namespace", ns)
                .param("executionId", executionId)
                .param("signalName", signalName)
                .param("payload", json)
                .update();
        return signalId;
    }

    @Transactional
    public void markOldestConsumed(UUID executionId, String signalName) {
        jdbcClient.sql("""
                        UPDATE workflow_signals
                        SET consumed_at = NOW()
                        WHERE signal_id = (
                            SELECT signal_id
                            FROM workflow_signals
                            WHERE execution_id = :executionId
                              AND signal_name = :signalName
                              AND consumed_at IS NULL
                            ORDER BY received_at ASC
                            LIMIT 1
                        )
                        """)
                .param("executionId", executionId)
                .param("signalName", signalName)
                .update();
    }

    private String toJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize signal payload", e);
        }
    }
}
