package io.durableflow.ai.llm;

/**
 * Response returned from an {@link LlmClient} completion call.
 *
 * @param content      generated text content
 * @param inputTokens  input token count reported by the provider (or estimated)
 * @param outputTokens output token count reported by the provider (or estimated)
 * @param model        model identifier that served the request
 * @param latencyMs    end-to-end call latency in milliseconds
 */
public record LlmResponse(
        String content,
        int inputTokens,
        int outputTokens,
        String model,
        long latencyMs
) {
}
