package io.durableflow.engine.eventstore;

import io.durableflow.model.event.EventSerializer;
import io.durableflow.model.event.HistoryEvent;
import io.durableflow.model.event.StoredEvent;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * PostgreSQL-backed append-only event store with optimistic concurrency control.
 */
@Repository
public class EventStore {

    private final JdbcClient jdbcClient;
    private final EventSerializer serializer;

    public EventStore(JdbcClient jdbcClient, EventSerializer serializer) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.serializer = Objects.requireNonNull(serializer, "serializer must not be null");
    }

    /**
     * Atomically appends events to an execution's history if the current maximum sequence
     * number matches {@code expectedLastSequence}.
     *
     * @param executionId          workflow execution id
     * @param expectedLastSequence expected latest sequence number (0 if no events exist yet)
     * @param events               ordered list of events to append
     * @throws ConcurrencyConflictException if another writer committed a conflicting sequence number
     */
    @Transactional
    public void append(UUID executionId, long expectedLastSequence, List<HistoryEvent> events) {
        Objects.requireNonNull(executionId, "executionId must not be null");
        Objects.requireNonNull(events, "events must not be null");
        if (events.isEmpty()) {
            return;
        }

        Long currentMax = jdbcClient.sql(
                        "SELECT COALESCE(MAX(sequence_number), 0) FROM history_events WHERE execution_id = :executionId")
                .param("executionId", executionId)
                .query(Long.class)
                .single();

        if (currentMax != expectedLastSequence) {
            throw new ConcurrencyConflictException(
                    executionId,
                    expectedLastSequence,
                    "Expected last sequence " + expectedLastSequence + " for execution " + executionId
                            + " but found " + currentMax);
        }

        long seq = expectedLastSequence;
        for (HistoryEvent event : events) {
            seq++;
            String json = serializer.serialize(event);
            try {
                jdbcClient.sql("""
                                INSERT INTO history_events (execution_id, sequence_number, event_type, payload)
                                VALUES (:executionId, :sequenceNumber, :eventType, CAST(:payload AS jsonb))
                                """)
                        .param("executionId", executionId)
                        .param("sequenceNumber", seq)
                        .param("eventType", event.eventType())
                        .param("payload", json)
                        .update();
            } catch (DuplicateKeyException ex) {
                throw new ConcurrencyConflictException(
                        executionId,
                        expectedLastSequence,
                        "Concurrent append conflict at sequence " + seq + " for execution " + executionId,
                        ex);
            }
        }

        String namespace = jdbcClient.sql("SELECT namespace FROM executions WHERE id = :executionId")
                .param("executionId", executionId)
                .query(String.class)
                .optional()
                .orElse("default");
        String notifyPayload = "{\"executionId\":\"" + executionId
                + "\",\"namespace\":\"" + namespace.replace("\"", "")
                + "\",\"sequence\":" + seq
                + ",\"eventType\":\"" + events.getLast().eventType() + "\"}";
        jdbcClient.sql("SELECT pg_notify('durableflow_events', :payload)")
                .param("payload", notifyPayload)
                .query(String.class)
                .optional();
    }

    /**
     * Loads the full ordered event history for an execution.
     *
     * @param executionId workflow execution id
     * @return events ordered by {@code sequence_number} ascending
     */
    @Transactional(readOnly = true)
    public List<StoredEvent> load(UUID executionId) {
        Objects.requireNonNull(executionId, "executionId must not be null");
        return jdbcClient.sql("""
                        SELECT execution_id, sequence_number, created_at, event_type, payload::text AS payload_json
                        FROM history_events
                        WHERE execution_id = :executionId
                        ORDER BY sequence_number ASC
                        """)
                .param("executionId", executionId)
                .query((rs, rowNum) -> {
                    UUID execId = rs.getObject("execution_id", UUID.class);
                    long seq = rs.getLong("sequence_number");
                    Timestamp ts = rs.getTimestamp("created_at");
                    Instant timestamp = ts != null ? ts.toInstant() : Instant.now();
                    String eventType = rs.getString("event_type");
                    String payloadJson = rs.getString("payload_json");
                    HistoryEvent payload = serializer.deserialize(eventType, payloadJson);
                    return new StoredEvent(execId, seq, timestamp, eventType, payload);
                })
                .list();
    }
}
