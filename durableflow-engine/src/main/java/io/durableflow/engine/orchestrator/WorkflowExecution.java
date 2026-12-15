package io.durableflow.engine.orchestrator;

import com.fasterxml.jackson.databind.JsonNode;
import io.durableflow.engine.decider.ExecutionStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Summary projection of a workflow execution row in PostgreSQL.
 */
public record WorkflowExecution(
        UUID id,
        String namespace,
        String definitionName,
        int definitionVersion,
        ExecutionStatus status,
        JsonNode input,
        JsonNode result,
        Instant createdAt,
        Instant updatedAt,
        UUID parentExecutionId,
        String parentActivityId
) {
    public WorkflowExecution(
            UUID id,
            String definitionName,
            int definitionVersion,
            ExecutionStatus status,
            JsonNode input,
            JsonNode result,
            Instant createdAt,
            Instant updatedAt
    ) {
        this(id, "default", definitionName, definitionVersion, status, input, result, createdAt, updatedAt, null, null);
    }

    public WorkflowExecution(
            UUID id,
            String definitionName,
            int definitionVersion,
            ExecutionStatus status,
            JsonNode input,
            JsonNode result,
            Instant createdAt,
            Instant updatedAt,
            UUID parentExecutionId,
            String parentActivityId
    ) {
        this(id, "default", definitionName, definitionVersion, status, input, result,
                createdAt, updatedAt, parentExecutionId, parentActivityId);
    }
}
