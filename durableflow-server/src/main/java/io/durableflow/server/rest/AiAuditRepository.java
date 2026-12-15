package io.durableflow.server.rest;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * Persists metadata-only AI audit logs (never storing API keys, prompts, or payloads).
 */
@Repository
public class AiAuditRepository {

    private final JdbcClient jdbcClient;

    public AiAuditRepository(JdbcClient jdbcClient) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient);
    }

    @Transactional
    public void record(
            String username,
            String namespace,
            String feature,
            String promptVersion,
            String status,
            int inputTokens,
            int outputTokens,
            long latencyMs
    ) {
        jdbcClient.sql("""
                        INSERT INTO ai_audit_logs (
                            id, username, namespace, feature, prompt_version,
                            status, input_tokens, output_tokens, latency_ms
                        )
                        VALUES (
                            :id, :username, :namespace, :feature, :promptVersion,
                            :status, :inputTokens, :outputTokens, :latencyMs
                        )
                        """)
                .param("id", UUID.randomUUID())
                .param("username", username)
                .param("namespace", namespace)
                .param("feature", feature)
                .param("promptVersion", promptVersion)
                .param("status", status)
                .param("inputTokens", inputTokens)
                .param("outputTokens", outputTokens)
                .param("latencyMs", latencyMs)
                .update();
    }
}
