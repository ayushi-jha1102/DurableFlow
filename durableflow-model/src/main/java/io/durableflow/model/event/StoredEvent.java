package io.durableflow.model.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Envelope for a persisted history event in PostgreSQL.
 *
 * @param executionId    workflow execution identifier
 * @param sequenceNumber 1-based sequence number per execution
 * @param timestamp      server timestamp when the event was persisted
 * @param type           event type discriminator
 * @param payload        deserialized event payload
 */
public record StoredEvent(
        UUID executionId,
        long sequenceNumber,
        Instant timestamp,
        String type,
        HistoryEvent payload
) {
}
