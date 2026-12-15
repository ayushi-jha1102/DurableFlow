package io.durableflow.server.tracing;

import io.durableflow.engine.tracing.DurableFlowTracing;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TracingConfigTest {

    @Test
    void createsSdkWhenEnabledAndNoopWhenDisabled() {
        TracingConfig config = new TracingConfig();
        OpenTelemetry disabled = config.openTelemetry(false, "", "durableflow-server");
        assertThat(disabled).isSameAs(OpenTelemetry.noop());

        OpenTelemetry enabled = config.openTelemetry(true, "", "durableflow-server");
        assertThat(enabled).isNotSameAs(OpenTelemetry.noop());

        Span span = enabled.getTracer("test").spanBuilder("root").startSpan();
        try (Scope ignored = span.makeCurrent()) {
            String header = DurableFlowTracing.injectTraceparent(Context.current());
            assertThat(header).contains(span.getSpanContext().getTraceId());
            Context extracted = DurableFlowTracing.extractTraceparent(header);
            assertThat(Span.fromContext(extracted).getSpanContext().getTraceId())
                    .isEqualTo(span.getSpanContext().getTraceId());
        } finally {
            span.end();
        }

        String out = DurableFlowTracing.inSpan(
                "test", "op", SpanKind.INTERNAL, Map.of("k", "v"), () -> "ok");
        assertThat(out).isEqualTo("ok");
    }
}
