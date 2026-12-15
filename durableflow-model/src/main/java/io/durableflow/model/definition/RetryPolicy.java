package io.durableflow.model.definition;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.concurrent.ThreadLocalRandom;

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
     * Computes the retry backoff delay in milliseconds for the given 1-based failed attempt.
     *
     * @param attempt 1-based attempt number that just failed
     * @return delay in milliseconds before the next attempt
     */
    public long computeDelayMs(int attempt) {
        return computeDelayMs(attempt, ThreadLocalRandom.current().nextDouble());
    }

    /**
     * Deterministic overload of {@link #computeDelayMs(int)} taking a random sample in {@code [0.0, 1.0)}.
     *
     * @param attempt      1-based attempt number that just failed
     * @param randomSample sample in {@code [0.0, 1.0)} used to compute symmetric jitter
     * @return delay in milliseconds clamped to {@code [0, maxIntervalMs]}
     */
    public long computeDelayMs(int attempt, double randomSample) {
        if (initialIntervalMs <= 0) {
            return 0L;
        }
        double exponent = Math.max(0, attempt - 1);
        double base = initialIntervalMs * Math.pow(backoffCoefficient, exponent);
        double capped = Math.min(base, maxIntervalMs);
        double clampedSample = Math.max(0.0, Math.min(1.0, randomSample));
        double jitterDelta = capped * jitter * (clampedSample * 2.0 - 1.0);
        long result = Math.round(capped + jitterDelta);
        return Math.max(0L, Math.min(maxIntervalMs, result));
    }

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
