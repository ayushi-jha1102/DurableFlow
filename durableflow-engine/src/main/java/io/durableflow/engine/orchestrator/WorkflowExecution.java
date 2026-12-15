package io.durableflow.engine.orchestrator;

import com.fasterxml.jackson.databind.JsonNode;
import io.durableflow.engine.decider.ExecutionStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Summary projection of a workflow execution row in PostgreSQL.
 *
 * @param id                unique execution identifier
 * @param definitionName    workflow definition name
 * @param definitionVersion pinned workflow definition version
 * @param status            current execution status
 * @param input             initial JSON input
 * @param result            final JSON result (nullable until completed)
 * @param createdAt         creation timestamp
 * @param updatedAt         last update timestamp
 */
public record WorkflowExecution(
        UUID id,
        String definitionName,
        int definitionVersion,
        ExecutionStatus status,
        JsonNode input,
        JsonNode result,
        Instant createdAt,
        Instant updatedAt
) {
}
