package io.durableflow.server.rest;

import io.durableflow.engine.decider.ExecutionStatus;

import java.util.UUID;

/**
 * Response body for {@code POST /api/v1/executions}.
 */
public record StartExecutionResponse(
        UUID executionId,
        String namespace,
        String definitionName,
        int definitionVersion,
        ExecutionStatus status
) {
    public StartExecutionResponse(
            UUID executionId,
            String definitionName,
            int definitionVersion,
            ExecutionStatus status
    ) {
        this(executionId, "default", definitionName, definitionVersion, status);
    }
}
