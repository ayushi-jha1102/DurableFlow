package io.durableflow.worker;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TracePropagationTest {

    @Test
    void extractsAndPropagatesW3cTraceparentAcrossWorkerBoundary() {
        InMemorySpanExporter exporter = InMemorySpanExporter.create();
        SdkTracerProvider provider = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                .build();
        OpenTelemetry otel = OpenTelemetrySdk.builder()
                .setTracerProvider(provider)
                .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                .build();
        Tracer tracer = otel.getTracer("test");

        Span dispatchSpan = tracer.spanBuilder("durableflow.task.dispatch").startSpan();
        String traceparent;
        try (Scope ignored = dispatchSpan.makeCurrent()) {
            traceparent = WorkerRunner.injectTraceContext(Context.current());
        } finally {
            dispatchSpan.end();
        }
        assertThat(traceparent).startsWith("00-");

        Context extracted = WorkerRunner.extractTraceContext(traceparent);
        Span workerSpan = tracer.spanBuilder("durableflow.activity.execute")
                .setParent(extracted)
                .startSpan();
        String outgoingTraceparent;
        try (Scope ignored = workerSpan.makeCurrent()) {
            outgoingTraceparent = WorkerRunner.injectTraceContext(Context.current());
        } finally {
            workerSpan.end();
        }

        assertThat(outgoingTraceparent).startsWith("00-" + dispatchSpan.getSpanContext().getTraceId() + "-");

        List<SpanData> spans = exporter.getFinishedSpanItems();
        assertThat(spans).hasSize(2);
        SpanData child = spans.get(1);
        assertThat(child.getTraceId()).isEqualTo(dispatchSpan.getSpanContext().getTraceId());
        assertThat(child.getParentSpanId()).isEqualTo(dispatchSpan.getSpanContext().getSpanId());
    }
}
