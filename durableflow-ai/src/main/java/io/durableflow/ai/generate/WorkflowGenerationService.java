package io.durableflow.ai.generate;

import io.durableflow.ai.llm.LlmClient;
import io.durableflow.ai.llm.LlmRequest;
import io.durableflow.ai.llm.LlmResponse;
import io.durableflow.ai.llm.ResilientLlmClient;
import io.durableflow.ai.validation.WorkflowJsonValidator;
import io.durableflow.ai.validation.WorkflowValidationOutcome;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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
        WorkflowValidationOutcome firstOutcome = validator.validate(firstResp.content(), registeredActivityTypes);
        if (firstOutcome.valid()) {
            return new GenerationResult(
                    GenerationStatus.VALID,
                    firstOutcome.definition(),
                    firstOutcome.extractedJson(),
                    firstOutcome.errors(),
                    1,
                    PROMPT_VERSION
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
        WorkflowValidationOutcome repairOutcome = validator.validate(repairResp.content(), registeredActivityTypes);
        if (repairOutcome.valid()) {
            return new GenerationResult(
                    GenerationStatus.REPAIRED,
                    repairOutcome.definition(),
                    repairOutcome.extractedJson(),
                    repairOutcome.errors(),
                    2,
                    PROMPT_VERSION
            );
        }

        return new GenerationResult(
                GenerationStatus.INVALID,
                null,
                repairOutcome.extractedJson(),
                repairOutcome.errors(),
                2,
                PROMPT_VERSION
        );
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
