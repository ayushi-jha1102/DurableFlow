package io.durableflow.server.rest;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Request body for {@code POST /api/v1/executions}.
 *
 * @param definition workflow definition name
 * @param input      initial JSON input payload
 * @param namespace  optional tenant/isolation namespace (defaults to {@code "default"})
 */
public record StartExecutionRequest(String definition, JsonNode input, String namespace) {

    public StartExecutionRequest(String definition, JsonNode input) {
        this(definition, input, "default");
    }
}
