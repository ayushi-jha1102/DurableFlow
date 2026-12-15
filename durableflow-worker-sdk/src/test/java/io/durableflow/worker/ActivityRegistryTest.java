package io.durableflow.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ActivityRegistryTest {

    public static class SampleActivities {
        @Activity("greet")
        public Map<String, String> greet(ActivityContext ctx) {
            return Map.of("hello", ctx.input().get("name").asText());
        }
    }

    @Test
    void registersFunctionalAndAnnotatedHandlers() throws Exception {
        ActivityRegistry registry = new ActivityRegistry()
                .register("ping", ctx -> Map.of("key", ctx.idempotencyKey()))
                .registerAnnotated(new SampleActivities());

        assertThat(registry.registeredTypes()).containsExactlyInAnyOrder("ping", "greet");

        ObjectMapper mapper = new ObjectMapper();
        UUID execId = UUID.randomUUID();
        ObjectNode input = mapper.createObjectNode().put("name", "DurableFlow");
        ActivityContext ctx = new ActivityContext(execId, "act-1", 1, input, mapper);

        assertThat(ctx.idempotencyKey()).isEqualTo(execId + ":act-1");
        assertThat(registry.find("greet").orElseThrow().execute(ctx))
                .isEqualTo(Map.of("hello", "DurableFlow"));
    }
}
