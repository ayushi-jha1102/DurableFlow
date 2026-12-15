package io.durableflow.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConditionTest {

    private final ObjectMapper mapper = EventSerializer.defaultObjectMapper();

    @Test
    void evaluatesNestedEqualsAndNotEquals() {
        ObjectNode payment = mapper.createObjectNode().put("approved", true).put("attempts", 2);
        ObjectNode root = mapper.createObjectNode();
        root.set("payment", payment);
        root.put("status", "OK");

        assertThat(Condition.equals("pay", "status", "OK").evaluate(root)).isTrue();
        assertThat(Condition.equals("pay", "payment.approved", true).evaluate(root)).isTrue();
        assertThat(Condition.equals("pay", "payment.attempts", 2L).evaluate(root)).isTrue();
        assertThat(Condition.notEquals("pay", "status", "FAILED").evaluate(root)).isTrue();
        assertThat(Condition.equals("pay", "missing.key", "x").evaluate(root)).isFalse();
        assertThat(Condition.equals("pay", "status", "OK").evaluate(null)).isFalse();
    }
}
