package io.durableflow.ai.redact;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.durableflow.model.event.EventSerializer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RedactorTest {

    private final ObjectMapper mapper = EventSerializer.createDefaultObjectMapper();

    @Test
    void plantedSecretsNeverAppearInRedactedJsonOrText() {
        List<String> plantedSecrets = List.of(
                "SuperSecretPassword99!",
                "alice.bob@example.com",
                "+1-555-234-5678",
                "4111-1111-1111-1111",
                "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhZG1pbiJ9.signaturepart12345",
                "deadbeef0123456789abcdef0123456789abcdef",
                "dGhpcyBpcyBhIHZlcnkgbG9uZyBiYXNlNjQgc2VjcmV0IHN0cmluZyE="
        );

        ObjectNode payload = mapper.createObjectNode();
        payload.put("password", plantedSecrets.get(0));
        ObjectNode nested = payload.putObject("customer");
        nested.put("note", "Contact " + plantedSecrets.get(1) + " or " + plantedSecrets.get(2)
                + " card " + plantedSecrets.get(3));
        payload.put("trace", "Auth failed with Bearer " + plantedSecrets.get(4)
                + " key=" + plantedSecrets.get(5)
                + " blob=" + plantedSecrets.get(6));

        Redactor redactor = new Redactor();
        Redactor.RedactedJson result = redactor.redactJson("default", payload);
        String serialized = result.node().toString();

        for (String secret : plantedSecrets) {
            assertThat(serialized).doesNotContain(secret);
        }
        assertThat(result.report().totalRedactions()).isGreaterThanOrEqualTo(6);
        assertThat(result.report().countsByRule()).containsKey("sensitive_key");
    }

    @Test
    void respectsNamespaceAllowlistAndTruncatesLongStrings() {
        Redactor redactor = new Redactor(
                Redactor.DEFAULT_SENSITIVE_KEYS,
                Map.of("analytics", Set.of("email")),
                64,
                mapper
        );

        ObjectNode node = mapper.createObjectNode();
        node.put("email", "not-an-email-tag");
        node.put("longField", "long-message ".repeat(20));

        Redactor.RedactedJson res = redactor.redactJson("analytics", node);
        assertThat(res.node().get("email").asText()).isEqualTo("not-an-email-tag");
        assertThat(res.node().get("longField").asText()).endsWith("...[truncated]");
        assertThat(res.report().truncated()).isTrue();
    }
}
