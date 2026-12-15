package io.durableflow.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Retry configuration for an activity.
 *
 * @param maxAttempts        maximum total attempts including the initial attempt (must be &gt;= 1)
 * @param initialIntervalMs  initial backoff delay in milliseconds
 * @param backoffCoefficient multiplier applied to the delay on each retry
 * @param maxIntervalMs      upper bound for backoff delay in milliseconds
 * @param jitter             randomization fraction in {@code [0.0, 1.0]}
 */
public record RetryPolicy(
        @JsonProperty("maxAttempts") int maxAttempts,
        @JsonProperty("initialIntervalMs") long initialIntervalMs,
        @JsonProperty("backoffCoefficient") double backoffCoefficient,
        @JsonProperty("maxIntervalMs") long maxIntervalMs,
        @JsonProperty("jitter") double jitter
) {
    @JsonCreator
    public RetryPolicy {
    }

    /**
     * Returns a policy with no retries (single attempt).
     */
    public static RetryPolicy none() {
        return new RetryPolicy(1, 0L, 1.0, 0L, 0.0);
    }

    /**
     * Returns a sensible default retry policy (3 attempts, 1s initial backoff, 2x multiplier).
     */
    public static RetryPolicy defaultPolicy() {
        return new RetryPolicy(3, 1_000L, 2.0, 60_000L, 0.1);
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Fluent builder for {@link RetryPolicy}.
     */
    public static final class Builder {
        private int maxAttempts = 3;
        private long initialIntervalMs = 1_000L;
        private double backoffCoefficient = 2.0;
        private long maxIntervalMs = 60_000L;
        private double jitter = 0.1;

        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        public Builder initialIntervalMs(long initialIntervalMs) {
            this.initialIntervalMs = initialIntervalMs;
            return this;
        }

        public Builder backoffCoefficient(double backoffCoefficient) {
            this.backoffCoefficient = backoffCoefficient;
            return this;
        }

        public Builder maxIntervalMs(long maxIntervalMs) {
            this.maxIntervalMs = maxIntervalMs;
            return this;
        }

        public Builder jitter(double jitter) {
            this.jitter = jitter;
            return this;
        }

        public RetryPolicy build() {
            return new RetryPolicy(maxAttempts, initialIntervalMs, backoffCoefficient, maxIntervalMs, jitter);
        }
    }
}
