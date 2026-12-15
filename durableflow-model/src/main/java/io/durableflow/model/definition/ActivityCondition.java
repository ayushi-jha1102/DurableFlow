package io.durableflow.model.definition;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Conditional guard evaluated against a previous activity's JSON result.
 * If the condition evaluates to {@code false}, the activity is marked {@code SKIPPED}
 * and counts as finished for downstream dependents.
 *
 * @param activityId id of the upstream activity whose result is inspected
 * @param key        dot-separated JSON path-like key within the activity result (e.g. {@code "status"} or {@code "payment.approved"})
 * @param operator   comparison operator ({@code equals} or {@code notEquals})
 * @param expected   expected JSON value to compare against
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record ActivityCondition(
        String activityId,
        String key,
        ConditionOperator operator,
        JsonNode expected
) {
}
