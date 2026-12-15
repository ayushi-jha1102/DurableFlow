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

    private static final Map<String, Class<? extends HistoryEvent>> TYPE_MAP = Map.of(
            WorkflowStarted.TYPE, WorkflowStarted.class,
            ActivityScheduled.TYPE, ActivityScheduled.class,
            ActivityStarted.TYPE, ActivityStarted.class,
            ActivityCompleted.TYPE, ActivityCompleted.class,
            ActivityFailed.TYPE, ActivityFailed.class,
            ActivitySkipped.TYPE, ActivitySkipped.class,
            WorkflowCompleted.TYPE, WorkflowCompleted.class,
            WorkflowFailed.TYPE, WorkflowFailed.class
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
