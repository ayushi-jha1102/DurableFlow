package io.durableflow.ai.llm;

/**
 * Runtime exception raised when an LLM request fails (unconfigured provider, rate limit, timeout, or upstream error).
 */
public class LlmException extends RuntimeException {

    private final int statusCode;
    private final boolean retryable;

    public LlmException(int statusCode, String message) {
        this(statusCode, message, statusCode == 429 || statusCode >= 500, null);
    }

    public LlmException(int statusCode, String message, Throwable cause) {
        this(statusCode, message, statusCode == 429 || statusCode >= 500, cause);
    }

    public LlmException(int statusCode, String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
        this.retryable = retryable;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
