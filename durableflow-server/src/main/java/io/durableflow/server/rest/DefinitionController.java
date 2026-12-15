package io.durableflow.server.rest;

import io.durableflow.engine.orchestrator.NotFoundException;
import io.durableflow.engine.orchestrator.WorkflowDefinitionRepository;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.server.DurableFlowProperties;
import io.durableflow.server.security.CallerIdentity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST endpoints for registering and retrieving namespace-scoped, versioned workflow definitions.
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
    public ResponseEntity<WorkflowDefinition> register(
            @RequestBody WorkflowDefinition definition,
            Authentication authentication
    ) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        WorkflowDefinition saved = repository.register(
                caller.namespace(), definition, properties.registeredActivityTypes());
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @GetMapping
    public List<WorkflowDefinition> list(Authentication authentication) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        return repository.listAllVersions(caller.namespace());
    }

    @GetMapping("/{name}")
    public WorkflowDefinition getLatest(@PathVariable String name, Authentication authentication) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        return repository.findLatest(caller.namespace(), name)
                .orElseThrow(() -> new NotFoundException("Workflow definition not found: " + name));
    }
}
