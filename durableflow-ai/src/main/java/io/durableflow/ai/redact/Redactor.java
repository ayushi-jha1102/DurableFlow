package io.durableflow.ai.redact;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import io.durableflow.model.event.EventSerializer;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redacts sensitive keys in nested JSON and PII/secrets in free text and stack traces
 * before any payload leaves the service boundary to an external LLM.
 */
public final class Redactor {

    public static final Set<String> DEFAULT_SENSITIVE_KEYS = Set.of(
            "password", "passwd", "secret", "token", "accesstoken", "refreshtoken",
            "authorization", "apikey", "api_key", "privatekey", "private_key",
            "cardnumber", "card_number", "creditcard", "cvv", "ssn", "email", "phone"
    );

    private static final Pattern JWT_PATTERN =
            Pattern.compile("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}");
    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]{8,}");
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");
    private static final Pattern CARD_PATTERN =
            Pattern.compile("\\b(?:\\d[ -]*?){13,19}\\b");
    private static final Pattern PHONE_PATTERN =
            Pattern.compile("\\+?\\d[\\d\\s().-]{8,14}\\d");
    private static final Pattern HEX_SECRET_PATTERN =
            Pattern.compile("\\b[0-9a-fA-F]{32,}\\b");
    private static final Pattern BASE64_SECRET_PATTERN =
            Pattern.compile("\\b[A-Za-z0-9+/]{36,}={0,2}\\b");

    private final Set<String> sensitiveKeys;
    private final Map<String, Set<String>> allowlistByNamespace;
    private final int maxStringLength;
    private final ObjectMapper objectMapper;

    public Redactor() {
        this(DEFAULT_SENSITIVE_KEYS, Map.of(), 1024, EventSerializer.createDefaultObjectMapper());
    }

    public Redactor(
            Set<String> sensitiveKeys,
            Map<String, Set<String>> allowlistByNamespace,
            int maxStringLength,
            ObjectMapper objectMapper
    ) {
        this.sensitiveKeys = sensitiveKeys.stream()
                .map(k -> k.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        this.allowlistByNamespace = allowlistByNamespace == null ? Map.of() : Map.copyOf(allowlistByNamespace);
        this.maxStringLength = Math.max(32, maxStringLength);
        this.objectMapper = objectMapper;
    }

    public record RedactedText(String text, RedactionReport report) {
    }

    public record RedactedJson(JsonNode node, RedactionReport report) {
    }

    public RedactedText redactText(String input) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        AtomicBoolean truncated = new AtomicBoolean(false);
        String out = applyTextRules(input, counts, truncated);
        return new RedactedText(out, buildReport(counts, truncated.get()));
    }

    public RedactedJson redactJson(String namespace, JsonNode root) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        AtomicBoolean truncated = new AtomicBoolean(false);
        Set<String> allowlist = allowlistByNamespace.getOrDefault(
                namespace == null ? "default" : namespace, Set.of());
        JsonNode redacted = redactNode(root, allowlist, counts, truncated);
        return new RedactedJson(redacted, buildReport(counts, truncated.get()));
    }

    private JsonNode redactNode(
            JsonNode node,
            Set<String> allowlist,
            Map<String, Integer> counts,
            AtomicBoolean truncated
    ) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return node;
        }
        if (node.isObject()) {
            ObjectNode copy = objectMapper.createObjectNode();
            node.fields().forEachRemaining(entry -> {
                String key = entry.getKey();
                String normalized = key.toLowerCase(Locale.ROOT);
                if (!allowlist.contains(key) && sensitiveKeys.contains(normalized)) {
                    counts.merge("sensitive_key", 1, Integer::sum);
                    copy.put(key, "[REDACTED]");
                } else {
                    copy.set(key, redactNode(entry.getValue(), allowlist, counts, truncated));
                }
            });
            return copy;
        }
        if (node.isArray()) {
            ArrayNode arr = objectMapper.createArrayNode();
            for (JsonNode item : node) {
                arr.add(redactNode(item, allowlist, counts, truncated));
            }
            return arr;
        }
        if (node.isTextual()) {
            return TextNode.valueOf(applyTextRules(node.asText(), counts, truncated));
        }
        return node;
    }

    private String applyTextRules(String raw, Map<String, Integer> counts, AtomicBoolean truncated) {
        if (raw == null) {
            return null;
        }
        String s = raw;
        s = replacePattern(s, JWT_PATTERN, "jwt", "[REDACTED:JWT]", counts);
        s = replacePattern(s, BEARER_PATTERN, "bearer", "Bearer [REDACTED]", counts);
        s = replacePattern(s, EMAIL_PATTERN, "email", "[REDACTED:EMAIL]", counts);
        s = replacePattern(s, CARD_PATTERN, "card_number", "[REDACTED:CARD]", counts);
        s = replacePattern(s, PHONE_PATTERN, "phone", "[REDACTED:PHONE]", counts);
        s = replacePattern(s, HEX_SECRET_PATTERN, "hex_secret", "[REDACTED:SECRET]", counts);
        s = replacePattern(s, BASE64_SECRET_PATTERN, "base64_secret", "[REDACTED:SECRET]", counts);

        if (s.length() > maxStringLength) {
            truncated.set(true);
            s = s.substring(0, maxStringLength) + "...[truncated]";
        }
        return s;
    }

    private static String replacePattern(
            String input,
            Pattern pattern,
            String rule,
            String replacement,
            Map<String, Integer> counts
    ) {
        Matcher matcher = pattern.matcher(input);
        StringBuilder sb = new StringBuilder();
        int matches = 0;
        while (matcher.find()) {
            matches++;
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        if (matches == 0) {
            return input;
        }
        matcher.appendTail(sb);
        counts.merge(rule, matches, Integer::sum);
        return sb.toString();
    }

    private static RedactionReport buildReport(Map<String, Integer> counts, boolean truncated) {
        int total = counts.values().stream().mapToInt(Integer::intValue).sum();
        return new RedactionReport(total, counts, truncated);
    }
}
