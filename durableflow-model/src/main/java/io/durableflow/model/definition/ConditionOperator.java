package io.durableflow.model.definition;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Supported comparison operators for {@link ActivityCondition}.
 */
public enum ConditionOperator {
    @JsonProperty("equals")
    EQUALS,
    @JsonProperty("notEquals")
    NOT_EQUALS
}
