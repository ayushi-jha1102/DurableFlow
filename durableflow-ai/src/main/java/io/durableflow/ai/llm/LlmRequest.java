package io.durableflow.ai.llm;

import java.util.Objects;

/**
 * Immutable prompt request sent to an {@link LlmClient}.
 *
 * @param systemPrompt    system instruction prompt
 * @param userPrompt      user/task prompt
 * @param maxOutputTokens maximum output tokens allowed for the response
 * @param temperature     sampling temperature in {@code [0.0, 2.0]}
 */
public record LlmRequest(
        String systemPrompt,
        String userPrompt,
        int maxOutputTokens,
        double temperature
) {
    public LlmRequest {
        Objects.requireNonNull(systemPrompt, "systemPrompt must not be null");
        Objects.requireNonNull(userPrompt, "userPrompt must not be null");
        if (maxOutputTokens <= 0) {
            throw new IllegalArgumentException("maxOutputTokens must be positive");
        }
        if (temperature < 0.0 || temperature > 2.0) {
            throw new IllegalArgumentException("temperature must be between 0.0 and 2.0");
        }
    }

    /**
     * Convenience factory with deterministic {@code temperature = 0.0}.
     */
    public static LlmRequest deterministic(String systemPrompt, String userPrompt, int maxOutputTokens) {
        return new LlmRequest(systemPrompt, userPrompt, maxOutputTokens, 0.0);
    }
}
