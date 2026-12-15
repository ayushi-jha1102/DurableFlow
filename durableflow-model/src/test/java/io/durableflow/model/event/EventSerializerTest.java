package io.durableflow.model.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventSerializerTest {

    private final ObjectMapper mapper = EventSerializer.createDefaultObjectMapper();
    private final EventSerializer serializer = new EventSerializer(mapper);

    @Test
    void roundTripsAllHistoryEventTypes() {
        ObjectNode input = mapper.createObjectNode().put("orderId", "ord-123");
        ObjectNode result = mapper.createObjectNode().put("status", "OK");

        List<HistoryEvent> events = List.of(
                new WorkflowStarted(input),
                new ActivityScheduled("reserve", "reserve-stock", 1, input),
                new ActivityStarted("reserve", 1, "worker-1"),
                new ActivityCompleted("reserve", 1, result),
                new ActivityFailed("charge", 1, "timeout", true),
                new ActivitySkipped("notify"),
                new WorkflowCompleted(result),
                new WorkflowFailed("payment declined"),
                new WorkflowCancelled("user requested"),
                new TimerScheduled("wait", UUID.randomUUID(), Instant.parse("2026-12-15T12:00:00Z")),
                new TimerFired("wait", UUID.randomUUID()),
                new TimerCancelled("wait", UUID.randomUUID()),
                new SignalReceived("manager_approved", result),
                new SignalConsumed("approval", "manager_approved", result),
                new ChildWorkflowStarted("child", UUID.randomUUID(), "sub-flow", 1),
                new ChildWorkflowCompleted("child", UUID.randomUUID(), result),
                new ChildWorkflowFailed("child", UUID.randomUUID(), "child boom"),
                new ActivityTimedOut("charge", 1, "lease expired"),
                new ActivityReclaimed("charge", 1, "dead-worker")
        );

        for (HistoryEvent event : events) {
            String json = serializer.serialize(event);
            HistoryEvent deserialized = serializer.deserialize(event.eventType(), json);
            assertThat(deserialized).isEqualTo(event);
        }
    }

    @Test
    void storedEventHoldsMetadata() {
        UUID execId = UUID.randomUUID();
        Instant now = Instant.now();
        WorkflowStarted payload = new WorkflowStarted(mapper.createObjectNode().put("k", "v"));
        StoredEvent stored = new StoredEvent(execId, 1L, now, payload.eventType(), payload);

        assertThat(stored.executionId()).isEqualTo(execId);
        assertThat(stored.sequenceNumber()).isEqualTo(1L);
        assertThat(stored.timestamp()).isEqualTo(now);
        assertThat(stored.type()).isEqualTo("WorkflowStarted");
        assertThat(stored.payload()).isEqualTo(payload);
    }

    @Test
    void rejectsUnknownEventTypeAndInvalidJson() {
        assertThatThrownBy(() -> serializer.deserialize("UnknownEvent", "{}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown event type");

        assertThatThrownBy(() -> serializer.deserialize(WorkflowStarted.TYPE, "not-json"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Failed to deserialize");
    }
}
