package io.durableflow.model.definition;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RetryPolicyTest {

    @Test
    void computesExponentialBackoffWithJitterDeterministically() {
        RetryPolicy policy = RetryPolicy.builder()
                .maxAttempts(5)
                .initialIntervalMs(1_000L)
                .backoffCoefficient(2.0)
                .maxIntervalMs(5_000L)
                .jitter(0.1)
                .build();

        // randomSample = 0.5 -> zero jitter delta
        assertThat(policy.computeDelayMs(1, 0.5)).isEqualTo(1_000L);
        assertThat(policy.computeDelayMs(2, 0.5)).isEqualTo(2_000L);
        assertThat(policy.computeDelayMs(3, 0.5)).isEqualTo(4_000L);
        // capped at maxIntervalMs
        assertThat(policy.computeDelayMs(4, 0.5)).isEqualTo(5_000L);

        // min jitter (randomSample = 0.0 -> -10%), max jitter (randomSample = 1.0 -> +10%, clamped to max)
        assertThat(policy.computeDelayMs(1, 0.0)).isEqualTo(900L);
        assertThat(policy.computeDelayMs(1, 1.0)).isEqualTo(1_100L);
        assertThat(policy.computeDelayMs(4, 1.0)).isEqualTo(5_000L);

        // random overload returns within bounds
        long randomDelay = policy.computeDelayMs(2);
        assertThat(randomDelay).isBetween(1_800L, 2_200L);
    }
}
