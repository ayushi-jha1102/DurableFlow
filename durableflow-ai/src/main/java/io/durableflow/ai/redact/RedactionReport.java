package io.durableflow.ai.redact;

import java.util.Map;

/**
 * Summary of redactions applied before sending workflow data to an LLM.
 * Contains only rule counts and truncation flags—never raw secret values.
 */
public record RedactionReport(
        int totalRedactions,
        Map<String, Integer> countsByRule,
        boolean truncated
) {
    public RedactionReport {
        countsByRule = countsByRule == null ? Map.of() : Map.copyOf(countsByRule);
    }

    public boolean anyApplied() {
        return totalRedactions > 0 || truncated;
    }
}
