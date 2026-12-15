package io.durableflow.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.orchestrator.WorkflowDefinitionRepository;
import io.durableflow.engine.orchestrator.WorkflowExecution;
import io.durableflow.engine.taskqueue.LeaseReclaimer;
import io.durableflow.engine.taskqueue.QueuedTask;
import io.durableflow.engine.taskqueue.TaskQueue;
import io.durableflow.model.definition.RetryPolicy;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityReclaimed;
import io.durableflow.model.event.ActivityTimedOut;
import io.durableflow.model.event.StoredEvent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class LeaseReclamationIT extends PostgresTestBase {

    @Autowired
    private WorkflowDefinitionRepository definitionRepository;

    @Autowired
    private OrchestrationService orchestrationService;

    @Autowired
    private TaskQueue taskQueue;

    @Autowired
    private LeaseReclaimer leaseReclaimer;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void expiredLeaseIsReclaimedAndRequeuedWithBackoff() throws Exception {
        String name = "lease-reclaim-" + UUID.randomUUID();
        String type = "lease-type-" + UUID.randomUUID();

        definitionRepository.register(
                WorkflowDefinition.builder(name)
                        .activity("work", type, a -> a.retryPolicy(RetryPolicy.builder()
                                .maxAttempts(2)
                                .initialIntervalMs(50)
                                .backoffCoefficient(2.0)
                                .maxIntervalMs(500)
                                .jitter(0.0)
                                .build()))
                        .build(),
                Set.of(type));

        WorkflowExecution exec = orchestrationService.startExecution(name, objectMapper.createObjectNode());

        // Worker 1 claims with a short 100ms lease and crashes
        QueuedTask task1 = taskQueue.poll(List.of(type), "worker-dead", Duration.ofMillis(100)).orElseThrow();
        orchestrationService.onActivityStarted(task1.executionId(), task1.activityId(), task1.attempt(), "worker-dead");

        Thread.sleep(200);
        leaseReclaimer.reclaimExpiredLeases();

        List<StoredEvent> history = orchestrationService.getHistory(exec.id());
        assertThat(history).anyMatch(e -> e.payload() instanceof ActivityTimedOut);
        assertThat(history).anyMatch(e -> e.payload() instanceof ActivityReclaimed);

        // Wait for 50ms backoff, then Worker 2 claims attempt 2 and completes it
        Thread.sleep(100);
        QueuedTask task2 = taskQueue.poll(List.of(type), "worker-alive").orElseThrow();
        assertThat(task2.attempt()).isEqualTo(2);
        assertThat(taskQueue.heartbeat(task2.id(), Duration.ofSeconds(30))).isTrue();

        orchestrationService.onActivityCompleted(task2.id(), objectMapper.createObjectNode().put("ok", true));
        assertThat(orchestrationService.getExecution(exec.id()).orElseThrow().status())
                .isEqualTo(ExecutionStatus.COMPLETED);
    }
}
