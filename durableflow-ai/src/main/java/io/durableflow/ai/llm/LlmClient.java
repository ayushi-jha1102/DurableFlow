package io.durableflow.ai.llm;

/**
 * Provider-agnostic abstraction for synchronous LLM text completions.
 */
public interface LlmClient {

    /**
     * Executes a completion request.
     *
     * @param request prompt and token configuration
     * @return completion response
     * @throws LlmException if the provider is unconfigured, rate-limited, times out, or fails
     */
    LlmResponse complete(LlmRequest request);

    /**
     * Returns {@code true} when credentials and model configuration are present.
     */
    boolean isConfigured();

    /**
     * Short provider name used for metrics tagging.
     */
    String providerName();
}
