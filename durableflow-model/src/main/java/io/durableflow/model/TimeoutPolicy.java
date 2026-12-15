package io.durableflow.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Timeout configuration for an activity execution.
 *
 * @param startToCloseMs    maximum duration of a single attempt once started
 * @param scheduleToCloseMs maximum total duration from scheduling to completion across retries
 */
public record TimeoutPolicy(
        @JsonProperty("startToCloseMs") long startToCloseMs,
        @JsonProperty("scheduleToCloseMs") long scheduleToCloseMs
) {
    @JsonCreator
    public TimeoutPolicy {
    }

    /**
     * Returns default timeouts (30s start-to-close, 5m schedule-to-close).
     */
    public static TimeoutPolicy defaultPolicy() {
        return new TimeoutPolicy(30_000L, 300_000L);
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Fluent builder for {@link TimeoutPolicy}.
     */
    public static final class Builder {
        private long startToCloseMs = 30_000L;
        private long scheduleToCloseMs = 300_000L;

        public Builder startToCloseMs(long startToCloseMs) {
            this.startToCloseMs = startToCloseMs;
            return this;
        }

        public Builder scheduleToCloseMs(long scheduleToCloseMs) {
            this.scheduleToCloseMs = scheduleToCloseMs;
            return this;
        }

        public TimeoutPolicy build() {
            return new TimeoutPolicy(startToCloseMs, scheduleToCloseMs);
        }
    }
}
