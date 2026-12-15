package io.durableflow.model;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Immutable domain event recorded in an execution's append-only history.
 * Additional event variants (timers, signals) can be added to this sealed hierarchy in later phases.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "eventType")
@JsonSubTypes({
        @JsonSubTypes.Type(value = HistoryEvent.WorkflowStarted.class, name = "WorkflowStarted"),
        @JsonSubTypes.Type(value = HistoryEvent.ActivityScheduled.class, name = "ActivityScheduled"),
        @JsonSubTypes.Type(value = HistoryEvent.ActivityStarted.class, name = "ActivityStarted"),
        @JsonSubTypes.Type(value = HistoryEvent.ActivityCompleted.class, name = "ActivityCompleted"),
        @JsonSubTypes.Type(value = HistoryEvent.ActivityFailed.class, name = "ActivityFailed"),
        @JsonSubTypes.Type(value = HistoryEvent.ActivitySkipped.class, name = "ActivitySkipped"),
        @JsonSubTypes.Type(value = HistoryEvent.WorkflowCompleted.class, name = "WorkflowCompleted"),
        @JsonSubTypes.Type(value = HistoryEvent.WorkflowFailed.class, name = "WorkflowFailed")
})
public sealed interface HistoryEvent permits
        HistoryEvent.WorkflowStarted,
        HistoryEvent.ActivityScheduled,
        HistoryEvent.ActivityStarted,
        HistoryEvent.ActivityCompleted,
        HistoryEvent.ActivityFailed,
        HistoryEvent.ActivitySkipped,
        HistoryEvent.WorkflowCompleted,
        HistoryEvent.WorkflowFailed {

    /**
     * Returns the canonical type name persisted alongside the JSON payload.
     */
    String eventType();

    record WorkflowStarted(JsonNode input) implements HistoryEvent {
        @Override
        public String eventType() {
            return "WorkflowStarted";
        }
    }

    record ActivityScheduled(String activityId, String type, int attempt, JsonNode input) implements HistoryEvent {
        @Override
        public String eventType() {
            return "ActivityScheduled";
        }
    }

    record ActivityStarted(String activityId, int attempt, String workerId) implements HistoryEvent {
        @Override
        public String eventType() {
            return "ActivityStarted";
        }
    }

    record ActivityCompleted(String activityId, int attempt, JsonNode result) implements HistoryEvent {
        @Override
        public String eventType() {
            return "ActivityCompleted";
        }
    }

    record ActivityFailed(String activityId, int attempt, String error, boolean retryable) implements HistoryEvent {
        @Override
        public String eventType() {
            return "ActivityFailed";
        }
    }

    record ActivitySkipped(String activityId) implements HistoryEvent {
        @Override
        public String eventType() {
            return "ActivitySkipped";
        }
    }

    record WorkflowCompleted(JsonNode result) implements HistoryEvent {
        @Override
        public String eventType() {
            return "WorkflowCompleted";
        }
    }

    record WorkflowFailed(String reason) implements HistoryEvent {
        @Override
        public String eventType() {
            return "WorkflowFailed";
        }
    }
}
