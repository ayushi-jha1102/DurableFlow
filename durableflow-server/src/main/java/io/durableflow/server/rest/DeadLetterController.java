package io.durableflow.server.rest;

import io.durableflow.engine.dlq.DeadLetterRepository;
import io.durableflow.engine.dlq.DeadLetterTask;
import io.durableflow.engine.orchestrator.NotFoundException;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.server.security.CallerIdentity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Namespace-scoped REST endpoints for inspecting and replaying dead-lettered activity tasks.
 */
@RestController
@RequestMapping("/api/v1/dlq")
public class DeadLetterController {

    private final OrchestrationService orchestrationService;
    private final DeadLetterRepository deadLetterRepository;

    public DeadLetterController(
            OrchestrationService orchestrationService,
            DeadLetterRepository deadLetterRepository
    ) {
        this.orchestrationService = orchestrationService;
        this.deadLetterRepository = deadLetterRepository;
    }

    @GetMapping
    public List<DeadLetterTask> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication
    ) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        return orchestrationService.listDeadLetterTasks(caller.namespace(), page, size);
    }

    @PostMapping("/{dlqId}/replay")
    public DeadLetterTask replay(@PathVariable UUID dlqId, Authentication authentication) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        DeadLetterTask task = deadLetterRepository.findById(dlqId)
                .orElseThrow(() -> new NotFoundException("Dead-letter task not found: " + dlqId));
        if (!task.namespace().equals(caller.namespace())) {
            throw new NotFoundException("Dead-letter task not found: " + dlqId);
        }
        return orchestrationService.replayDeadLetterTask(dlqId);
    }
}
