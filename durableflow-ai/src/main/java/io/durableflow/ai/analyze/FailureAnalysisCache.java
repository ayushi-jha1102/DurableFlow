package io.durableflow.ai.analyze;

import java.util.Optional;

/**
 * Cache for {@link FailureAnalysisResult} keyed by {@code (executionId, lastEventSequence, promptVersion)}.
 */
public interface FailureAnalysisCache {

    Optional<FailureAnalysisResult> get(String cacheKey);

    void put(String cacheKey, FailureAnalysisResult result);
}
