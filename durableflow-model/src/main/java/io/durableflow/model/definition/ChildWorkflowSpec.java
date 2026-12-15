package io.durableflow.model.definition;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Reference to a registered child workflow to invoke as an activity step.
 *
 * @param name    workflow definition name
 * @param version optional pinned version; if {@code null}, the latest registered version is used
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChildWorkflowSpec(String name, Integer version) {
}
