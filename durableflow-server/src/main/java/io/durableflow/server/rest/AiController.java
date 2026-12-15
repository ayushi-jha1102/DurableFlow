package io.durableflow.server.rest;

import io.durableflow.ai.analyze.FailureAnalysisResult;
import io.durableflow.ai.analyze.FailureAnalysisService;
import io.durableflow.ai.generate.AiUsage;
import io.durableflow.ai.generate.GenerationResult;
import io.durableflow.ai.generate.GenerationStatus;
import io.durableflow.ai.generate.WorkflowGenerationService;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.engine.orchestrator.NotFoundException;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.orchestrator.WorkflowDefinitionRepository;
import io.durableflow.engine.orchestrator.WorkflowExecution;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityFailed;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.server.security.CallerIdentity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Namespace-scoped REST endpoints for AI-assisted workflow generation and failure analysis.
 */
@RestController
@RequestMapping("/api/v1/ai")
public class AiController {

    private final WorkflowGenerationService generationService;
    private final FailureAnalysisService failureAnalysisService;
    private final ActivityTypeRepository activityTypeRepository;
    private final OrchestrationService orchestrationService;
    private final WorkflowDefinitionRepository definitionRepository;
    private final AiAuditRepository auditRepository;

    public AiController(
            WorkflowGenerationService generationService,
            FailureAnalysisService failureAnalysisService,
            ActivityTypeRepository activityTypeRepository,
            OrchestrationService orchestrationService,
            WorkflowDefinitionRepository definitionRepository,
            AiAuditRepository auditRepository
    ) {
        this.generationService = generationService;
        this.failureAnalysisService = failureAnalysisService;
        this.activityTypeRepository = activityTypeRepository;
        this.orchestrationService = orchestrationService;
        this.definitionRepository = definitionRepository;
        this.auditRepository = auditRepository;
    }

    public record GenerateRequest(String description) {
    }

    public record ValidationErrors(List<String> schemaErrors, List<String> semanticErrors) {
    }

    public record GenerateResponse(
            WorkflowDefinition proposal,
            GenerationStatus status,
            ValidationErrors validation,
            String explanation,
            boolean repairAttempted,
            String promptVersion,
            AiUsage usage
    ) {
    }

    @PostMapping("/workflows/generate")
    public GenerateResponse generate(@RequestBody GenerateRequest request, Authentication authentication) {
        if (request == null || request.description() == null || request.description().isBlank()) {
            throw new IllegalArgumentException("Field 'description' must not be blank");
        }
        CallerIdentity caller = CallerIdentity.from(authentication);
        Set<String> allowedTypes = activityTypeRepository.listForNamespace(caller.namespace())
                .stream()
                .map(ActivityTypeRepository.ActivityTypeInfo::type)
                .collect(Collectors.toSet());

        GenerationResult result = generationService.generate(
                caller.namespace(), request.description(), allowedTypes);

        auditRepository.record(
                caller.username(),
                caller.namespace(),
                "generate-workflow",
                result.promptVersion(),
                result.status().name(),
                result.usage().inputTokens(),
                result.usage().outputTokens(),
                result.usage().latencyMs()
        );

        return new GenerateResponse(
                result.definition(),
                result.status(),
                new ValidationErrors(result.schemaErrors(), result.semanticErrors()),
                result.explanation(),
                result.repairAttempted(),
                result.promptVersion(),
                result.usage()
        );
    }

    @PostMapping("/executions/{id}/analyze")
    public FailureAnalysisResult analyze(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "false") boolean refresh,
            Authentication authentication
    ) {
        CallerIdentity caller = CallerIdentity.from(authentication);
        WorkflowExecution execution = orchestrationService.getExecution(id)
                .orElseThrow(() -> new NotFoundException("Execution not found: " + id));
        if (!execution.namespace().equals(caller.namespace())) {
            throw new NotFoundException("Execution not found: " + id);
        }

        List<StoredEvent> history = orchestrationService.getHistory(id);
        boolean hasFailedActivity = history.stream().anyMatch(e -> e.payload() instanceof ActivityFailed);
        if (execution.status() != ExecutionStatus.FAILED && !hasFailedActivity) {
            throw new IllegalArgumentException(
                    "Failure analysis is only available for FAILED executions or executions with failed activities");
        }

        WorkflowDefinition definition = definitionRepository
                .findByNameAndVersion(execution.namespace(), execution.definitionName(), execution.definitionVersion())
                .orElseThrow(() -> new IllegalStateException("Pinned definition not found"));

        FailureAnalysisResult result = failureAnalysisService.analyze(
                caller.namespace(), id, definition, history, refresh);

        auditRepository.record(
                caller.username(),
                caller.namespace(),
                "analyze-failure",
                result.promptVersion(),
                result.category().name(),
                result.usage().inputTokens(),
                result.usage().outputTokens(),
                result.usage().latencyMs()
        );

        return result;
    }
}
