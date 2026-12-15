package io.durableflow.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Envelope representing a persisted history event with sequence and timing metadata.
 *
 * @param executionId    workflow execution identifier
 * @param sequenceNumber 1-based monotonic sequence number within the execution
 * @param timestamp      UTC timestamp when the event was persisted
 * @param type           canonical event type name
 * @param event          deserialized {@link HistoryEvent} payload
 */
public record StoredEvent(
        UUID executionId,
        long sequenceNumber,
        Instant timestamp,
        String type,
        HistoryEvent event
) {
}
