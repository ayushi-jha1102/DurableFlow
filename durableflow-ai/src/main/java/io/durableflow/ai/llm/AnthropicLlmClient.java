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
 * {@link LlmClient} implementation for Anthropic's Messages API ({@code /v1/messages}).
 */
public final class AnthropicLlmClient implements LlmClient {

    private static final String DEFAULT_BASE_URL = "https://api.anthropic.com";
    private static final String ANTHROPIC_VERSION = "2023-06-01";

    private final AiProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public AnthropicLlmClient(AiProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.timeoutMs()))
                .build());
    }

    AnthropicLlmClient(AiProperties properties, ObjectMapper objectMapper, HttpClient httpClient) {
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
        return "anthropic";
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        if (!isConfigured()) {
            throw new LlmException(503, "Anthropic API key is not configured", false, null);
        }

        long startNanos = System.nanoTime();
        String baseUrl = properties.baseUrl().isBlank() ? DEFAULT_BASE_URL : properties.baseUrl().replaceAll("/+$", "");

        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", properties.model());
            body.put("max_tokens", request.maxOutputTokens());
            body.put("temperature", request.temperature());
            body.put("system", request.systemPrompt());

            ArrayNode messages = body.putArray("messages");
            ObjectNode userMsg = messages.addObject();
            userMsg.put("role", "user");
            userMsg.put("content", request.userPrompt());

            HttpRequest httpReq = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/v1/messages"))
                    .timeout(Duration.ofMillis(properties.timeoutMs()))
                    .header("Content-Type", "application/json")
                    .header("x-api-key", properties.apiKey())
                    .header("anthropic-version", ANTHROPIC_VERSION)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> resp = httpClient.send(httpReq, HttpResponse.BodyHandlers.ofString());
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;

            if (resp.statusCode() >= 400) {
                throw new LlmException(resp.statusCode(),
                        "Anthropic API returned HTTP " + resp.statusCode());
            }

            JsonNode root = objectMapper.readTree(resp.body());
            String content = root.path("content").isArray() && !root.path("content").isEmpty()
                    ? root.path("content").get(0).path("text").asText("")
                    : "";
            int inputTokens = root.path("usage").path("input_tokens").asInt(0);
            int outputTokens = root.path("usage").path("output_tokens").asInt(0);
            String model = root.path("model").asText(properties.model());
            return new LlmResponse(content, inputTokens, outputTokens, model, latencyMs);
        } catch (LlmException e) {
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            throw new LlmException(504, "Anthropic API request timed out", true, e);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new LlmException(502, "Anthropic API call failed: " + e.getMessage(), true, e);
        }
    }
}
