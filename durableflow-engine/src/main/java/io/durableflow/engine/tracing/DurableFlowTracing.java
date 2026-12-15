package io.durableflow.engine.tracing;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapSetter;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Shared OpenTelemetry helpers for creating spans and propagating W3C {@code traceparent}
 * context across engine operations, gRPC task dispatch, timers, signals, and AI calls.
 */
public final class DurableFlowTracing {

    public static final String TRACEPARENT_HEADER = "traceparent";

    private static final TextMapSetter<Map<String, String>> MAP_SETTER = (carrier, key, value) -> {
        if (carrier != null && key != null && value != null) {
            carrier.put(key, value);
        }
    };

    private static final TextMapGetter<Map<String, String>> MAP_GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(Map<String, String> carrier) {
            return carrier != null ? carrier.keySet() : java.util.List.of();
        }

        @Override
        public String get(Map<String, String> carrier, String key) {
            return carrier != null ? carrier.get(key) : null;
        }
    };

    private DurableFlowTracing() {
    }

    public static Tracer tracer(String instrumentationScope) {
        return GlobalOpenTelemetry.get().getTracer(instrumentationScope);
    }

    public static Tracer tracer(OpenTelemetry openTelemetry, String instrumentationScope) {
        OpenTelemetry otel = openTelemetry != null ? openTelemetry : GlobalOpenTelemetry.get();
        return otel.getTracer(instrumentationScope);
    }

    /**
     * Serializes the current (or provided) OpenTelemetry {@link Context} into a W3C {@code traceparent} string.
     */
    public static String injectTraceparent(Context context) {
        Map<String, String> carrier = new HashMap<>(2);
        W3CTraceContextPropagator.getInstance().inject(
                context != null ? context : Context.current(),
                carrier,
                MAP_SETTER
        );
        return carrier.getOrDefault(TRACEPARENT_HEADER, "");
    }

    /**
     * Extracts a W3C {@code traceparent} string into an OpenTelemetry {@link Context},
     * falling back to {@link Context#current()} if missing or blank.
     */
    public static Context extractTraceparent(String traceparent) {
        if (traceparent == null || traceparent.isBlank()) {
            return Context.current();
        }
        Map<String, String> carrier = Map.of(TRACEPARENT_HEADER, traceparent.trim());
        return W3CTraceContextPropagator.getInstance().extract(Context.root(), carrier, MAP_GETTER);
    }

    /**
     * Executes {@code supplier} inside a child span, recording any thrown exception on the span.
     */
    public static <T> T inSpan(
            String scope,
            String spanName,
            SpanKind kind,
            Map<String, String> attributes,
            Supplier<T> supplier
    ) {
        Span span = tracer(scope).spanBuilder(spanName).setSpanKind(kind).startSpan();
        if (attributes != null) {
            attributes.forEach(span::setAttribute);
        }
        try (Scope ignored = span.makeCurrent()) {
            return supplier.get();
        } catch (RuntimeException | Error e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            throw e;
        } finally {
            span.end();
        }
    }
}
