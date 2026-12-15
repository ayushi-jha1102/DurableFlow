package io.durableflow.server.rest;

import io.durableflow.engine.dlq.DeadLetterTask;
import io.durableflow.engine.orchestrator.OrchestrationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * REST endpoints for inspecting and replaying dead-lettered activity tasks.
 */
@RestController
@RequestMapping("/api/v1/dlq")
public class DeadLetterController {

    private final OrchestrationService orchestrationService;

    public DeadLetterController(OrchestrationService orchestrationService) {
        this.orchestrationService = orchestrationService;
    }

    @GetMapping
    public List<DeadLetterTask> list(
            @RequestParam(required = false) String namespace,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return orchestrationService.listDeadLetterTasks(namespace, page, size);
    }

    @PostMapping("/{dlqId}/replay")
    public DeadLetterTask replay(@PathVariable UUID dlqId) {
        return orchestrationService.replayDeadLetterTask(dlqId);
    }
}
