package io.durableflow.chaos.ledger;

import java.time.Instant;

/**
 * Row in the external {@code effect_ledger} table tracking how many times an activity body
 * started vs. how many times its effect was applied.
 */
public record LedgerEntry(
        String idempotencyKey,
        String executionId,
        String activityId,
        int bodyStarts,
        int appliedEffects,
        String lastWorkerId,
        Instant updatedAt
) {
}
