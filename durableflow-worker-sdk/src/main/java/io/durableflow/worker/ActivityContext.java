package io.durableflow.worker;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

/**
 * Execution context passed to an activity handler for a single task attempt.
 */
public final class ActivityContext {

    private final UUID executionId;
    private final String activityId;
    private final int attempt;
    private final JsonNode input;
    private final ObjectMapper objectMapper;

    public ActivityContext(
            UUID executionId,
            String activityId,
            int attempt,
            JsonNode input,
            ObjectMapper objectMapper
    ) {
        this.executionId = Objects.requireNonNull(executionId, "executionId must not be null");
        this.activityId = Objects.requireNonNull(activityId, "activityId must not be null");
        this.attempt = attempt;
        this.input = input;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public UUID executionId() {
        return executionId;
    }

    public String activityId() {
        return activityId;
    }

    public int attempt() {
        return attempt;
    }

    public JsonNode input() {
        return input;
    }

    /**
     * Deserializes the JSON input into the target Java type using Jackson.
     *
     * @param targetType target class
     * @param <T>        target type
     * @return deserialized input
     */
    public <T> T inputAs(Class<T> targetType) {
        try {
            return objectMapper.treeToValue(input, targetType);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to deserialize activity input to " + targetType.getName(), e);
        }
    }

    /**
     * Deterministic idempotency key for this activity within its workflow execution:
     * {@code executionId + ":" + activityId}.
     *
     * @return idempotency key
     */
    public String idempotencyKey() {
        return executionId + ":" + activityId;
    }
}
