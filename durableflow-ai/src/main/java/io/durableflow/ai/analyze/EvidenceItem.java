package io.durableflow.ai.analyze;

/**
 * Grounded reference to a specific stored history event sequence number.
 */
public record EvidenceItem(long eventSequence, String quote) {
}
