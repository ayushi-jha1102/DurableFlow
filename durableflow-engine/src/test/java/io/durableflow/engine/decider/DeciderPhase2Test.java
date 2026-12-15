package io.durableflow.engine.decider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.durableflow.model.definition.RetryPolicy;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityReclaimed;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.ActivityStarted;
import io.durableflow.model.event.ActivityTimedOut;
import io.durableflow.model.event.ChildWorkflowCompleted;
import io.durableflow.model.event.ChildWorkflowFailed;
import io.durableflow.model.event.ChildWorkflowStarted;
import io.durableflow.model.event.EventSerializer;
import io.durableflow.model.event.HistoryEvent;
import io.durableflow.model.event.SignalConsumed;
import io.durableflow.model.event.SignalReceived;
import io.durableflow.model.event.TimerFired;
import io.durableflow.model.event.TimerScheduled;
import io.durableflow.model.event.WorkflowCancelled;
import io.durableflow.model.event.WorkflowStarted;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DeciderPhase2Test {

    private final ObjectMapper mapper = EventSerializer.createDefaultObjectMapper();

    @Test
    void timerSignalAndChildWorkflowReplayDeterministically() {
        WorkflowDefinition def = WorkflowDefinition.builder("approval")
                .activity("wait-timer", "TIMER", a -> a.delaySeconds(5))
                .activity("wait-sig", "SIGNAL", a -> a.dependsOn("wait-timer").waitForSignal("approved"))
                .activity("child", "CHILD_WORKFLOW", a -> a.dependsOn("wait-sig").childWorkflow("order-fulfilment", 1))
                .build();

        ObjectNode input = mapper.createObjectNode().put("orderId", "ord-7");
        List<HistoryEvent> history = new ArrayList<>();
        history.add(new WorkflowStarted(input));

        // Step 1: schedules timer
        assertThat(Decider.decide(def, history))
                .containsExactly(new Command.ScheduleTimer("wait-timer", 5));

        UUID timerId = UUID.randomUUID();
        history.add(new TimerScheduled("wait-timer", timerId, Instant.now().plusSeconds(5)));
        assertThat(Decider.decide(def, history)).isEmpty();

        // Step 2: timer fires -> waits for signal
        history.add(new TimerFired("wait-timer", timerId));
        assertThat(Decider.decide(def, history))
                .containsExactly(new Command.WaitForSignal("wait-sig", "approved", null));

        // Step 3: signal arrives -> consumes signal and starts child workflow
        ObjectNode sigPayload = mapper.createObjectNode().put("by", "manager");
        history.add(new SignalReceived("approved", sigPayload));
        List<Command> afterSignal = Decider.decide(def, history);
        assertThat(afterSignal).containsExactly(
                new Command.ConsumeSignal("wait-sig", "approved", sigPayload),
                new Command.StartChildWorkflow("child", "order-fulfilment", 1, input)
        );

        UUID childId = UUID.randomUUID();
        history.add(new SignalConsumed("wait-sig", "approved", sigPayload));
        history.add(new ChildWorkflowStarted("child", childId, "order-fulfilment", 1));
        assertThat(Decider.decide(def, history)).isEmpty();

        // Step 4: child completes -> workflow completes
        ObjectNode childRes = mapper.createObjectNode().put("shipped", true);
        history.add(new ChildWorkflowCompleted("child", childId, childRes));
        List<Command> finalCmds = Decider.decide(def, history);
        assertThat(finalCmds).hasSize(1);
        assertThat(finalCmds.getFirst()).isInstanceOf(Command.CompleteWorkflow.class);

        ExecutionState state1 = Decider.replay(def, history);
        ExecutionState state2 = Decider.replay(def, history);
        assertThat(state1).isEqualTo(state2);
        assertThat(state1.activityStatuses().get("child")).isEqualTo(ActivityStatus.COMPLETED);
    }

    @Test
    void childWorkflowFailureFailsParent() {
        WorkflowDefinition def = WorkflowDefinition.builder("parent")
                .activity("child", "CHILD_WORKFLOW", a -> a.childWorkflow("sub", 1))
                .build();

        List<HistoryEvent> history = List.of(
                new WorkflowStarted(mapper.createObjectNode()),
                new ChildWorkflowStarted("child", UUID.randomUUID(), "sub", 1),
                new ChildWorkflowFailed("child", UUID.randomUUID(), "sub failed")
        );

        List<Command> cmds = Decider.decide(def, history);
        assertThat(cmds).containsExactly(
                new Command.FailWorkflow("Activity 'child' failed after 0 attempt(s): sub failed"));
    }

    @Test
    void reclaimedTimedOutTaskSchedulesRetryWithExponentialBackoff() {
        WorkflowDefinition def = WorkflowDefinition.builder("backoff")
                .activity("pay", "charge-payment", a -> a
                        .retryPolicy(RetryPolicy.builder()
                                .maxAttempts(3)
                                .initialIntervalMs(1_000L)
                                .backoffCoefficient(2.0)
                                .maxIntervalMs(10_000L)
                                .jitter(0.1)
                                .build()))
                .build();

        ObjectNode input = mapper.createObjectNode();
        List<HistoryEvent> history = List.of(
                new WorkflowStarted(input),
                new ActivityScheduled("pay", "charge-payment", 1, input),
                new ActivityStarted("pay", 1, "worker-dead"),
                new ActivityTimedOut("pay", 1, "Lease expired"),
                new ActivityReclaimed("pay", 1, "worker-dead")
        );

        List<Command> cmds = Decider.decide(def, history);
        assertThat(cmds).containsExactly(
                new Command.ScheduleActivity("pay", "charge-payment", 2, input, 1_000L));
    }

    @Test
    void cancelledWorkflowProducesNoCommands() {
        WorkflowDefinition def = WorkflowDefinition.builder("cancel-test")
                .activity("a", "ta")
                .build();

        List<HistoryEvent> history = List.of(
                new WorkflowStarted(mapper.createObjectNode()),
                new WorkflowCancelled("cancelled by user")
        );

        assertThat(Decider.replay(def, history).status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(Decider.decide(def, history)).isEmpty();
    }
}
