package io.durableflow.engine.orchestrator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.validation.DefinitionValidator;
import io.durableflow.model.validation.ValidationResult;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * PostgreSQL-backed repository for namespace-scoped, versioned {@link WorkflowDefinition}s.
 */
@Repository
public class WorkflowDefinitionRepository {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;
    private final DefinitionValidator validator = new DefinitionValidator();

    public WorkflowDefinitionRepository(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Transactional
    public WorkflowDefinition register(WorkflowDefinition definition, Set<String> registeredActivityTypes) {
        return register("default", definition, registeredActivityTypes);
    }

    /**
     * Validates and registers a workflow definition in {@code namespace}, assigning {@code version = max(version) + 1}.
     */
    @Transactional
    public WorkflowDefinition register(
            String namespace,
            WorkflowDefinition definition,
            Set<String> registeredActivityTypes
    ) {
        ValidationResult validation = validator.validate(definition, registeredActivityTypes);
        if (!validation.valid()) {
            throw new InvalidDefinitionException(validation);
        }

        String ns = normalizeNamespace(namespace);
        jdbcClient.sql("INSERT INTO namespaces (name) VALUES (:ns) ON CONFLICT DO NOTHING")
                .param("ns", ns)
                .update();

        Integer nextVersion = jdbcClient.sql("""
                        SELECT COALESCE(MAX(version), 0) + 1
                        FROM workflow_definitions
                        WHERE namespace = :namespace AND name = :name
                        """)
                .param("namespace", ns)
                .param("name", definition.name())
                .query(Integer.class)
                .single();

        WorkflowDefinition versioned = new WorkflowDefinition(
                definition.name(),
                nextVersion,
                definition.activities()
        );

        String json = serialize(versioned);
        jdbcClient.sql("""
                        INSERT INTO workflow_definitions (namespace, name, version, json)
                        VALUES (:namespace, :name, :version, CAST(:json AS jsonb))
                        """)
                .param("namespace", ns)
                .param("name", versioned.name())
                .param("version", versioned.version())
                .param("json", json)
                .update();

        return versioned;
    }

    @Transactional(readOnly = true)
    public Optional<WorkflowDefinition> findLatest(String name) {
        return findLatest("default", name);
    }

    @Transactional(readOnly = true)
    public Optional<WorkflowDefinition> findLatest(String namespace, String name) {
        String ns = normalizeNamespace(namespace);
        return jdbcClient.sql("""
                        SELECT json::text AS json_text
                        FROM workflow_definitions
                        WHERE namespace = :namespace AND name = :name
                        ORDER BY version DESC
                        LIMIT 1
                        """)
                .param("namespace", ns)
                .param("name", name)
                .query((rs, rowNum) -> deserialize(rs.getString("json_text")))
                .optional();
    }

    @Transactional(readOnly = true)
    public Optional<WorkflowDefinition> findByNameAndVersion(String name, int version) {
        return findByNameAndVersion("default", name, version);
    }

    @Transactional(readOnly = true)
    public Optional<WorkflowDefinition> findByNameAndVersion(String namespace, String name, int version) {
        String ns = normalizeNamespace(namespace);
        return jdbcClient.sql("""
                        SELECT json::text AS json_text
                        FROM workflow_definitions
                        WHERE namespace = :namespace AND name = :name AND version = :version
                        """)
                .param("namespace", ns)
                .param("name", name)
                .param("version", version)
                .query((rs, rowNum) -> deserialize(rs.getString("json_text")))
                .optional();
    }

    @Transactional(readOnly = true)
    public List<WorkflowDefinition> listAllVersions(String namespace) {
        String ns = normalizeNamespace(namespace);
        return jdbcClient.sql("""
                        SELECT json::text AS json_text
                        FROM workflow_definitions
                        WHERE namespace = :namespace
                        ORDER BY name ASC, version DESC
                        """)
                .param("namespace", ns)
                .query((rs, rowNum) -> deserialize(rs.getString("json_text")))
                .list();
    }

    private static String normalizeNamespace(String namespace) {
        return (namespace == null || namespace.isBlank()) ? "default" : namespace.trim();
    }

    private String serialize(WorkflowDefinition definition) {
        try {
            return objectMapper.writeValueAsString(definition);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize workflow definition", e);
        }
    }

    private WorkflowDefinition deserialize(String json) {
        try {
            return objectMapper.readValue(json, WorkflowDefinition.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to deserialize workflow definition", e);
        }
    }
}
