package io.durableflow.ai.generate;

/**
 * Outcome classification of AI workflow generation.
 */
public enum GenerationStatus {
    VALID,
    REPAIRED,
    INVALID,
    NEEDS_CLARIFICATION
}
