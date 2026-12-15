package io.durableflow.server.rest;

import io.durableflow.engine.orchestrator.WorkflowDefinitionRepository;
import io.durableflow.model.definition.ActivityDefinition;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.server.DurableFlowProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Persists and queries namespace-scoped activity type metadata from workers,
 * server configuration, and registered workflow definitions.
 */
@Repository
public class ActivityTypeRepository {

    public record ActivityTypeInfo(String type, String description, String source) {
    }

    private final JdbcClient jdbcClient;
    private final WorkflowDefinitionRepository definitionRepository;
    private final DurableFlowProperties properties;

    public ActivityTypeRepository(
            JdbcClient jdbcClient,
            WorkflowDefinitionRepository definitionRepository,
            DurableFlowProperties properties
    ) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient);
        this.definitionRepository = Objects.requireNonNull(definitionRepository);
        this.properties = Objects.requireNonNull(properties);
    }

    @Transactional
    public void upsertAll(String namespace, List<String> types, Map<String, String> descriptions) {
        if (types == null || types.isEmpty()) {
            return;
        }
        String ns = (namespace == null || namespace.isBlank()) ? "default" : namespace.trim();
        jdbcClient.sql("INSERT INTO namespaces (name) VALUES (:ns) ON CONFLICT DO NOTHING")
                .param("ns", ns)
                .update();

        for (String type : types) {
            if (type == null || type.isBlank()) {
                continue;
            }
            String desc = descriptions != null ? descriptions.getOrDefault(type, "") : "";
            jdbcClient.sql("""
                            INSERT INTO activity_types (namespace, type, description, updated_at)
                            VALUES (:ns, :type, :desc, NOW())
                            ON CONFLICT (namespace, type) DO UPDATE
                                SET description = CASE
                                        WHEN EXCLUDED.description IS NOT NULL AND EXCLUDED.description <> ''
                                        THEN EXCLUDED.description
                                        ELSE activity_types.description
                                    END,
                                    updated_at = NOW()
                            """)
                    .param("ns", ns)
                    .param("type", type.trim())
                    .param("desc", desc)
                    .update();
        }
    }

    @Transactional(readOnly = true)
    public List<ActivityTypeInfo> listForNamespace(String namespace) {
        String ns = (namespace == null || namespace.isBlank()) ? "default" : namespace.trim();
        Map<String, ActivityTypeInfo> merged = new LinkedHashMap<>();

        for (String configured : properties.registeredActivityTypes()) {
            merged.put(configured, new ActivityTypeInfo(configured, "", "config"));
        }

        for (WorkflowDefinition def : definitionRepository.listAllVersions(ns)) {
            for (ActivityDefinition act : def.activities()) {
                if (act.isWorkerActivity()) {
                    merged.putIfAbsent(act.type(), new ActivityTypeInfo(act.type(), "", "definition"));
                }
            }
        }

        jdbcClient.sql("""
                        SELECT type, COALESCE(description, '') AS description
                        FROM activity_types
                        WHERE namespace = :ns
                        ORDER BY type ASC
                        """)
                .param("ns", ns)
                .query((rs, rowNum) -> {
                    String type = rs.getString("type");
                    String desc = rs.getString("description");
                    merged.put(type, new ActivityTypeInfo(type, desc, "worker"));
                    return null;
                })
                .list();

        return merged.values().stream()
                .sorted((a, b) -> a.type().compareTo(b.type()))
                .toList();
    }
}
