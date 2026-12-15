package io.durableflow.model.definition;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Timeout configuration for an activity execution.
 *
 * @param startToCloseMs    maximum duration a worker may spend executing a single attempt
 * @param scheduleToCloseMs maximum total duration from scheduling until completion across retries
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record TimeoutPolicy(
        long startToCloseMs,
        long scheduleToCloseMs
) {
    /** Default timeouts: 30s start-to-close, 5m schedule-to-close. */
    public static final TimeoutPolicy DEFAULT = new TimeoutPolicy(30_000L, 300_000L);
}
