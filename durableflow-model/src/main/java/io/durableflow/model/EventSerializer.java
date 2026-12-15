package io.durableflow.model;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.util.Map;

/**
 * Serializes and deserializes {@link HistoryEvent} and {@link WorkflowDefinition} payloads to/from JSON.
 */
public final class EventSerializer {

    private static final Map<String, Class<? extends HistoryEvent>> EVENT_TYPES = Map.of(
            "WorkflowStarted", HistoryEvent.WorkflowStarted.class,
            "ActivityScheduled", HistoryEvent.ActivityScheduled.class,
            "ActivityStarted", HistoryEvent.ActivityStarted.class,
            "ActivityCompleted", HistoryEvent.ActivityCompleted.class,
            "ActivityFailed", HistoryEvent.ActivityFailed.class,
            "ActivitySkipped", HistoryEvent.ActivitySkipped.class,
            "WorkflowCompleted", HistoryEvent.WorkflowCompleted.class,
            "WorkflowFailed", HistoryEvent.WorkflowFailed.class
    );

    private final ObjectMapper objectMapper;

    public EventSerializer() {
        this(defaultObjectMapper());
    }

    public EventSerializer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Creates a pre-configured {@link ObjectMapper} for DurableFlow models.
     */
    public static ObjectMapper defaultObjectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /**
     * Serializes a {@link HistoryEvent} into a JSON string.
     */
    public String serialize(HistoryEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize history event: " + event, e);
        }
    }

    /**
     * Deserializes a JSON payload into a {@link HistoryEvent} using its explicit {@code eventType}.
     */
    public HistoryEvent deserialize(String eventType, String json) {
        Class<? extends HistoryEvent> targetClass = EVENT_TYPES.get(eventType);
        if (targetClass == null) {
            throw new IllegalArgumentException("Unknown history event type: " + eventType);
        }
        try {
            return objectMapper.readValue(json, targetClass);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to deserialize event of type " + eventType, e);
        }
    }

    /**
     * Serializes a {@link WorkflowDefinition} to JSON.
     */
    public String serializeDefinition(WorkflowDefinition definition) {
        try {
            return objectMapper.writeValueAsString(definition);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize workflow definition", e);
        }
    }

    /**
     * Deserializes a {@link WorkflowDefinition} from JSON.
     */
    public WorkflowDefinition deserializeDefinition(String json) {
        try {
            return objectMapper.readValue(json, WorkflowDefinition.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to deserialize workflow definition", e);
        }
    }
}
