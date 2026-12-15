package io.durableflow.server.rest;

import com.fasterxml.jackson.databind.JsonNode;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.engine.decider.ReplayResult;
import io.durableflow.engine.orchestrator.ExecutionGraph;
import io.durableflow.engine.orchestrator.NotFoundException;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.orchestrator.WorkflowExecution;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.server.security.CallerIdentity;
import io.durableflow.server.sse.PostgresEventBus;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Namespace-scoped REST &amp; SSE endpoints for starting, searching, streaming, and controlling workflow executions.
 */
@RestController
@RequestMapping("/api/v1/executions")
public class ExecutionController {

    private final OrchestrationService orchestrationService;
    private final PostgresEventBus eventBus;

    public ExecutionController(OrchestrationService orchestrationService, PostgresEventBus eventBus) {
        this.orchestrationService = orchestrationService;
        this.eventBus = eventBus;
    }

    @PostMapping
    public ResponseEntity<StartExecutionResponse> start(
            @RequestBody StartExecutionRequest request,
            Authentication authentication
    ) {
        if (request == null || request.definition() == null || request.definition().isBlank()) {
            throw new IllegalArgumentException("Field 'definition' must not be blank");
        }
        CallerIdentity caller = CallerIdentity.from(authentication);
        WorkflowExecution execution = orchestrationService.startExecution(
                caller.namespace(), request.definition(), request.input());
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
    public WorkflowExecution get(@PathVariable UUID id, Authentication authentication) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        return requireInNamespace(id, caller.namespace());
    }

    @GetMapping("/{id}/history")
    public List<StoredEvent> getHistory(@PathVariable UUID id, Authentication authentication) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        requireInNamespace(id, caller.namespace());
        return orchestrationService.getHistory(id);
    }

    @GetMapping("/{id}/graph")
    public ExecutionGraph getGraph(@PathVariable UUID id, Authentication authentication) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        requireInNamespace(id, caller.namespace());
        return orchestrationService.getExecutionGraph(id);
    }

    @GetMapping(value = "/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamExecution(
            @PathVariable UUID id,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventIdHeader,
            Authentication authentication
    ) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        requireInNamespace(id, caller.namespace());
        long lastEventId = 0L;
        if (lastEventIdHeader != null && !lastEventIdHeader.isBlank()) {
            try {
                lastEventId = Long.parseLong(lastEventIdHeader.trim());
            } catch (NumberFormatException ignored) {
                lastEventId = 0L;
            }
        }
        return eventBus.subscribeExecution(id, caller.namespace(), lastEventId);
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamNamespaceSummaries(Authentication authentication) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        return eventBus.subscribeNamespaceSummary(caller.namespace());
    }

    @GetMapping
    public List<WorkflowExecution> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String definition,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "created_desc") String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication
    ) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        List<ExecutionStatus> statuses = (status == null || status.isBlank())
                ? List.of()
                : Arrays.stream(status.split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .map(ExecutionStatus::valueOf)
                        .toList();

        return orchestrationService.searchExecutions(
                caller.namespace(), statuses, definition, from, to, q, sort, page, size);
    }

    @PostMapping("/{executionId}/replay-check")
    public ReplayResult replayCheck(@PathVariable UUID executionId, Authentication authentication) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        requireInNamespace(executionId, caller.namespace());
        return orchestrationService.verifyReplay(executionId);
    }

    @PostMapping("/{executionId}/signals/{signalName}")
    public ResponseEntity<Void> sendSignal(
            @PathVariable UUID executionId,
            @PathVariable String signalName,
            @RequestBody(required = false) JsonNode payload,
            Authentication authentication
    ) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        requireInNamespace(executionId, caller.namespace());
        orchestrationService.sendSignal(executionId, signalName, payload);
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/{executionId}/cancel")
    public WorkflowExecution cancel(
            @PathVariable UUID executionId,
            @RequestBody(required = false) Map<String, String> body,
            Authentication authentication
    ) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        requireInNamespace(executionId, caller.namespace());
        String reason = body != null ? body.get("reason") : null;
        return orchestrationService.cancelExecution(executionId, reason);
    }

    private WorkflowExecution requireInNamespace(UUID executionId, String namespace) {
        WorkflowExecution execution = orchestrationService.getExecution(executionId)
                .orElseThrow(() -> new NotFoundException("Execution not found: " + executionId));
        if (!execution.namespace().equals(namespace)) {
            throw new NotFoundException("Execution not found: " + executionId);
        }
        return execution;
    }
}
