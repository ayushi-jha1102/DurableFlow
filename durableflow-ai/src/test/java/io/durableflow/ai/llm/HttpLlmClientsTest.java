package io.durableflow.ai.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.durableflow.ai.config.AiProperties;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpLlmClientsTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void anthropicAndOpenAiClientsParseResponsesAndHandleErrors() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/messages", ex -> {
            byte[] body = ("{\"model\":\"claude-3-5-sonnet\",\"content\":[{\"text\":\"{\\\"name\\\":\\\"w1\\\"}\"}],"
                    + "\"usage\":{\"input_tokens\":11,\"output_tokens\":22}}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/v1/chat/completions", ex -> {
            byte[] body = ("{\"model\":\"gpt-4o\",\"choices\":[{\"message\":{\"content\":\"{\\\"name\\\":\\\"w2\\\"}\"}}],"
                    + "\"usage\":{\"prompt_tokens\":15,\"completion_tokens\":25}}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            String baseUrl = "http://localhost:" + server.getAddress().getPort();
            AiProperties props = new AiProperties(
                    "anthropic", "secret-key", "test-model", baseUrl,
                    5_000L, 0, 100L, 4_000, 1_000, 30, "", 6379);

            AnthropicLlmClient anthropic = new AnthropicLlmClient(props, mapper);
            LlmResponse r1 = anthropic.complete(LlmRequest.deterministic("sys", "usr", 200));
            assertThat(r1.content()).contains("w1");
            assertThat(r1.inputTokens()).isEqualTo(11);
            assertThat(r1.outputTokens()).isEqualTo(22);

            OpenAiCompatibleLlmClient openai = new OpenAiCompatibleLlmClient(props, mapper);
            LlmResponse r2 = openai.complete(LlmRequest.deterministic("sys", "usr", 200));
            assertThat(r2.content()).contains("w2");
            assertThat(r2.inputTokens()).isEqualTo(15);
            assertThat(r2.outputTokens()).isEqualTo(25);

            AiProperties unconfigured = AiProperties.defaults();
            assertThatThrownBy(() -> new AnthropicLlmClient(unconfigured, mapper)
                    .complete(LlmRequest.deterministic("s", "u", 10)))
                    .isInstanceOf(LlmException.class)
                    .extracting(e -> ((LlmException) e).getStatusCode())
                    .isEqualTo(503);
            assertThatThrownBy(() -> new OpenAiCompatibleLlmClient(unconfigured, mapper)
                    .complete(LlmRequest.deterministic("s", "u", 10)))
                    .isInstanceOf(LlmException.class)
                    .extracting(e -> ((LlmException) e).getStatusCode())
                    .isEqualTo(503);
        } finally {
            server.stop(0);
        }
    }
}
