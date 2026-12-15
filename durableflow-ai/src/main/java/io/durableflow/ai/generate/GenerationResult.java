package io.durableflow.ai.generate;

import io.durableflow.model.definition.WorkflowDefinition;

import java.util.List;

/**
 * Result of generating and validating a {@link WorkflowDefinition} from natural language.
 */
public record GenerationResult(
        GenerationStatus status,
        WorkflowDefinition definition,
        String rawJson,
        List<String> errors,
        int attempts,
        String promptVersion
) {
}
