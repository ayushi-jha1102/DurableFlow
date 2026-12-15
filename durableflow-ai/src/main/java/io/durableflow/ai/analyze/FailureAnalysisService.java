package io.durableflow.ai.analyze;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.durableflow.ai.generate.AiUsage;
import io.durableflow.ai.llm.LlmClient;
import io.durableflow.ai.llm.LlmRequest;
import io.durableflow.ai.llm.LlmResponse;
import io.durableflow.ai.llm.ResilientLlmClient;
import io.durableflow.ai.redact.RedactionReport;
import io.durableflow.ai.redact.Redactor;
import io.durableflow.ai.validation.WorkflowJsonValidator;
import io.durableflow.model.definition.WorkflowDefinition;
import io.durableflow.model.event.ActivityCompleted;
import io.durableflow.model.event.ActivityFailed;
import io.durableflow.model.event.ActivityScheduled;
import io.durableflow.model.event.ActivityTimedOut;
import io.durableflow.model.event.StoredEvent;
import io.durableflow.model.event.WorkflowFailed;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Compacts and redacts failed execution history before requesting structured root-cause
 * analysis from an {@link LlmClient}, validates cited event sequences, and caches results.
 */
public final class FailureAnalysisService {

    public static final String PROMPT_VERSION = "analyze-failure.v1";
    private static final String PROMPT_RESOURCE = "/prompts/" + PROMPT_VERSION + ".txt";
    private static final int MAX_OUTPUT_TOKENS = 1_024;

    private final LlmClient llmClient;
    private final Redactor redactor;
    private final FailureAnalysisCache cache;
    private final ObjectMapper objectMapper;
    private final String systemPrompt;

    public FailureAnalysisService(
            LlmClient llmClient,
            Redactor redactor,
            FailureAnalysisCache cache,
            ObjectMapper objectMapper
    ) {
        this.llmClient = Objects.requireNonNull(llmClient);
        this.redactor = Objects.requireNonNull(redactor);
        this.cache = Objects.requireNonNull(cache);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.systemPrompt = loadPrompt();
    }

    public FailureAnalysisResult analyze(
            String namespace,
            UUID executionId,
            WorkflowDefinition definition,
            List<StoredEvent> storedEvents,
            boolean forceRefresh
    ) {
        long lastSeq = storedEvents.isEmpty() ? 0L : storedEvents.getLast().sequenceNumber();
        String cacheKey = executionId + ":" + lastSeq + ":" + PROMPT_VERSION;

        if (!forceRefresh) {
            Optional<FailureAnalysisResult> hit = cache.get(cacheKey);
            if (hit.isPresent()) {
                FailureAnalysisResult cached = hit.get();
                return new FailureAnalysisResult(
                        cached.rootCause(), cached.category(), cached.evidence(),
                        cached.droppedInvalidEvidenceCount(), cached.suggestedFix(),
                        cached.confidence(), cached.usage(), cached.redactionApplied(),
                        cached.redactionReport(), true, cached.promptVersion());
            }
        }

        ObjectNode compacted = compactExecution(definition, storedEvents);
        Redactor.RedactedJson redacted = redactor.redactJson(namespace, compacted);
        RedactionReport report = redacted.report();

        String userPrompt = "<<<EXECUTION_DATA>>>\n" + redacted.node().toPrettyString()
                + "\n<<<END_EXECUTION_DATA>>>";

        LlmResponse response = (llmClient instanceof ResilientLlmClient resilient)
                ? resilient.complete(namespace, LlmRequest.deterministic(systemPrompt, userPrompt, MAX_OUTPUT_TOKENS))
                : llmClient.complete(LlmRequest.deterministic(systemPrompt, userPrompt, MAX_OUTPUT_TOKENS));

        Set<Long> validSequences = new HashSet<>();
        for (StoredEvent se : storedEvents) {
            validSequences.add(se.sequenceNumber());
        }

        FailureAnalysisResult parsed = parseAndValidateResponse(
                response, validSequences, report);
        cache.put(cacheKey, parsed);
        return parsed;
    }

    private ObjectNode compactExecution(WorkflowDefinition definition, List<StoredEvent> events) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("definitionName", definition.name());
        root.put("definitionVersion", definition.version());

        ArrayNode acts = root.putArray("activities");
        for (var act : definition.activities()) {
            ObjectNode a = acts.addObject();
            a.put("id", act.id());
            a.put("type", act.type());
            a.put("maxAttempts", act.retryPolicy().maxAttempts());
        }

        ArrayNode evArray = root.putArray("events");
        for (StoredEvent se : events) {
            ObjectNode ev = evArray.addObject();
            ev.put("sequenceNumber", se.sequenceNumber());
            ev.put("type", se.type());
            ev.put("timestamp", se.timestamp().toString());
            switch (se.payload()) {
                case ActivityScheduled s -> {
                    ev.put("activityId", s.activityId());
                    ev.put("attempt", s.attempt());
                }
                case ActivityCompleted c -> {
                    ev.put("activityId", c.activityId());
                    ev.put("attempt", c.attempt());
                    ev.put("resultKeys", c.result() != null ? c.result().size() : 0);
                }
                case ActivityFailed f -> {
                    ev.put("activityId", f.activityId());
                    ev.put("attempt", f.attempt());
                    ev.put("retryable", f.retryable());
                    ev.put("error", f.error());
                }
                case ActivityTimedOut t -> {
                    ev.put("activityId", t.activityId());
                    ev.put("attempt", t.attempt());
                    ev.put("reason", t.reason());
                }
                case WorkflowFailed wf -> ev.put("reason", wf.reason());
                default -> {
                    // Compact other events to metadata only
                }
            }
        }
        return root;
    }

    private FailureAnalysisResult parseAndValidateResponse(
            LlmResponse response,
            Set<Long> validSequences,
            RedactionReport report
    ) {
        String extracted = WorkflowJsonValidator.extractJson(response.content());
        AiUsage usage = new AiUsage(response.inputTokens(), response.outputTokens(), response.latencyMs());
        try {
            JsonNode tree = objectMapper.readTree(extracted);
            String rootCause = tree.path("rootCause").asText("Unable to determine root cause.");
            FailureCategory category = parseEnum(
                    FailureCategory.class, tree.path("category").asText("UNKNOWN"), FailureCategory.UNKNOWN);
            ConfidenceLevel confidence = parseEnum(
                    ConfidenceLevel.class, tree.path("confidence").asText("LOW"), ConfidenceLevel.LOW);
            String suggestedFix = tree.path("suggestedFix").asText("Inspect failed activity logs.");

            List<EvidenceItem> evidence = new ArrayList<>();
            int dropped = 0;
            JsonNode evNode = tree.path("evidence");
            if (evNode.isArray()) {
                for (JsonNode item : evNode) {
                    long seq = item.path("eventSequence").asLong(-1L);
                    String quote = item.path("quote").asText("");
                    if (validSequences.contains(seq)) {
                        evidence.add(new EvidenceItem(seq, quote));
                    } else {
                        dropped++;
                    }
                }
            }

            return new FailureAnalysisResult(
                    rootCause,
                    category,
                    List.copyOf(evidence),
                    dropped,
                    suggestedFix,
                    confidence,
                    usage,
                    report.anyApplied(),
                    report,
                    false,
                    PROMPT_VERSION
            );
        } catch (Exception e) {
            return new FailureAnalysisResult(
                    "Model returned unstructured output.",
                    FailureCategory.UNKNOWN,
                    List.of(),
                    0,
                    "Inspect the execution history timeline manually.",
                    ConfidenceLevel.LOW,
                    usage,
                    report.anyApplied(),
                    report,
                    false,
                    PROMPT_VERSION
            );
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> enumType, String raw, E fallback) {
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase());
        } catch (Exception e) {
            return fallback;
        }
    }

    private String loadPrompt() {
        try (InputStream is = getClass().getResourceAsStream(PROMPT_RESOURCE)) {
            if (is == null) {
                throw new IllegalStateException("Missing prompt template: " + PROMPT_RESOURCE);
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load prompt template " + PROMPT_RESOURCE, e);
        }
    }
}
