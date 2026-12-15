package io.durableflow.model.definition;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;

/**
 * Definition of a single activity node within a {@link WorkflowDefinition} DAG.
 * Supports worker activities, durable timers ({@code type = "TIMER"} or {@code delaySeconds}),
 * external signal waits ({@code waitForSignal}), and child workflow invocations ({@code childWorkflow}).
 *
 * @param id            unique identifier of this activity within the workflow
 * @param type          worker task type (or {@code TIMER} / {@code SIGNAL} / {@code CHILD_WORKFLOW})
 * @param dependsOn     ids of upstream activities that must finish before this activity is scheduled
 * @param condition     optional guard evaluated before scheduling
 * @param retryPolicy   retry configuration; defaults to {@link RetryPolicy#DEFAULT} if omitted
 * @param timeouts      timeout configuration; defaults to {@link TimeoutPolicy#DEFAULT} if omitted
 * @param delaySeconds  optional durable timer delay in seconds (or signal timeout if {@code waitForSignal} is set)
 * @param waitForSignal optional signal name to pause on until delivered
 * @param childWorkflow optional child workflow specification
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record ActivityDefinition(
        String id,
        String type,
        List<String> dependsOn,
        ActivityCondition condition,
        RetryPolicy retryPolicy,
        TimeoutPolicy timeouts,
        Integer delaySeconds,
        String waitForSignal,
        ChildWorkflowSpec childWorkflow
) {
    @JsonCreator
    public ActivityDefinition {
        dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
        retryPolicy = retryPolicy == null ? RetryPolicy.DEFAULT : retryPolicy;
        timeouts = timeouts == null ? TimeoutPolicy.DEFAULT : timeouts;
    }

    /**
     * Convenience 6-argument constructor for standard worker activities.
     */
    public ActivityDefinition(
            String id,
            String type,
            List<String> dependsOn,
            ActivityCondition condition,
            RetryPolicy retryPolicy,
            TimeoutPolicy timeouts
    ) {
        this(id, type, dependsOn, condition, retryPolicy, timeouts, null, null, null);
    }

    @JsonIgnore
    public boolean isSignalWaitActivity() {
        return waitForSignal != null && !waitForSignal.isBlank();
    }

    @JsonIgnore
    public boolean isChildWorkflowActivity() {
        return childWorkflow != null;
    }

    @JsonIgnore
    public boolean isTimerActivity() {
        return !isSignalWaitActivity() && !isChildWorkflowActivity()
                && ("TIMER".equalsIgnoreCase(type) || delaySeconds != null);
    }

    @JsonIgnore
    public boolean isWorkerActivity() {
        return !isTimerActivity() && !isSignalWaitActivity() && !isChildWorkflowActivity();
    }

    /**
     * Creates a new builder for an activity with the given id and type.
     *
     * @param id   unique activity id
     * @param type activity type
     * @return a new builder
     */
    public static Builder builder(String id, String type) {
        return new Builder(id, type);
    }

    /** Fluent builder for {@link ActivityDefinition}. */
    public static final class Builder {
        private final String id;
        private final String type;
        private final List<String> dependsOn = new ArrayList<>();
        private ActivityCondition condition;
        private RetryPolicy retryPolicy = RetryPolicy.DEFAULT;
        private TimeoutPolicy timeouts = TimeoutPolicy.DEFAULT;
        private Integer delaySeconds;
        private String waitForSignal;
        private ChildWorkflowSpec childWorkflow;

        private Builder(String id, String type) {
            this.id = id;
            this.type = type;
        }

        public Builder dependsOn(String... activityIds) {
            this.dependsOn.addAll(List.of(activityIds));
            return this;
        }

        public Builder dependsOn(List<String> activityIds) {
            this.dependsOn.addAll(activityIds);
            return this;
        }

        public Builder condition(ActivityCondition condition) {
            this.condition = condition;
            return this;
        }

        public Builder retryPolicy(RetryPolicy retryPolicy) {
            this.retryPolicy = retryPolicy;
            return this;
        }

        public Builder timeouts(TimeoutPolicy timeouts) {
            this.timeouts = timeouts;
            return this;
        }

        public Builder delaySeconds(int delaySeconds) {
            this.delaySeconds = delaySeconds;
            return this;
        }

        public Builder waitForSignal(String signalName) {
            this.waitForSignal = signalName;
            return this;
        }

        public Builder childWorkflow(String name) {
            this.childWorkflow = new ChildWorkflowSpec(name, null);
            return this;
        }

        public Builder childWorkflow(String name, Integer version) {
            this.childWorkflow = new ChildWorkflowSpec(name, version);
            return this;
        }

        public ActivityDefinition build() {
            return new ActivityDefinition(
                    id, type, dependsOn, condition, retryPolicy, timeouts,
                    delaySeconds, waitForSignal, childWorkflow);
        }
    }
}
