package io.durableflow.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.util.Objects;

/**
 * Simple condition evaluated against the JSON result of a preceding activity.
 *
 * @param activityId    id of the completed activity whose result is inspected
 * @param key           dot-separated JSON path-like key (e.g. {@code "payment.status"})
 * @param operator      comparison operator ({@code equals} or {@code notEquals})
 * @param expectedValue expected JSON value to compare against
 */
public record Condition(
        @JsonProperty("activityId") String activityId,
        @JsonProperty("key") String key,
        @JsonProperty("operator") ConditionOperator operator,
        @JsonProperty("expectedValue") JsonNode expectedValue
) {
    @JsonCreator
    public Condition {
        // Validation is performed by DefinitionValidator so all errors are collected together.
    }

    public static Condition equals(String activityId, String key, String expectedValue) {
        return new Condition(activityId, key, ConditionOperator.EQUALS,
                expectedValue == null ? NullNode.getInstance() : TextNode.valueOf(expectedValue));
    }

    public static Condition equals(String activityId, String key, boolean expectedValue) {
        return new Condition(activityId, key, ConditionOperator.EQUALS, BooleanNode.valueOf(expectedValue));
    }

    public static Condition equals(String activityId, String key, long expectedValue) {
        return new Condition(activityId, key, ConditionOperator.EQUALS, LongNode.valueOf(expectedValue));
    }

    public static Condition notEquals(String activityId, String key, String expectedValue) {
        return new Condition(activityId, key, ConditionOperator.NOT_EQUALS,
                expectedValue == null ? NullNode.getInstance() : TextNode.valueOf(expectedValue));
    }

    public static Condition notEquals(String activityId, String key, boolean expectedValue) {
        return new Condition(activityId, key, ConditionOperator.NOT_EQUALS, BooleanNode.valueOf(expectedValue));
    }

    /**
     * Evaluates this condition against the given activity result JSON node.
     *
     * @param result the JSON result of {@link #activityId()}, may be null
     * @return true if the condition holds, false otherwise
     */
    public boolean evaluate(JsonNode result) {
        JsonNode actual = extractByPath(result, key);
        boolean matches = valuesEqual(actual, expectedValue);
        return switch (operator) {
            case EQUALS -> matches;
            case NOT_EQUALS -> !matches;
        };
    }

    private static JsonNode extractByPath(JsonNode root, String path) {
        if (root == null || root.isNull() || path == null || path.isBlank()) {
            return NullNode.getInstance();
        }
        String[] segments = path.split("\\.");
        JsonNode current = root;
        for (String segment : segments) {
            if (current == null || !current.isObject()) {
                return NullNode.getInstance();
            }
            current = current.get(segment);
            if (current == null) {
                return NullNode.getInstance();
            }
        }
        return current;
    }

    private static boolean valuesEqual(JsonNode actual, JsonNode expected) {
        JsonNode a = actual == null ? NullNode.getInstance() : actual;
        JsonNode e = expected == null ? NullNode.getInstance() : expected;
        if (a.isNumber() && e.isNumber()) {
            return a.decimalValue().compareTo(e.decimalValue()) == 0;
        }
        return Objects.equals(a, e);
    }
}
