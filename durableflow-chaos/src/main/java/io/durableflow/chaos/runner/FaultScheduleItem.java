package io.durableflow.chaos.runner;

/**
 * Scheduled fault injection event relative to the start of a chaos run.
 */
public record FaultScheduleItem(String faultName, long injectAfterMs, long durationMs) {
}
