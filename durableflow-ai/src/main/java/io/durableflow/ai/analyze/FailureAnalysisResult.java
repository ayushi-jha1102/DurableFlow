package io.durableflow.ai.analyze;

import io.durableflow.ai.generate.AiUsage;
import io.durableflow.ai.redact.RedactionReport;

import java.util.List;

/**
 * Structured AI failure analysis returned by {@link FailureAnalysisService}.
 */
public record FailureAnalysisResult(
        String rootCause,
        FailureCategory category,
        List<EvidenceItem> evidence,
        int droppedInvalidEvidenceCount,
        String suggestedFix,
        ConfidenceLevel confidence,
        AiUsage usage,
        boolean redactionApplied,
        RedactionReport redactionReport,
        boolean cached,
        String promptVersion
) {
}
