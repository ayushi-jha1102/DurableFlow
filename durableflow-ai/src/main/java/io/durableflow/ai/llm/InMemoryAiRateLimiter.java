package io.durableflow.ai.llm;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory sliding-window {@link AiRateLimiter} used standalone or as fallback when Redis is unavailable.
 */
public final class InMemoryAiRateLimiter implements AiRateLimiter {

    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final int maxPerMinute;
    private final ConcurrentHashMap<String, Deque<Instant>> buckets = new ConcurrentHashMap<>();

    public InMemoryAiRateLimiter(int maxPerMinute) {
        if (maxPerMinute <= 0) {
            throw new IllegalArgumentException("maxPerMinute must be positive");
        }
        this.maxPerMinute = maxPerMinute;
    }

    @Override
    public void acquire(String key) {
        String bucketKey = (key == null || key.isBlank()) ? "default" : key;
        Deque<Instant> timestamps = buckets.computeIfAbsent(bucketKey, k -> new ArrayDeque<>());
        Instant now = Instant.now();
        Instant cutoff = now.minus(WINDOW);

        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxPerMinute) {
                throw new LlmException(429, "AI rate limit exceeded for namespace '" + bucketKey + "'", true, null);
            }
            timestamps.addLast(now);
        }
    }
}
