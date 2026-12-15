package io.durableflow.server.rest;

import io.durableflow.engine.orchestrator.NotFoundException;
import io.durableflow.engine.orchestrator.WorkflowDefinitionRepository;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.server.DurableFlowProperties;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for registering and retrieving versioned workflow definitions.
 */
@RestController
@RequestMapping("/api/v1/definitions")
public class DefinitionController {

    private final WorkflowDefinitionRepository repository;
    private final DurableFlowProperties properties;

    public DefinitionController(WorkflowDefinitionRepository repository, DurableFlowProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @PostMapping
    public ResponseEntity<WorkflowDefinition> register(@RequestBody WorkflowDefinition definition) {
        WorkflowDefinition saved = repository.register(definition, properties.registeredActivityTypes());
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @GetMapping("/{name}")
    public WorkflowDefinition getLatest(@PathVariable String name) {
        return repository.findLatest(name)
                .orElseThrow(() -> new NotFoundException("Workflow definition not found: " + name));
    }
}
