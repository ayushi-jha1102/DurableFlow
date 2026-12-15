package io.durableflow.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for {@code durableflow-ai} bound to {@code durableflow.ai}.
 */
@ConfigurationProperties(prefix = "durableflow.ai")
public record AiProperties(
        String provider,
        String apiKey,
        String model,
        String baseUrl,
        long timeoutMs,
        int maxRetries,
        long initialBackoffMs,
        int maxInputTokens,
        int maxOutputTokens,
        int rateLimitPerMinute,
        String redisHost,
        int redisPort
) {
    public AiProperties {
        provider = (provider == null || provider.isBlank()) ? "anthropic" : provider.trim().toLowerCase();
        apiKey = apiKey == null ? "" : apiKey;
        model = (model == null || model.isBlank()) ? "claude-3-5-sonnet-latest" : model.trim();
        baseUrl = baseUrl == null ? "" : baseUrl.trim();
        if (timeoutMs <= 0) {
            timeoutMs = 30_000L;
        }
        if (maxRetries < 0) {
            maxRetries = 2;
        }
        if (initialBackoffMs <= 0) {
            initialBackoffMs = 250L;
        }
        if (maxInputTokens <= 0) {
            maxInputTokens = 8_000;
        }
        if (maxOutputTokens <= 0) {
            maxOutputTokens = 2_048;
        }
        if (rateLimitPerMinute <= 0) {
            rateLimitPerMinute = 30;
        }
        redisHost = redisHost == null ? "" : redisHost.trim();
        if (redisPort <= 0) {
            redisPort = 6379;
        }
    }

    public static AiProperties defaults() {
        return new AiProperties(
                "anthropic", "", "claude-3-5-sonnet-latest", "",
                30_000L, 2, 250L, 8_000, 2_048, 30, "", 6379);
    }
}
