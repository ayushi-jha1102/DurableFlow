package io.durableflow.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.durableflow.engine.decider.ExecutionStatus;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.orchestrator.WorkflowDefinitionRepository;
import io.durableflow.engine.orchestrator.WorkflowExecution;
import io.durableflow.engine.timer.TimerRepository;
import io.durableflow.engine.timer.TimerScheduler;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.model.event.TimerCancelled;
import io.durableflow.model.event.WorkflowCancelled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TimerAndSignalIT extends PostgresTestBase {

    @Autowired
    private WorkflowDefinitionRepository definitionRepository;

    @Autowired
    private OrchestrationService orchestrationService;

    @Autowired
    private TimerScheduler timerScheduler;

    @Autowired
    private TimerRepository timerRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void timerFiresSignalResumesAndChildCompletes() throws Exception {
        String childName = "child-flow-" + UUID.randomUUID();
        definitionRepository.register(
                WorkflowDefinition.builder(childName)
                        .activity("child-timer", "TIMER", a -> a.delaySeconds(0))
                        .build(),
                Set.of());

        String parentName = "parent-flow-" + UUID.randomUUID();
        definitionRepository.register(
                WorkflowDefinition.builder(parentName)
                        .activity("delay", "TIMER", a -> a.delaySeconds(1))
                        .activity("approval", "SIGNAL", a -> a.dependsOn("delay").waitForSignal("approved"))
                        .activity("sub", "CHILD_WORKFLOW", a -> a.dependsOn("approval").childWorkflow(childName, 1))
                        .build(),
                Set.of());

        ObjectNode input = objectMapper.createObjectNode().put("req", "123");
        WorkflowExecution exec = orchestrationService.startExecution(parentName, input);
        assertThat(exec.status()).isEqualTo(ExecutionStatus.RUNNING);

        // Wait for 1s durable timer to become due (allowing for minor JVM/container clock skew)
        Thread.sleep(1_300);
        timerScheduler.pollAndFireTimers();

        // Deliver signal
        orchestrationService.sendSignal(exec.id(), "approved", objectMapper.createObjectNode().put("ok", true));

        // Child workflow has a 0s timer; poll until child completes and resumes parent
        long deadline = System.currentTimeMillis() + 5_000L;
        WorkflowExecution finished = orchestrationService.getExecution(exec.id()).orElseThrow();
        while (finished.status() == ExecutionStatus.RUNNING && System.currentTimeMillis() < deadline) {
            timerScheduler.pollAndFireTimers();
            Thread.sleep(100);
            finished = orchestrationService.getExecution(exec.id()).orElseThrow();
        }
        assertThat(finished.status())
                .as("Execution %s history: %s", exec.id(), orchestrationService.getHistory(exec.id()))
                .isEqualTo(ExecutionStatus.COMPLETED);
    }

    @Test
    void cancelExecutionCancelsPendingTimersAndRecordsWorkflowCancelled() {
        String name = "cancel-timer-" + UUID.randomUUID();
        definitionRepository.register(
                WorkflowDefinition.builder(name)
                        .activity("long-timer", "TIMER", a -> a.delaySeconds(3600))
                        .build(),
                Set.of());

        WorkflowExecution exec = orchestrationService.startExecution(name, objectMapper.createObjectNode());
        WorkflowExecution cancelled = orchestrationService.cancelExecution(exec.id(), "no longer needed");

        assertThat(cancelled.status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(timerRepository.claimDueTimers(10)).isEmpty();

        List<StoredEvent> history = orchestrationService.getHistory(exec.id());
        assertThat(history).anyMatch(e -> e.payload() instanceof TimerCancelled);
        assertThat(history).anyMatch(e -> e.payload() instanceof WorkflowCancelled);
    }
}
