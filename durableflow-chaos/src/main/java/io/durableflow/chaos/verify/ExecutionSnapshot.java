package io.durableflow.chaos.verify;

import io.durableflow.chaos.ledger.LedgerEntry;
import io.durableflow.model.event.StoredEvent;

import java.util.List;

/**
 * Collected execution state, history events, and external ledger entries for invariant verification.
 */
public record ExecutionSnapshot(
        String executionId,
        String status,
        List<StoredEvent> history,
        List<LedgerEntry> ledgerEntries
) {
}
