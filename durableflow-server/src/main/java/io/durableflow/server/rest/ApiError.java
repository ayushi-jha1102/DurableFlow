package io.durableflow.server.rest;

import java.time.Instant;
import java.util.List;

/**
 * Standard JSON error payload returned by the DurableFlow REST API.
 *
 * @param timestamp error occurrence timestamp
 * @param status    HTTP status code
 * @param error     HTTP status reason phrase
 * @param message   human-readable summary
 * @param details   optional list of detailed validation or field errors
 */
public record ApiError(
        Instant timestamp,
        int status,
        String error,
        String message,
        List<String> details
) {
    public static ApiError of(int status, String error, String message, List<String> details) {
        return new ApiError(Instant.now(), status, error, message, details == null ? List.of() : List.copyOf(details));
    }
}
