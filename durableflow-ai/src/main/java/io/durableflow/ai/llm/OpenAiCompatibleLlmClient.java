package io.durableflow.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.durableflow.ai.config.AiProperties;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Objects;

/**
 * {@link LlmClient} implementation for OpenAI-compatible {@code /v1/chat/completions} endpoints.
 */
public final class OpenAiCompatibleLlmClient implements LlmClient {

    private static final String DEFAULT_BASE_URL = "https://api.openai.com";

    private final AiProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpenAiCompatibleLlmClient(AiProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.timeoutMs()))
                .build());
    }

    OpenAiCompatibleLlmClient(AiProperties properties, ObjectMapper objectMapper, HttpClient httpClient) {
        this.properties = Objects.requireNonNull(properties);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.httpClient = Objects.requireNonNull(httpClient);
    }

    @Override
    public boolean isConfigured() {
        return properties.apiKey() != null && !properties.apiKey().isBlank();
    }

    @Override
    public String providerName() {
        return "openai";
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        if (!isConfigured()) {
            throw new LlmException(503, "OpenAI-compatible API key is not configured", false, null);
        }

        long startNanos = System.nanoTime();
        String baseUrl = properties.baseUrl().isBlank() ? DEFAULT_BASE_URL : properties.baseUrl().replaceAll("/+$", "");

        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", properties.model());
            body.put("max_tokens", request.maxOutputTokens());
            body.put("temperature", request.temperature());

            ArrayNode messages = body.putArray("messages");
            messages.addObject().put("role", "system").put("content", request.systemPrompt());
            messages.addObject().put("role", "user").put("content", request.userPrompt());

            HttpRequest httpReq = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/v1/chat/completions"))
                    .timeout(Duration.ofMillis(properties.timeoutMs()))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + properties.apiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> resp = httpClient.send(httpReq, HttpResponse.BodyHandlers.ofString());
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;

            if (resp.statusCode() >= 400) {
                throw new LlmException(resp.statusCode(),
                        "OpenAI-compatible API returned HTTP " + resp.statusCode());
            }

            JsonNode root = objectMapper.readTree(resp.body());
            String content = root.path("choices").isArray() && !root.path("choices").isEmpty()
                    ? root.path("choices").get(0).path("message").path("content").asText("")
                    : "";
            int inputTokens = root.path("usage").path("prompt_tokens").asInt(0);
            int outputTokens = root.path("usage").path("completion_tokens").asInt(0);
            String model = root.path("model").asText(properties.model());
            return new LlmResponse(content, inputTokens, outputTokens, model, latencyMs);
        } catch (LlmException e) {
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            throw new LlmException(504, "OpenAI-compatible API request timed out", true, e);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new LlmException(502, "OpenAI-compatible API call failed: " + e.getMessage(), true, e);
        }
    }
}
