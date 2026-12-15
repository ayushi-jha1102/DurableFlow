package io.durableflow.ai.analyze;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory {@link FailureAnalysisCache} used standalone or as fallback when Redis is unavailable.
 */
public final class InMemoryFailureAnalysisCache implements FailureAnalysisCache {

    private final ConcurrentHashMap<String, FailureAnalysisResult> store = new ConcurrentHashMap<>();

    @Override
    public Optional<FailureAnalysisResult> get(String cacheKey) {
        return Optional.ofNullable(store.get(cacheKey));
    }

    @Override
    public void put(String cacheKey, FailureAnalysisResult result) {
        store.put(cacheKey, result);
    }
}
