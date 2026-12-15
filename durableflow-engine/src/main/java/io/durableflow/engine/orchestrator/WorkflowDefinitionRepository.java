package io.durableflow.engine.orchestrator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.validation.DefinitionValidator;
import io.durableflow.model.validation.ValidationResult;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * PostgreSQL-backed repository for versioned {@link WorkflowDefinition}s.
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

    /**
     * Validates and registers a workflow definition, assigning {@code version = max(version) + 1}.
     *
     * @param definition              workflow definition to register
     * @param registeredActivityTypes set of known activity types
     * @return persisted definition with assigned version
     */
    @Transactional
    public WorkflowDefinition register(WorkflowDefinition definition, Set<String> registeredActivityTypes) {
        ValidationResult validation = validator.validate(definition, registeredActivityTypes);
        if (!validation.valid()) {
            throw new InvalidDefinitionException(validation);
        }

        Integer nextVersion = jdbcClient.sql(
                        "SELECT COALESCE(MAX(version), 0) + 1 FROM workflow_definitions WHERE name = :name")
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
                        INSERT INTO workflow_definitions (name, version, json)
                        VALUES (:name, :version, CAST(:json AS jsonb))
                        """)
                .param("name", versioned.name())
                .param("version", versioned.version())
                .param("json", json)
                .update();

        return versioned;
    }

    /**
     * Retrieves the latest version of a workflow definition by name.
     *
     * @param name workflow definition name
     * @return latest definition if present
     */
    @Transactional(readOnly = true)
    public Optional<WorkflowDefinition> findLatest(String name) {
        return jdbcClient.sql("""
                        SELECT json::text AS json_text
                        FROM workflow_definitions
                        WHERE name = :name
                        ORDER BY version DESC
                        LIMIT 1
                        """)
                .param("name", name)
                .query((rs, rowNum) -> deserialize(rs.getString("json_text")))
                .optional();
    }

    /**
     * Retrieves a specific version of a workflow definition.
     *
     * @param name    workflow definition name
     * @param version version number
     * @return matching definition if present
     */
    @Transactional(readOnly = true)
    public Optional<WorkflowDefinition> findByNameAndVersion(String name, int version) {
        return jdbcClient.sql("""
                        SELECT json::text AS json_text
                        FROM workflow_definitions
                        WHERE name = :name AND version = :version
                        """)
                .param("name", name)
                .param("version", version)
                .query((rs, rowNum) -> deserialize(rs.getString("json_text")))
                .optional();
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
