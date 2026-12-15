package io.durableflow.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Definition of a single activity node within a workflow DAG.
 *
 * @param id          unique identifier within the workflow
 * @param type        activity type used to route tasks to workers
 * @param dependsOn   ids of upstream activities that must finish before this activity is evaluated
 * @param condition   optional condition evaluated against an upstream activity's result
 * @param retryPolicy optional retry policy (defaults to single attempt when null)
 * @param timeouts    optional timeout policy
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ActivityDefinition(
        @JsonProperty("id") String id,
        @JsonProperty("type") String type,
        @JsonProperty("dependsOn") List<String> dependsOn,
        @JsonProperty("condition") Condition condition,
        @JsonProperty("retryPolicy") RetryPolicy retryPolicy,
        @JsonProperty("timeouts") TimeoutPolicy timeouts
) {
    @JsonCreator
    public ActivityDefinition {
        dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
    }

    /**
     * Returns the effective retry policy, falling back to {@link RetryPolicy#none()} if unset.
     */
    public RetryPolicy effectiveRetryPolicy() {
        return retryPolicy != null ? retryPolicy : RetryPolicy.none();
    }

    /**
     * Returns the effective timeout policy, falling back to {@link TimeoutPolicy#defaultPolicy()} if unset.
     */
    public TimeoutPolicy effectiveTimeouts() {
        return timeouts != null ? timeouts : TimeoutPolicy.defaultPolicy();
    }

    public static Builder builder(String id, String type) {
        return new Builder(id, type);
    }

    /**
     * Fluent builder for {@link ActivityDefinition}.
     */
    public static final class Builder {
        private final String id;
        private final String type;
        private final List<String> dependsOn = new ArrayList<>();
        private Condition condition;
        private RetryPolicy retryPolicy;
        private TimeoutPolicy timeouts;

        private Builder(String id, String type) {
            this.id = id;
            this.type = type;
        }

        public Builder dependsOn(String... activityIds) {
            this.dependsOn.addAll(Arrays.asList(activityIds));
            return this;
        }

        public Builder dependsOn(List<String> activityIds) {
            if (activityIds != null) {
                this.dependsOn.addAll(activityIds);
            }
            return this;
        }

        public Builder condition(Condition condition) {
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

        public ActivityDefinition build() {
            return new ActivityDefinition(id, type, dependsOn, condition, retryPolicy, timeouts);
        }
    }
}
