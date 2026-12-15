package io.durableflow.ai.llm;

/**
 * Rate limiter guarding LLM API calls per tenant/namespace.
 */
public interface AiRateLimiter {

    /**
     * Acquires a single request permit for {@code key}, or throws {@link LlmException} (429) if exceeded.
     */
    void acquire(String key);
}
