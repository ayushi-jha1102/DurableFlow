package io.durableflow.ai.generate;

/**
 * Token and latency accounting for an AI operation.
 */
public record AiUsage(int inputTokens, int outputTokens, long latencyMs) {
}
