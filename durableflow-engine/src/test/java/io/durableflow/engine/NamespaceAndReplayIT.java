package io.durableflow.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.engine.decider.ReplayResult;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.orchestrator.WorkflowDefinitionRepository;
import io.durableflow.engine.orchestrator.WorkflowExecution;
import io.durableflow.engine.taskqueue.QueuedTask;
import io.durableflow.engine.taskqueue.TaskQueue;
import io.durableflow.model.definition.WorkflowDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NamespaceAndReplayIT extends PostgresTestBase {

    @Autowired
    private WorkflowDefinitionRepository definitionRepository;

    @Autowired
    private OrchestrationService orchestrationService;

    @Autowired
    private TaskQueue taskQueue;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void isolatesTasksAndExecutionsByNamespaceAndVerifiesReplay() {
        String defName = "ns-wf-" + UUID.randomUUID();
        String type = "ns-act-" + UUID.randomUUID();

        definitionRepository.register(
                "tenant-a",
                WorkflowDefinition.builder(defName).activity("step", type).build(),
                Set.of(type));
        definitionRepository.register(
                "tenant-b",
                WorkflowDefinition.builder(defName).activity("step", type).build(),
                Set.of(type));

        WorkflowExecution execA = orchestrationService.startExecution(
                "tenant-a", defName, objectMapper.createObjectNode().put("tenant", "a"));
        WorkflowExecution execB = orchestrationService.startExecution(
                "tenant-b", defName, objectMapper.createObjectNode().put("tenant", "b"));

        assertThat(execA.namespace()).isEqualTo("tenant-a");
        assertThat(execB.namespace()).isEqualTo("tenant-b");

        // Polling tenant-b must only claim tenant-b's task
        QueuedTask taskB = taskQueue.poll("tenant-b", List.of(type), "worker-b", Duration.ofSeconds(30)).orElseThrow();
        assertThat(taskB.executionId()).isEqualTo(execB.id());
        assertThat(taskQueue.poll("tenant-b", List.of(type), "worker-b", Duration.ofSeconds(30))).isEmpty();

        // Tenant-a task is still waiting for a tenant-a worker
        QueuedTask taskA = taskQueue.poll("tenant-a", List.of(type), "worker-a", Duration.ofSeconds(30)).orElseThrow();
        assertThat(taskA.executionId()).isEqualTo(execA.id());

        orchestrationService.onActivityStarted(taskA.executionId(), taskA.activityId(), taskA.attempt(), "worker-a");
        orchestrationService.onActivityCompleted(taskA.id(), objectMapper.createObjectNode().put("ok", true));

        List<WorkflowExecution> tenantAList = orchestrationService.listExecutions(
                "tenant-a", ExecutionStatus.COMPLETED, defName, 0, 10);
        assertThat(tenantAList).extracting(WorkflowExecution::id).containsExactly(execA.id());

        ReplayResult replay = orchestrationService.verifyReplay(execA.id());
        assertThat(replay.deterministic()).isTrue();
        assertThat(replay.replayedStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(replay.findings()).isEmpty();
    }
}
