package io.durableflow.ai.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.EventSerializer;
import io.durableflow.model.validation.DefinitionValidator;
import io.durableflow.model.validation.ValidationResult;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates raw LLM text output by extracting JSON, validating against
 * {@code /schema/workflow-definition.schema.json}, deserializing to {@link WorkflowDefinition},
 * and running {@link DefinitionValidator}.
 */
public final class WorkflowJsonValidator {

    private static final String SCHEMA_RESOURCE = "/schema/workflow-definition.schema.json";
    private static final Pattern FENCE_PATTERN = Pattern.compile("```(?:json)?\\s*(\\{.*?})\\s*```", Pattern.DOTALL);

    private final ObjectMapper objectMapper;
    private final JsonSchema schema;
    private final DefinitionValidator definitionValidator;

    public WorkflowJsonValidator() {
        this(EventSerializer.createDefaultObjectMapper());
    }

    public WorkflowJsonValidator(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.definitionValidator = new DefinitionValidator();
        try (InputStream is = getClass().getResourceAsStream(SCHEMA_RESOURCE)) {
            if (is == null) {
                throw new IllegalStateException("Missing schema resource: " + SCHEMA_RESOURCE);
            }
            JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
            this.schema = factory.getSchema(is);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load workflow JSON schema", e);
        }
    }

    /**
     * Extracts JSON from {@code rawLlmOutput} and validates it structurally and semantically.
     */
    public WorkflowValidationOutcome validate(String rawLlmOutput, Set<String> registeredActivityTypes) {
        String extracted = extractJson(rawLlmOutput);
        if (extracted.isBlank()) {
            return WorkflowValidationOutcome.schemaFailed(
                    "", List.of("LLM response did not contain a JSON object"));
        }

        JsonNode tree;
        try {
            tree = objectMapper.readTree(extracted);
        } catch (Exception e) {
            return WorkflowValidationOutcome.schemaFailed(
                    extracted, List.of("Invalid JSON syntax: " + e.getMessage()));
        }

        Set<ValidationMessage> schemaErrors = schema.validate(tree);
        if (!schemaErrors.isEmpty()) {
            List<String> msgs = schemaErrors.stream()
                    .map(ValidationMessage::getMessage)
                    .sorted()
                    .toList();
            return WorkflowValidationOutcome.schemaFailed(extracted, msgs);
        }

        WorkflowDefinition definition;
        try {
            definition = objectMapper.treeToValue(tree, WorkflowDefinition.class);
        } catch (Exception e) {
            return WorkflowValidationOutcome.schemaFailed(extracted,
                    List.of("Failed to deserialize WorkflowDefinition: " + e.getMessage()));
        }

        ValidationResult semantic = definitionValidator.validate(definition, registeredActivityTypes);
        if (!semantic.valid()) {
            return WorkflowValidationOutcome.semanticFailed(extracted, new ArrayList<>(semantic.errors()));
        }

        return WorkflowValidationOutcome.ok(definition, extracted);
    }

    /**
     * Extracts a JSON object from either plain JSON text or markdown code fences.
     */
    public static String extractJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        Matcher matcher = FENCE_PATTERN.matcher(trimmed);
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        int firstBrace = trimmed.indexOf('{');
        int lastBrace = trimmed.lastIndexOf('}');
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return trimmed.substring(firstBrace, lastBrace + 1).trim();
        }
        return trimmed;
    }
}
