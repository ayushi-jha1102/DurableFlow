package io.durableflow.server.security;

/**
 * Thrown when login rate limiting is triggered for an IP + username combination.
 */
public class TooManyRequestsException extends RuntimeException {

    public TooManyRequestsException(String message) {
        super(message);
    }
}
