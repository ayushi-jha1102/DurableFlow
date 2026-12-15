package io.durableflow.server.rest;

import io.durableflow.engine.decider.ExecutionStatus;

import java.util.UUID;

/**
 * Response body for {@code POST /api/v1/executions}.
 *
 * @param executionId       unique id of the started execution
 * @param definitionName    workflow definition name
 * @param definitionVersion pinned workflow definition version
 * @param status            initial execution status
 */
public record StartExecutionResponse(
        UUID executionId,
        String definitionName,
        int definitionVersion,
        ExecutionStatus status
) {
}
