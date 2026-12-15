package io.durableflow.engine.orchestrator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.durableflow.engine.PostgresTestBase;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.engine.taskqueue.QueuedTask;
import io.durableflow.engine.taskqueue.TaskQueue;
import io.durableflow.model.definition.RetryPolicy;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.StoredEvent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OrchestrationServiceIT extends PostgresTestBase {

    @Autowired
    private WorkflowDefinitionRepository definitionRepository;

    @Autowired
    private OrchestrationService orchestrationService;

    @Autowired
    private TaskQueue taskQueue;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void pinsRunningExecutionToStartedDefinitionVersion() {
        String name = "versioned-" + UUID.randomUUID();
        String type1 = "t1-" + UUID.randomUUID();
        String type2 = "t2-" + UUID.randomUUID();

        WorkflowDefinition v1 = definitionRepository.register(
                WorkflowDefinition.builder(name).activity("a1", type1).build(),
                Set.of(type1));
        assertThat(v1.version()).isEqualTo(1);

        WorkflowExecution exec = orchestrationService.startExecution(name, objectMapper.createObjectNode().put("x", 1));
        assertThat(exec.definitionVersion()).isEqualTo(1);

        WorkflowDefinition v2 = definitionRepository.register(
                WorkflowDefinition.builder(name)
                        .activity("a1", type1)
                        .activity("a2", type2, a -> a.dependsOn("a1"))
                        .build(),
                Set.of(type1, type2));
        assertThat(v2.version()).isEqualTo(2);

        QueuedTask task = taskQueue.poll(List.of(type1), "w1").orElseThrow();
        orchestrationService.onActivityStarted(task.executionId(), task.activityId(), task.attempt(), "w1");
        orchestrationService.onActivityCompleted(task.id(), objectMapper.createObjectNode().put("done", true));

        // Execution was pinned to v1 (only a1), so it completes without running a2.
        WorkflowExecution finished = orchestrationService.getExecution(exec.id()).orElseThrow();
        assertThat(finished.status()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(finished.definitionVersion()).isEqualTo(1);
    }

    @Test
    void retriesAndFailsWhenAttemptsExhausted() {
        String name = "retry-exec-" + UUID.randomUUID();
        String type = "retry-type-" + UUID.randomUUID();

        definitionRepository.register(
                WorkflowDefinition.builder(name)
                        .activity("step", type, a -> a.retryPolicy(
                                RetryPolicy.builder().maxAttempts(2).initialIntervalMs(0).build()))
                        .build(),
                Set.of(type));

        ObjectNode input = objectMapper.createObjectNode().put("k", "v");
        WorkflowExecution exec = orchestrationService.startExecution(name, input);

        QueuedTask attempt1 = taskQueue.poll(List.of(type), "w1").orElseThrow();
        assertThat(attempt1.attempt()).isEqualTo(1);
        orchestrationService.onActivityFailed(attempt1.id(), "boom-1", true);

        QueuedTask attempt2 = taskQueue.poll(List.of(type), "w1").orElseThrow();
        assertThat(attempt2.attempt()).isEqualTo(2);
        orchestrationService.onActivityFailed(attempt2.id(), "boom-2", true);

        WorkflowExecution failed = orchestrationService.getExecution(exec.id()).orElseThrow();
        assertThat(failed.status()).isEqualTo(ExecutionStatus.FAILED);

        List<StoredEvent> history = orchestrationService.getHistory(exec.id());
        assertThat(history).hasSize(6); // WorkflowStarted, Scheduled(1), Failed(1), Scheduled(2), Failed(2), WorkflowFailed

        List<WorkflowExecution> failedList = orchestrationService.listExecutions(ExecutionStatus.FAILED, name, 0, 10);
        assertThat(failedList).extracting(WorkflowExecution::id).containsExactly(exec.id());
    }
}
