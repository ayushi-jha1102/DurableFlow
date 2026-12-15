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
        List<String> schemaErrors,
        List<String> semanticErrors,
        List<String> errors,
        String explanation,
        boolean repairAttempted,
        int attempts,
        String promptVersion,
        AiUsage usage
) {
    public GenerationResult(
            GenerationStatus status,
            WorkflowDefinition definition,
            String rawJson,
            List<String> errors,
            int attempts,
            String promptVersion
    ) {
        this(status, definition, rawJson, List.of(), List.of(), errors, "", attempts > 1,
                attempts, promptVersion, new AiUsage(0, 0, 0L));
    }
}
