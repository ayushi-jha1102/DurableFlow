package io.durableflow.engine.decider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import io.durableflow.model.definition.ActivityCondition;
import io.durableflow.model.definition.ConditionOperator;
import io.durableflow.model.definition.RetryPolicy;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityCompleted;
import io.durableflow.model.event.ActivityFailed;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.ActivitySkipped;
import io.durableflow.model.event.ActivityStarted;
import io.durableflow.model.event.EventSerializer;
import io.durableflow.model.event.HistoryEvent;
import io.durableflow.model.event.WorkflowCompleted;
import io.durableflow.model.event.WorkflowStarted;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DeciderTest {

    private final ObjectMapper mapper = EventSerializer.createDefaultObjectMapper();

    @Test
    void sequentialFlowCompletesWorkflow() {
        WorkflowDefinition def = WorkflowDefinition.builder("seq")
                .activity("step1", "t1")
                .activity("step2", "t2", a -> a.dependsOn("step1"))
                .build();

        ObjectNode input = mapper.createObjectNode().put("orderId", "ord-1");
        List<HistoryEvent> history = new ArrayList<>();
        history.add(new WorkflowStarted(input));

        List<Command> cmd1 = Decider.decide(def, history);
        assertThat(cmd1).containsExactly(new Command.ScheduleActivity("step1", "t1", 1, input));

        history.add(new ActivityScheduled("step1", "t1", 1, input));
        history.add(new ActivityStarted("step1", 1, "w1"));
        ObjectNode res1 = mapper.createObjectNode().put("ok", true);
        history.add(new ActivityCompleted("step1", 1, res1));

        List<Command> cmd2 = Decider.decide(def, history);
        assertThat(cmd2).containsExactly(new Command.ScheduleActivity("step2", "t2", 1, input));

        history.add(new ActivityScheduled("step2", "t2", 1, input));
        ObjectNode res2 = mapper.createObjectNode().put("done", true);
        history.add(new ActivityCompleted("step2", 1, res2));

        List<Command> cmd3 = Decider.decide(def, history);
        assertThat(cmd3).hasSize(1);
        assertThat(cmd3.getFirst()).isInstanceOf(Command.CompleteWorkflow.class);
        Command.CompleteWorkflow complete = (Command.CompleteWorkflow) cmd3.getFirst();
        assertThat(complete.result().get("step1")).isEqualTo(res1);
        assertThat(complete.result().get("step2")).isEqualTo(res2);
    }

    @Test
    void parallelFanOutAndJoin() {
        WorkflowDefinition def = WorkflowDefinition.builder("fanout-join")
                .activity("start", "t-start")
                .activity("branchA", "t-a", a -> a.dependsOn("start"))
                .activity("branchB", "t-b", a -> a.dependsOn("start"))
                .activity("join", "t-join", a -> a.dependsOn("branchA", "branchB"))
                .build();

        ObjectNode input = mapper.createObjectNode().put("id", 42);
        List<HistoryEvent> history = new ArrayList<>(List.of(
                new WorkflowStarted(input),
                new ActivityScheduled("start", "t-start", 1, input),
                new ActivityCompleted("start", 1, mapper.createObjectNode())
        ));

        List<Command> fanoutCmds = Decider.decide(def, history);
        assertThat(fanoutCmds).containsExactly(
                new Command.ScheduleActivity("branchA", "t-a", 1, input),
                new Command.ScheduleActivity("branchB", "t-b", 1, input)
        );

        history.add(new ActivityScheduled("branchA", "t-a", 1, input));
        history.add(new ActivityScheduled("branchB", "t-b", 1, input));
        history.add(new ActivityCompleted("branchA", 1, mapper.createObjectNode().put("a", 1)));

        // Join must NOT be scheduled until branchB also finishes.
        assertThat(Decider.decide(def, history)).isEmpty();

        history.add(new ActivityCompleted("branchB", 1, mapper.createObjectNode().put("b", 2)));
        assertThat(Decider.decide(def, history))
                .containsExactly(new Command.ScheduleActivity("join", "t-join", 1, input));
    }

    @Test
    void conditionalSkipAllowsDependentsToProceed() {
        WorkflowDefinition def = WorkflowDefinition.builder("conditional")
                .activity("check", "t-check")
                .activity("notify-vip", "t-vip", a -> a
                        .dependsOn("check")
                        .condition(new ActivityCondition("check", "tier", ConditionOperator.EQUALS, TextNode.valueOf("VIP"))))
                .activity("finalize", "t-fin", a -> a.dependsOn("notify-vip"))
                .build();

        ObjectNode input = mapper.createObjectNode();
        List<HistoryEvent> history = List.of(
                new WorkflowStarted(input),
                new ActivityScheduled("check", "t-check", 1, input),
                new ActivityCompleted("check", 1, mapper.createObjectNode().put("tier", "STANDARD"))
        );

        List<Command> cmds = Decider.decide(def, history);
        assertThat(cmds).containsExactly(
                new Command.SkipActivity("notify-vip"),
                new Command.ScheduleActivity("finalize", "t-fin", 1, input)
        );
    }

    @Test
    void retryThenFailWhenAttemptsExhausted() {
        WorkflowDefinition def = WorkflowDefinition.builder("retry-fail")
                .activity("pay", "charge-payment", a -> a
                        .retryPolicy(RetryPolicy.builder().maxAttempts(2).build()))
                .build();

        ObjectNode input = mapper.createObjectNode().put("amount", 10);
        List<HistoryEvent> history = new ArrayList<>(List.of(
                new WorkflowStarted(input),
                new ActivityScheduled("pay", "charge-payment", 1, input),
                new ActivityStarted("pay", 1, "w1"),
                new ActivityFailed("pay", 1, "transient network error", true)
        ));

        // Attempt 1 failed retryably -> schedule attempt 2 with initialIntervalMs (1000ms) backoff
        assertThat(Decider.decide(def, history))
                .containsExactly(new Command.ScheduleActivity("pay", "charge-payment", 2, input, 1_000L));

        history.add(new ActivityScheduled("pay", "charge-payment", 2, input));
        history.add(new ActivityStarted("pay", 2, "w1"));
        history.add(new ActivityFailed("pay", 2, "gateway down", true));

        // Attempt 2 exhausted maxAttempts(2) -> fail workflow
        List<Command> failCmds = Decider.decide(def, history);
        assertThat(failCmds).hasSize(1);
        assertThat(failCmds.getFirst()).isInstanceOf(Command.FailWorkflow.class);
        assertThat(((Command.FailWorkflow) failCmds.getFirst()).reason())
                .contains("pay")
                .contains("2 attempt(s)");
    }

    @Test
    void nonRetryableFailureFailsImmediately() {
        WorkflowDefinition def = WorkflowDefinition.builder("non-retryable")
                .activity("pay", "charge-payment", a -> a
                        .retryPolicy(RetryPolicy.builder().maxAttempts(5).build()))
                .build();

        ObjectNode input = mapper.createObjectNode();
        List<HistoryEvent> history = List.of(
                new WorkflowStarted(input),
                new ActivityScheduled("pay", "charge-payment", 1, input),
                new ActivityFailed("pay", 1, "invalid card", false)
        );

        List<Command> cmds = Decider.decide(def, history);
        assertThat(cmds).hasSize(1);
        assertThat(cmds.getFirst()).isInstanceOf(Command.FailWorkflow.class);
    }

    @Test
    void replayIsDeterministic() {
        WorkflowDefinition def = WorkflowDefinition.builder("det")
                .activity("a", "ta")
                .activity("b", "tb", b -> b.dependsOn("a"))
                .activity("c", "tc", c -> c.dependsOn("b"))
                .build();

        ObjectNode input = mapper.createObjectNode().put("x", 1);
        List<HistoryEvent> history = List.of(
                new WorkflowStarted(input),
                new ActivityScheduled("a", "ta", 1, input),
                new ActivityStarted("a", 1, "w1"),
                new ActivityCompleted("a", 1, mapper.createObjectNode().put("val", 10)),
                new ActivitySkipped("b")
        );

        ExecutionState state1 = Decider.replay(def, history);
        ExecutionState state2 = Decider.replay(def, history);
        List<Command> cmds1 = Decider.decide(def, history);
        List<Command> cmds2 = Decider.decide(def, history);

        assertThat(state1).isEqualTo(state2);
        assertThat(cmds1).isEqualTo(cmds2);
        assertThat(state1.activityStatuses().get("a")).isEqualTo(ActivityStatus.COMPLETED);
        assertThat(state1.activityStatuses().get("b")).isEqualTo(ActivityStatus.SKIPPED);
        assertThat(state1.activityStatuses().get("c")).isEqualTo(ActivityStatus.NOT_SCHEDULED);

        // Terminal workflow returns no further commands
        List<HistoryEvent> completedHistory = new ArrayList<>(history);
        completedHistory.add(new WorkflowCompleted(mapper.createObjectNode()));
        assertThat(Decider.decide(def, completedHistory)).isEmpty();
    }
}
