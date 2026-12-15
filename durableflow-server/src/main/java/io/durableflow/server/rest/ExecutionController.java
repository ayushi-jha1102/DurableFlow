package io.durableflow.server.rest;

import com.fasterxml.jackson.databind.JsonNode;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.engine.decider.ReplayResult;
import io.durableflow.engine.orchestrator.NotFoundException;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.orchestrator.WorkflowExecution;
import io.durableflow.model.event.StoredEvent;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * REST endpoints for starting and querying workflow executions and their event history.
 */
@RestController
@RequestMapping("/api/v1/executions")
public class ExecutionController {

    private final OrchestrationService orchestrationService;

    public ExecutionController(OrchestrationService orchestrationService) {
        this.orchestrationService = orchestrationService;
    }

    @PostMapping
    public ResponseEntity<StartExecutionResponse> start(@RequestBody StartExecutionRequest request) {
        if (request == null || request.definition() == null || request.definition().isBlank()) {
            throw new IllegalArgumentException("Field 'definition' must not be blank");
        }
        WorkflowExecution execution = orchestrationService.startExecution(
                request.namespace(), request.definition(), request.input());
        StartExecutionResponse response = new StartExecutionResponse(
                execution.id(),
                execution.namespace(),
                execution.definitionName(),
                execution.definitionVersion(),
                execution.status()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{id}")
    public WorkflowExecution get(@PathVariable UUID id) {
        return orchestrationService.getExecution(id)
                .orElseThrow(() -> new NotFoundException("Execution not found: " + id));
    }

    @GetMapping("/{id}/history")
    public List<StoredEvent> getHistory(@PathVariable UUID id) {
        return orchestrationService.getHistory(id);
    }

    @GetMapping
    public List<WorkflowExecution> list(
            @RequestParam(required = false) String namespace,
            @RequestParam(required = false) ExecutionStatus status,
            @RequestParam(required = false) String definition,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return orchestrationService.listExecutions(namespace, status, definition, page, size);
    }

    @PostMapping("/{executionId}/replay-check")
    public ReplayResult replayCheck(@PathVariable UUID executionId) {
        return orchestrationService.verifyReplay(executionId);
    }

    @PostMapping("/{executionId}/signals/{signalName}")
    public ResponseEntity<Void> sendSignal(
            @PathVariable UUID executionId,
            @PathVariable String signalName,
            @RequestBody(required = false) JsonNode payload
    ) {
        orchestrationService.sendSignal(executionId, signalName, payload);
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/{executionId}/cancel")
    public WorkflowExecution cancel(
            @PathVariable UUID executionId,
            @RequestBody(required = false) Map<String, String> body
    ) {
        String reason = body != null ? body.get("reason") : null;
        return orchestrationService.cancelExecution(executionId, reason);
    }
}
