package io.durableflow.ai.llm;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Deterministic in-memory {@link LlmClient} for unit and evaluation tests.
 */
public final class FakeLlmClient implements LlmClient {

    private final Deque<Supplier<LlmResponse>> scripted = new ArrayDeque<>();
    private final List<LlmRequest> recorded = new ArrayList<>();
    private boolean configured = true;

    public FakeLlmClient enqueueResponse(String content) {
        return enqueueResponse(content, 100, 50);
    }

    public FakeLlmClient enqueueResponse(String content, int inputTokens, int outputTokens) {
        scripted.addLast(() -> new LlmResponse(content, inputTokens, outputTokens, "fake-model", 5L));
        return this;
    }

    public FakeLlmClient enqueueError(LlmException exception) {
        Objects.requireNonNull(exception, "exception must not be null");
        scripted.addLast(() -> {
            throw exception;
        });
        return this;
    }

    public void setConfigured(boolean configured) {
        this.configured = configured;
    }

    public synchronized List<LlmRequest> recordedRequests() {
        return List.copyOf(recorded);
    }

    public synchronized void reset() {
        scripted.clear();
        recorded.clear();
        configured = true;
    }

    @Override
    public synchronized LlmResponse complete(LlmRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        if (!configured) {
            throw new LlmException(503, "FakeLlmClient is unconfigured", false, null);
        }
        recorded.add(request);
        Supplier<LlmResponse> next = scripted.pollFirst();
        if (next == null) {
            throw new IllegalStateException("FakeLlmClient has no more scripted responses");
        }
        return next.get();
    }

    @Override
    public boolean isConfigured() {
        return configured;
    }

    @Override
    public String providerName() {
        return "fake";
    }
}
