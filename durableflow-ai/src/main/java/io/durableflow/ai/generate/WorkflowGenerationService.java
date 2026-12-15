package io.durableflow.ai.generate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.ai.llm.LlmClient;
import io.durableflow.ai.llm.LlmRequest;
import io.durableflow.ai.llm.LlmResponse;
import io.durableflow.ai.llm.ResilientLlmClient;
import io.durableflow.ai.validation.WorkflowJsonValidator;
import io.durableflow.ai.validation.WorkflowValidationOutcome;
import io.durableflow.model.event.EventSerializer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Generates validated {@link io.durableflow.model.definition.WorkflowDefinition}s from natural-language
 * descriptions using versioned prompt templates and at most one automatic repair attempt.
 */
public final class WorkflowGenerationService {

    public static final String PROMPT_VERSION = "generate-workflow.v1";
    private static final String PROMPT_RESOURCE = "/prompts/" + PROMPT_VERSION + ".txt";
    private static final int DEFAULT_MAX_OUTPUT_TOKENS = 2_048;

    private final LlmClient llmClient;
    private final WorkflowJsonValidator validator;
    private final Counter repairsCounter;
    private final String systemPromptTemplate;
    private final ObjectMapper objectMapper = EventSerializer.createDefaultObjectMapper();

    public WorkflowGenerationService(
            LlmClient llmClient,
            WorkflowJsonValidator validator,
            MeterRegistry meterRegistry
    ) {
        this.llmClient = Objects.requireNonNull(llmClient);
        this.validator = Objects.requireNonNull(validator);
        MeterRegistry registry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
        this.repairsCounter = registry.counter("durableflow.ai.repairs");
        this.systemPromptTemplate = loadPromptTemplate();
    }

    /**
     * Generates a workflow definition in {@code namespace} for {@code userDescription}.
     * Performs at most one automatic repair attempt if the initial output fails schema or DAG validation.
     */
    public GenerationResult generate(
            String namespace,
            String userDescription,
            Set<String> registeredActivityTypes
    ) {
        if (userDescription == null || userDescription.isBlank()) {
            throw new IllegalArgumentException("description must not be blank");
        }
        Objects.requireNonNull(registeredActivityTypes, "registeredActivityTypes must not be null");

        String allowedTypes = registeredActivityTypes.stream().sorted().collect(Collectors.joining(", "));
        String systemPrompt = systemPromptTemplate.replace("{{ALLOWED_TYPES}}", allowedTypes);
        String userPrompt = "<<<USER_DESCRIPTION>>>\n" + userDescription.trim() + "\n<<<END_USER_DESCRIPTION>>>";

        LlmResponse firstResp = completeForNamespace(namespace,
                LlmRequest.deterministic(systemPrompt, userPrompt, DEFAULT_MAX_OUTPUT_TOKENS));

        String clarification = extractClarificationMessage(firstResp.content());
        if (clarification != null) {
            return new GenerationResult(
                    GenerationStatus.NEEDS_CLARIFICATION,
                    null,
                    firstResp.content(),
                    List.of(),
                    List.of(),
                    List.of(),
                    clarification,
                    false,
                    1,
                    PROMPT_VERSION,
                    new AiUsage(firstResp.inputTokens(), firstResp.outputTokens(), firstResp.latencyMs())
            );
        }

        WorkflowValidationOutcome firstOutcome = validator.validate(firstResp.content(), registeredActivityTypes);
        if (firstOutcome.valid()) {
            return new GenerationResult(
                    GenerationStatus.VALID,
                    firstOutcome.definition(),
                    firstOutcome.extractedJson(),
                    List.of(),
                    List.of(),
                    List.of(),
                    "Generated valid workflow '" + firstOutcome.definition().name()
                            + "' with " + firstOutcome.definition().activities().size() + " activity(s).",
                    false,
                    1,
                    PROMPT_VERSION,
                    new AiUsage(firstResp.inputTokens(), firstResp.outputTokens(), firstResp.latencyMs())
            );
        }

        // At most ONE automatic repair attempt
        repairsCounter.increment();
        String repairPrompt = "Your previous JSON output failed validation with these errors:\n- "
                + String.join("\n- ", firstOutcome.errors())
                + "\n\nPrevious output:\n" + firstOutcome.extractedJson()
                + "\n\nReturn ONLY the corrected raw JSON object.";

        LlmResponse repairResp = completeForNamespace(namespace,
                LlmRequest.deterministic(systemPrompt, repairPrompt, DEFAULT_MAX_OUTPUT_TOKENS));
        AiUsage totalUsage = new AiUsage(
                firstResp.inputTokens() + repairResp.inputTokens(),
                firstResp.outputTokens() + repairResp.outputTokens(),
                firstResp.latencyMs() + repairResp.latencyMs()
        );

        WorkflowValidationOutcome repairOutcome = validator.validate(repairResp.content(), registeredActivityTypes);
        if (repairOutcome.valid()) {
            return new GenerationResult(
                    GenerationStatus.REPAIRED,
                    repairOutcome.definition(),
                    repairOutcome.extractedJson(),
                    List.of(),
                    List.of(),
                    List.of(),
                    "Repaired initial validation errors and produced valid workflow '"
                            + repairOutcome.definition().name() + "'.",
                    true,
                    2,
                    PROMPT_VERSION,
                    totalUsage
            );
        }

        return new GenerationResult(
                GenerationStatus.INVALID,
                null,
                repairOutcome.extractedJson(),
                repairOutcome.schemaErrors(),
                repairOutcome.semanticErrors(),
                repairOutcome.errors(),
                "Workflow proposal remained invalid after 1 automatic repair attempt.",
                true,
                2,
                PROMPT_VERSION,
                totalUsage
        );
    }

    private String extractClarificationMessage(String raw) {
        String extracted = WorkflowJsonValidator.extractJson(raw);
        if (extracted.isBlank()) {
            return null;
        }
        try {
            JsonNode tree = objectMapper.readTree(extracted);
            if (tree.path("needsClarification").asBoolean(false)) {
                return tree.path("explanation").asText("Please provide more detail about the workflow steps.");
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private LlmResponse completeForNamespace(String namespace, LlmRequest request) {
        if (llmClient instanceof ResilientLlmClient resilient) {
            return resilient.complete(namespace, request);
        }
        return llmClient.complete(request);
    }

    private String loadPromptTemplate() {
        try (InputStream is = getClass().getResourceAsStream(PROMPT_RESOURCE)) {
            if (is == null) {
                throw new IllegalStateException("Missing prompt template: " + PROMPT_RESOURCE);
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load prompt template " + PROMPT_RESOURCE, e);
        }
    }
}
