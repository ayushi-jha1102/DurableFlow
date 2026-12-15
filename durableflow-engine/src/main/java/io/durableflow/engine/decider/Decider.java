package io.durableflow.engine.decider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.durableflow.model.definition.ActivityCondition;
import io.durableflow.model.definition.ActivityDefinition;
import io.durableflow.model.definition.ConditionOperator;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityCompleted;
import io.durableflow.model.event.ActivityFailed;
import io.durableflow.model.event.ActivityReclaimed;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.ActivitySkipped;
import io.durableflow.model.event.ActivityStarted;
import io.durableflow.model.event.ActivityTimedOut;
import io.durableflow.model.event.ChildWorkflowCompleted;
import io.durableflow.model.event.ChildWorkflowFailed;
import io.durableflow.model.event.ChildWorkflowStarted;
import io.durableflow.model.event.EventSerializer;
import io.durableflow.model.event.HistoryEvent;
import io.durableflow.model.event.SignalConsumed;
import io.durableflow.model.event.SignalReceived;
import io.durableflow.model.event.TimerCancelled;
import io.durableflow.model.event.TimerFired;
import io.durableflow.model.event.TimerScheduled;
import io.durableflow.model.event.WorkflowCancelled;
import io.durableflow.model.event.WorkflowCompleted;
import io.durableflow.model.event.WorkflowFailed;
import io.durableflow.model.event.WorkflowStarted;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure, deterministic workflow decider.
 * Replays history events to reconstruct {@link ExecutionState} and computes the next {@link Command}s
 * without performing any I/O or side effects.
 */
public final class Decider {

    private static final ObjectMapper OBJECT_MAPPER = EventSerializer.createDefaultObjectMapper();

    private Decider() {
    }

    /**
     * Reconstructs {@link ExecutionState} by replaying {@code history} against {@code definition}.
     *
     * @param definition workflow definition
     * @param history    ordered list of history events
     * @return reconstructed execution state
     */
    public static ExecutionState replay(WorkflowDefinition definition, List<HistoryEvent> history) {
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(history, "history must not be null");
        return replayInternal(definition, history).toExecutionState();
    }

    /**
     * Replays {@code history} against {@code definition} and determines the next {@link Command}s to execute.
     *
     * @param definition workflow definition
     * @param history    ordered list of history events
     * @return deterministic list of commands to apply
     */
    public static List<Command> decide(WorkflowDefinition definition, List<HistoryEvent> history) {
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(history, "history must not be null");

        MutableState state = replayInternal(definition, history);
        if (state.status != ExecutionStatus.RUNNING) {
            return List.of();
        }

        List<Command> commands = new ArrayList<>();

        // 1. Check for failed/timed-out activities: either retry with backoff or fail the workflow.
        for (ActivityDefinition activity : definition.activities()) {
            String id = activity.id();
            if (state.statuses.get(id) == ActivityStatus.FAILED) {
                int attempts = state.attempts.getOrDefault(id, 0);
                boolean retryable = state.lastFailureRetryable.getOrDefault(id, false);
                if (retryable && attempts < activity.retryPolicy().maxAttempts()) {
                    int nextAttempt = attempts + 1;
                    long delayMs = activity.retryPolicy().computeDelayMs(attempts, 0.5);
                    commands.add(new Command.ScheduleActivity(
                            id, activity.type(), nextAttempt, state.workflowInput, delayMs));
                    state.statuses.put(id, ActivityStatus.SCHEDULED);
                    state.attempts.put(id, nextAttempt);
                } else {
                    String error = state.lastErrors.getOrDefault(id, "unknown error");
                    commands.add(new Command.FailWorkflow(
                            "Activity '" + id + "' failed after " + attempts + " attempt(s): " + error));
                    return List.copyOf(commands);
                }
            }
        }

        // 2. Wake up any WAITING_SIGNAL activities if a matching signal has arrived.
        for (ActivityDefinition activity : definition.activities()) {
            String id = activity.id();
            if (state.statuses.get(id) == ActivityStatus.WAITING_SIGNAL) {
                JsonNode signalPayload = state.pollSignal(activity.waitForSignal());
                if (signalPayload != null) {
                    commands.add(new Command.ConsumeSignal(id, activity.waitForSignal(), signalPayload));
                    state.statuses.put(id, ActivityStatus.COMPLETED);
                    state.results.put(id, signalPayload);
                }
            }
        }

        // 3. Schedule ready activities or skip those whose conditions evaluate to false.
        boolean progressed;
        do {
            progressed = false;
            for (ActivityDefinition activity : definition.activities()) {
                String id = activity.id();
                if (state.statuses.get(id) != ActivityStatus.NOT_SCHEDULED) {
                    continue;
                }
                if (!allDependenciesFinished(activity, state.statuses)) {
                    continue;
                }
                if (activity.condition() != null && !evaluateCondition(activity.condition(), state.results)) {
                    commands.add(new Command.SkipActivity(id));
                    state.statuses.put(id, ActivityStatus.SKIPPED);
                    progressed = true;
                } else if (activity.isTimerActivity()) {
                    int delay = activity.delaySeconds() != null ? activity.delaySeconds() : 0;
                    commands.add(new Command.ScheduleTimer(id, delay));
                    state.statuses.put(id, ActivityStatus.WAITING_TIMER);
                    progressed = true;
                } else if (activity.isSignalWaitActivity()) {
                    JsonNode buffered = state.pollSignal(activity.waitForSignal());
                    if (buffered != null) {
                        commands.add(new Command.ConsumeSignal(id, activity.waitForSignal(), buffered));
                        state.statuses.put(id, ActivityStatus.COMPLETED);
                        state.results.put(id, buffered);
                    } else {
                        commands.add(new Command.WaitForSignal(
                                id, activity.waitForSignal(), activity.delaySeconds()));
                        state.statuses.put(id, ActivityStatus.WAITING_SIGNAL);
                    }
                    progressed = true;
                } else if (activity.isChildWorkflowActivity()) {
                    commands.add(new Command.StartChildWorkflow(
                            id,
                            activity.childWorkflow().name(),
                            activity.childWorkflow().version(),
                            state.workflowInput));
                    state.statuses.put(id, ActivityStatus.WAITING_CHILD);
                    progressed = true;
                } else {
                    commands.add(new Command.ScheduleActivity(id, activity.type(), 1, state.workflowInput, 0L));
                    state.statuses.put(id, ActivityStatus.SCHEDULED);
                    state.attempts.put(id, 1);
                    progressed = true;
                }
            }
        } while (progressed);

        // 4. Complete workflow if every activity is COMPLETED or SKIPPED.
        boolean allFinished = definition.activities().stream()
                .map(a -> state.statuses.get(a.id()))
                .allMatch(Decider::isFinished);

        if (allFinished) {
            ObjectNode aggregated = OBJECT_MAPPER.createObjectNode();
            for (Map.Entry<String, JsonNode> entry : state.results.entrySet()) {
                aggregated.set(entry.getKey(), entry.getValue());
            }
            commands.add(new Command.CompleteWorkflow(aggregated));
        }

        return List.copyOf(commands);
    }

    private static MutableState replayInternal(WorkflowDefinition definition, List<HistoryEvent> history) {
        MutableState state = new MutableState(definition);
        for (HistoryEvent event : history) {
            switch (event) {
                case WorkflowStarted started -> state.workflowInput =
                        started.input() != null ? started.input() : NullNode.getInstance();
                case ActivityScheduled scheduled -> {
                    state.status = ExecutionStatus.RUNNING;
                    state.failureReason = null;
                    state.statuses.put(scheduled.activityId(), ActivityStatus.SCHEDULED);
                    state.attempts.put(scheduled.activityId(), scheduled.attempt());
                }
                case ActivityStarted started -> {
                    state.statuses.put(started.activityId(), ActivityStatus.RUNNING);
                    state.attempts.put(started.activityId(), started.attempt());
                }
                case ActivityCompleted completed -> {
                    state.statuses.put(completed.activityId(), ActivityStatus.COMPLETED);
                    state.attempts.put(completed.activityId(), completed.attempt());
                    if (completed.result() != null) {
                        state.results.put(completed.activityId(), completed.result());
                    }
                }
                case ActivityFailed failed -> {
                    state.statuses.put(failed.activityId(), ActivityStatus.FAILED);
                    state.attempts.put(failed.activityId(), failed.attempt());
                    state.lastErrors.put(failed.activityId(), failed.error());
                    state.lastFailureRetryable.put(failed.activityId(), failed.retryable());
                }
                case ActivityTimedOut timedOut -> {
                    state.statuses.put(timedOut.activityId(), ActivityStatus.FAILED);
                    state.attempts.put(timedOut.activityId(), timedOut.attempt());
                    state.lastErrors.put(timedOut.activityId(), timedOut.reason());
                    state.lastFailureRetryable.put(timedOut.activityId(), true);
                }
                case ActivityReclaimed ignored -> {
                    // Informational audit event; retry/failure state is governed by ActivityTimedOut.
                }
                case ActivitySkipped skipped -> state.statuses.put(skipped.activityId(), ActivityStatus.SKIPPED);
                case TimerScheduled scheduled -> {
                    ActivityDefinition act = definition.findActivity(scheduled.activityId()).orElse(null);
                    if (act != null && act.isTimerActivity()) {
                        state.statuses.put(scheduled.activityId(), ActivityStatus.WAITING_TIMER);
                    }
                }
                case TimerFired fired -> {
                    ActivityDefinition act = definition.findActivity(fired.activityId()).orElse(null);
                    if (act != null && act.isSignalWaitActivity()) {
                        state.statuses.put(fired.activityId(), ActivityStatus.FAILED);
                        state.lastErrors.put(fired.activityId(), "Timed out waiting for signal '" + act.waitForSignal() + "'");
                        state.lastFailureRetryable.put(fired.activityId(), false);
                    } else {
                        state.statuses.put(fired.activityId(), ActivityStatus.COMPLETED);
                        state.results.put(fired.activityId(), OBJECT_MAPPER.createObjectNode().put("timerFired", true));
                    }
                }
                case TimerCancelled ignored -> {
                    // Timer cancelled cleanly.
                }
                case SignalReceived received -> state.enqueueSignal(received.signalName(),
                        received.payload() != null ? received.payload() : NullNode.getInstance());
                case SignalConsumed consumed -> {
                    state.pollSignal(consumed.signalName());
                    state.statuses.put(consumed.activityId(), ActivityStatus.COMPLETED);
                    state.results.put(consumed.activityId(),
                            consumed.payload() != null ? consumed.payload() : NullNode.getInstance());
                }
                case ChildWorkflowStarted started ->
                        state.statuses.put(started.activityId(), ActivityStatus.WAITING_CHILD);
                case ChildWorkflowCompleted completed -> {
                    state.statuses.put(completed.activityId(), ActivityStatus.COMPLETED);
                    state.results.put(completed.activityId(),
                            completed.result() != null ? completed.result() : NullNode.getInstance());
                }
                case ChildWorkflowFailed failed -> {
                    state.statuses.put(failed.activityId(), ActivityStatus.FAILED);
                    state.lastErrors.put(failed.activityId(), failed.reason());
                    state.lastFailureRetryable.put(failed.activityId(), false);
                }
                case WorkflowCompleted completed -> {
                    state.status = ExecutionStatus.COMPLETED;
                    state.workflowResult = completed.result();
                }
                case WorkflowFailed failed -> {
                    state.status = ExecutionStatus.FAILED;
                    state.failureReason = failed.reason();
                }
                case WorkflowCancelled cancelled -> {
                    state.status = ExecutionStatus.CANCELLED;
                    state.failureReason = cancelled.reason();
                }
            }
        }
        return state;
    }

    private static boolean allDependenciesFinished(
            ActivityDefinition activity,
            Map<String, ActivityStatus> statuses
    ) {
        for (String dep : activity.dependsOn()) {
            if (!isFinished(statuses.get(dep))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isFinished(ActivityStatus status) {
        return status == ActivityStatus.COMPLETED || status == ActivityStatus.SKIPPED;
    }

    private static boolean evaluateCondition(ActivityCondition condition, Map<String, JsonNode> results) {
        JsonNode root = results.get(condition.activityId());
        if (root == null || root.isMissingNode() || root.isNull()) {
            return condition.operator() == ConditionOperator.NOT_EQUALS
                    && condition.expected() != null
                    && !condition.expected().isNull();
        }
        JsonNode current = root;
        for (String segment : condition.key().split("\\.")) {
            if (current == null || current.isMissingNode() || current.isNull()) {
                current = null;
                break;
            }
            current = current.get(segment);
        }
        boolean matches = jsonEquals(current, condition.expected());
        return condition.operator() == ConditionOperator.EQUALS ? matches : !matches;
    }

    private static boolean jsonEquals(JsonNode actual, JsonNode expected) {
        boolean actualNull = actual == null || actual.isNull() || actual.isMissingNode();
        boolean expectedNull = expected == null || expected.isNull() || expected.isMissingNode();
        if (actualNull && expectedNull) {
            return true;
        }
        if (actualNull || expectedNull) {
            return false;
        }
        if (actual.isNumber() && expected.isNumber()) {
            return actual.decimalValue().compareTo(expected.decimalValue()) == 0;
        }
        return actual.equals(expected);
    }

    private static final class MutableState {
        ExecutionStatus status = ExecutionStatus.RUNNING;
        JsonNode workflowInput = NullNode.getInstance();
        JsonNode workflowResult;
        String failureReason;
        final Map<String, ActivityStatus> statuses = new LinkedHashMap<>();
        final Map<String, Integer> attempts = new LinkedHashMap<>();
        final Map<String, JsonNode> results = new LinkedHashMap<>();
        final Map<String, String> lastErrors = new LinkedHashMap<>();
        final Map<String, Boolean> lastFailureRetryable = new LinkedHashMap<>();
        final Map<String, Deque<JsonNode>> unconsumedSignals = new HashMap<>();

        MutableState(WorkflowDefinition definition) {
            for (ActivityDefinition activity : definition.activities()) {
                statuses.put(activity.id(), ActivityStatus.NOT_SCHEDULED);
                attempts.put(activity.id(), 0);
            }
        }

        void enqueueSignal(String signalName, JsonNode payload) {
            unconsumedSignals.computeIfAbsent(signalName, k -> new ArrayDeque<>()).addLast(payload);
        }

        JsonNode pollSignal(String signalName) {
            Deque<JsonNode> queue = unconsumedSignals.get(signalName);
            return (queue == null || queue.isEmpty()) ? null : queue.pollFirst();
        }

        ExecutionState toExecutionState() {
            return new ExecutionState(
                    status,
                    workflowInput,
                    workflowResult,
                    failureReason,
                    Map.copyOf(statuses),
                    Map.copyOf(attempts),
                    Map.copyOf(results)
            );
        }
    }
}
