package io.durableflow.server.security;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple in-memory sliding-window rate limiter keyed by client IP and username for login attempts.
 */
@Component
public class LoginRateLimiter {

    private static final int MAX_FAILURES = 5;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final ConcurrentHashMap<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

    public void checkAllowed(String clientIp, String username) {
        String key = key(clientIp, username);
        Deque<Instant> timestamps = attempts.get(key);
        if (timestamps == null) {
            return;
        }
        Instant cutoff = Instant.now().minus(WINDOW);
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= MAX_FAILURES) {
                throw new TooManyRequestsException("Too many failed login attempts; please try again later");
            }
        }
    }

    public void recordFailure(String clientIp, String username) {
        String key = key(clientIp, username);
        Deque<Instant> timestamps = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
        Instant now = Instant.now();
        Instant cutoff = now.minus(WINDOW);
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            timestamps.addLast(now);
        }
    }

    public void reset(String clientIp, String username) {
        attempts.remove(key(clientIp, username));
    }

    private static String key(String clientIp, String username) {
        return (clientIp != null ? clientIp : "unknown") + ":" + (username != null ? username : "");
    }
}
