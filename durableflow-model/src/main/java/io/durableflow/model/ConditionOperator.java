package io.durableflow.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Supported comparison operators for activity execution conditions.
 */
public enum ConditionOperator {
    EQUALS("equals"),
    NOT_EQUALS("notEquals");

    private final String jsonValue;

    ConditionOperator(String jsonValue) {
        this.jsonValue = jsonValue;
    }

    /**
     * Returns the JSON representation of this operator.
     */
    @JsonValue
    public String toJson() {
        return jsonValue;
    }

    /**
     * Parses a JSON string into a {@link ConditionOperator}.
     */
    @JsonCreator
    public static ConditionOperator fromJson(String value) {
        if (value == null) {
            return null;
        }
        for (ConditionOperator op : values()) {
            if (op.jsonValue.equalsIgnoreCase(value) || op.name().equalsIgnoreCase(value)) {
                return op;
            }
        }
        throw new IllegalArgumentException("Unknown condition operator: " + value);
    }
}
