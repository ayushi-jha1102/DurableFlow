package io.durableflow.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventSerializerTest {

    private final EventSerializer serializer = new EventSerializer();
    private final ObjectMapper mapper = EventSerializer.defaultObjectMapper();

    @Test
    void roundTripsAllHistoryEvents() {
        ObjectNode payload = mapper.createObjectNode().put("orderId", "ord-123").put("amount", 42);

        List<HistoryEvent> events = List.of(
                new HistoryEvent.WorkflowStarted(payload),
                new HistoryEvent.ActivityScheduled("reserve", "reserve-stock", 1, payload),
                new HistoryEvent.ActivityStarted("reserve", 1, "worker-1"),
                new HistoryEvent.ActivityCompleted("reserve", 1, payload),
                new HistoryEvent.ActivityFailed("charge", 1, "gateway timeout", true),
                new HistoryEvent.ActivitySkipped("ship"),
                new HistoryEvent.WorkflowCompleted(payload),
                new HistoryEvent.WorkflowFailed("payment declined")
        );

        for (HistoryEvent event : events) {
            String json = serializer.serialize(event);
            HistoryEvent restored = serializer.deserialize(event.eventType(), json);
            assertThat(restored).isEqualTo(event);
        }
    }

    @Test
    void roundTripsWorkflowDefinition() {
        WorkflowDefinition def = WorkflowDefinition.builder("order-flow")
                .version(2)
                .activity("step1", "reserve-stock")
                .activity("step2", "charge-payment", b -> b
                        .dependsOn("step1")
                        .condition(Condition.notEquals("step1", "outOfStock", true))
                        .retryPolicy(RetryPolicy.builder().maxAttempts(3).initialIntervalMs(500).build()))
                .build();

        String json = serializer.serializeDefinition(def);
        WorkflowDefinition restored = serializer.deserializeDefinition(json);

        assertThat(restored).isEqualTo(def);
        assertThat(restored.findActivity("step2")).isPresent();
    }

    @Test
    void throwsOnUnknownEventType() {
        assertThatThrownBy(() -> serializer.deserialize("UnknownEvent", "{}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown history event type");
    }
}
