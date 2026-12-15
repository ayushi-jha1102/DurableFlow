package io.durableflow.model.definition;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Retry configuration for an activity execution.
 *
 * @param maxAttempts        maximum number of attempts including the initial attempt (must be &gt;= 1)
 * @param initialIntervalMs  initial delay before the first retry in milliseconds
 * @param backoffCoefficient multiplier applied to the delay on each subsequent retry
 * @param maxIntervalMs      upper bound on the retry delay in milliseconds
 * @param jitter             fractional random jitter in [0.0, 1.0] applied to retry delays
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record RetryPolicy(
        int maxAttempts,
        long initialIntervalMs,
        double backoffCoefficient,
        long maxIntervalMs,
        double jitter
) {
    /** Default retry policy: 1 attempt (no retries). */
    public static final RetryPolicy DEFAULT = new RetryPolicy(1, 1_000L, 2.0, 60_000L, 0.1);

    /**
     * Creates a new builder initialized with default values.
     *
     * @return a retry policy builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /** Fluent builder for {@link RetryPolicy}. */
    public static final class Builder {
        private int maxAttempts = DEFAULT.maxAttempts();
        private long initialIntervalMs = DEFAULT.initialIntervalMs();
        private double backoffCoefficient = DEFAULT.backoffCoefficient();
        private long maxIntervalMs = DEFAULT.maxIntervalMs();
        private double jitter = DEFAULT.jitter();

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
