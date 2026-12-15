package io.durableflow.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import io.durableflow.engine.decider.ActivityStatus;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.engine.dlq.DeadLetterRepository;
import io.durableflow.engine.dlq.DeadLetterTask;
import io.durableflow.engine.orchestrator.ExecutionGraph;
import io.durableflow.engine.orchestrator.InvalidDefinitionException;
import io.durableflow.engine.orchestrator.NotFoundException;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.orchestrator.WorkflowDefinitionRepository;
import io.durableflow.engine.orchestrator.WorkflowExecution;
import io.durableflow.engine.taskqueue.QueuedTask;
import io.durableflow.engine.taskqueue.TaskQueue;
import io.durableflow.model.definition.ActivityCondition;
import io.durableflow.model.definition.ConditionOperator;
import io.durableflow.model.definition.WorkflowDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EngineSearchGraphAndDlqIT extends PostgresTestBase {

    @Autowired
    private WorkflowDefinitionRepository definitionRepository;

    @Autowired
    private OrchestrationService orchestrationService;

    @Autowired
    private DeadLetterRepository deadLetterRepository;

    @Autowired
    private TaskQueue taskQueue;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void coversDlqRecordAndReplaySearchExecutionsGraphAndValidationErrors() {
        String ns = "eng-dlq-" + UUID.randomUUID();
        String type = "eng-act-" + UUID.randomUUID();

        // Invalid definition throws InvalidDefinitionException
        WorkflowDefinition invalid = WorkflowDefinition.builder("bad").build();
        assertThatThrownBy(() -> definitionRepository.register(ns, invalid, Set.of(type)))
                .isInstanceOf(InvalidDefinitionException.class);

        // Register valid DAG with activity + conditional skip + timer
        String defName = "eng-wf-" + UUID.randomUUID();
        WorkflowDefinition def = WorkflowDefinition.builder(defName)
                .activity("step1", type)
                .activity("step2", type, a -> a
                        .dependsOn("step1")
                        .condition(new ActivityCondition("step1", "skip", ConditionOperator.EQUALS, BooleanNode.FALSE)))
                .activity("wait", "TIMER", a -> a.dependsOn("step2").delaySeconds(0))
                .build();
        definitionRepository.register(ns, def, Set.of(type));
        assertThat(definitionRepository.listAllVersions(ns)).hasSize(1);

        Instant before = Instant.now().minusSeconds(5);
        WorkflowExecution exec = orchestrationService.startExecution(
                ns, defName, objectMapper.createObjectNode().put("k", "v"));

        // Non-retryable failure records DLQ entry and fails execution
        QueuedTask t1 = taskQueue.poll(ns, List.of(type), "w1", TaskQueue.DEFAULT_LEASE_DURATION).orElseThrow();
        orchestrationService.onActivityStarted(t1.executionId(), t1.activityId(), t1.attempt(), "w1");
        orchestrationService.onActivityFailed(t1.id(), "boom", false);

        assertThat(orchestrationService.getExecution(exec.id()).orElseThrow().status())
                .isEqualTo(ExecutionStatus.FAILED);

        List<DeadLetterTask> dlqList = orchestrationService.listDeadLetterTasks(ns, 0, 10);
        assertThat(dlqList).hasSize(1);
        DeadLetterTask dlq = dlqList.getFirst();
        assertThat(deadLetterRepository.findById(dlq.dlqId())).isPresent();

        // Graph reflects FAILED step1 and lastError
        ExecutionGraph failedGraph = orchestrationService.getExecutionGraph(exec.id());
        assertThat(failedGraph.nodes()).hasSize(3);
        assertThat(failedGraph.edges()).hasSize(2);
        assertThat(failedGraph.nodes().getFirst().status()).isEqualTo(ActivityStatus.FAILED);
        assertThat(failedGraph.nodes().getFirst().lastError()).isEqualTo("boom");

        // Replay DLQ task -> attempt 2 completes step1, skips step2, schedules timer
        DeadLetterTask replayed = orchestrationService.replayDeadLetterTask(dlq.dlqId());
        assertThat(replayed.replayedAt()).isNotNull();
        assertThatThrownBy(() -> orchestrationService.replayDeadLetterTask(dlq.dlqId()))
                .isInstanceOf(IllegalArgumentException.class);

        QueuedTask t2 = taskQueue.poll(ns, List.of(type), "w1", TaskQueue.DEFAULT_LEASE_DURATION).orElseThrow();
        assertThat(t2.attempt()).isEqualTo(2);
        orchestrationService.onActivityStarted(t2.executionId(), t2.activityId(), t2.attempt(), "w1");
        orchestrationService.onActivityCompleted(t2.id(), objectMapper.createObjectNode().put("skip", true));

        ExecutionGraph midGraph = orchestrationService.getExecutionGraph(exec.id());
        assertThat(midGraph.nodes().get(0).status()).isEqualTo(ActivityStatus.COMPLETED);
        assertThat(midGraph.nodes().get(1).status()).isEqualTo(ActivityStatus.SKIPPED);
        assertThat(midGraph.nodes().get(2).kind()).isEqualTo("TIMER");

        // Search executions with all filter combinations
        Instant after = Instant.now().plusSeconds(5);
        List<WorkflowExecution> found = orchestrationService.searchExecutions(
                ns,
                List.of(ExecutionStatus.RUNNING),
                defName,
                before,
                after,
                exec.id().toString().substring(0, 8),
                "created_asc",
                0,
                10);
        assertThat(found).extracting(WorkflowExecution::id).containsExactly(exec.id());

        // NotFoundException on missing execution history
        UUID missing = UUID.randomUUID();
        assertThatThrownBy(() -> orchestrationService.getHistory(missing))
                .isInstanceOf(NotFoundException.class);
    }
}
