package io.durableflow.model.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.util.Map;
import java.util.Objects;

/**
 * Serializes and deserializes {@link HistoryEvent} payloads to and from JSON.
 */
public final class EventSerializer {

    private static final Map<String, Class<? extends HistoryEvent>> TYPE_MAP = Map.ofEntries(
            Map.entry(WorkflowStarted.TYPE, WorkflowStarted.class),
            Map.entry(ActivityScheduled.TYPE, ActivityScheduled.class),
            Map.entry(ActivityStarted.TYPE, ActivityStarted.class),
            Map.entry(ActivityCompleted.TYPE, ActivityCompleted.class),
            Map.entry(ActivityFailed.TYPE, ActivityFailed.class),
            Map.entry(ActivitySkipped.TYPE, ActivitySkipped.class),
            Map.entry(WorkflowCompleted.TYPE, WorkflowCompleted.class),
            Map.entry(WorkflowFailed.TYPE, WorkflowFailed.class),
            Map.entry(WorkflowCancelled.TYPE, WorkflowCancelled.class),
            Map.entry(TimerScheduled.TYPE, TimerScheduled.class),
            Map.entry(TimerFired.TYPE, TimerFired.class),
            Map.entry(TimerCancelled.TYPE, TimerCancelled.class),
            Map.entry(SignalReceived.TYPE, SignalReceived.class),
            Map.entry(SignalConsumed.TYPE, SignalConsumed.class),
            Map.entry(ChildWorkflowStarted.TYPE, ChildWorkflowStarted.class),
            Map.entry(ChildWorkflowCompleted.TYPE, ChildWorkflowCompleted.class),
            Map.entry(ChildWorkflowFailed.TYPE, ChildWorkflowFailed.class),
            Map.entry(ActivityTimedOut.TYPE, ActivityTimedOut.class),
            Map.entry(ActivityReclaimed.TYPE, ActivityReclaimed.class)
    );

    private final ObjectMapper objectMapper;

    /**
     * Creates an {@link EventSerializer} with a default configured {@link ObjectMapper}.
     */
    public EventSerializer() {
        this(createDefaultObjectMapper());
    }

    /**
     * Creates an {@link EventSerializer} using the provided {@link ObjectMapper}.
     *
     * @param objectMapper Jackson object mapper
     */
    public EventSerializer(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    /**
     * Serializes a {@link HistoryEvent} to its JSON representation.
     *
     * @param event event to serialize
     * @return JSON string
     */
    public String serialize(HistoryEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize event of type " + event.eventType(), e);
        }
    }

    /**
     * Deserializes a JSON payload into the concrete {@link HistoryEvent} matching {@code eventType}.
     *
     * @param eventType stored event type discriminator
     * @param json      JSON payload string
     * @return deserialized history event
     */
    public HistoryEvent deserialize(String eventType, String json) {
        Objects.requireNonNull(eventType, "eventType must not be null");
        Objects.requireNonNull(json, "json must not be null");
        Class<? extends HistoryEvent> clazz = TYPE_MAP.get(eventType);
        if (clazz == null) {
            throw new IllegalArgumentException("Unknown event type: " + eventType);
        }
        try {
            return objectMapper.readValue(json, clazz);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to deserialize event of type " + eventType, e);
        }
    }

    /**
     * Creates a standard {@link ObjectMapper} configured for DurableFlow model types.
     *
     * @return configured ObjectMapper
     */
    public static ObjectMapper createDefaultObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return mapper;
    }
}
