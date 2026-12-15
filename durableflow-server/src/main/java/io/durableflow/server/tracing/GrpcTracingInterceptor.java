package io.durableflow.server.tracing;

import io.durableflow.engine.tracing.DurableFlowTracing;
import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import org.springframework.stereotype.Component;

/**
 * gRPC {@link ServerInterceptor} that extracts W3C {@code traceparent} metadata from incoming
 * worker RPCs and creates a child server span around call handling.
 */
@Component
public class GrpcTracingInterceptor implements ServerInterceptor {

    private static final Metadata.Key<String> TRACEPARENT_KEY =
            Metadata.Key.of(DurableFlowTracing.TRACEPARENT_HEADER, Metadata.ASCII_STRING_MARSHALLER);

    private final Tracer tracer;

    public GrpcTracingInterceptor(OpenTelemetry openTelemetry) {
        this.tracer = DurableFlowTracing.tracer(openTelemetry, "io.durableflow.server.grpc");
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call,
            Metadata headers,
            ServerCallHandler<ReqT, RespT> next
    ) {
        String traceparent = headers.get(TRACEPARENT_KEY);
        Context parentContext = DurableFlowTracing.extractTraceparent(traceparent);
        String methodName = call.getMethodDescriptor().getFullMethodName();
        Span span = tracer.spanBuilder("grpc/" + methodName)
                .setParent(parentContext)
                .setSpanKind(SpanKind.SERVER)
                .startSpan();

        try (Scope ignored = span.makeCurrent()) {
            ServerCall.Listener<ReqT> delegate = next.startCall(call, headers);
            return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(delegate) {
                @Override
                public void onMessage(ReqT message) {
                    try (Scope s = span.makeCurrent()) {
                        super.onMessage(message);
                    }
                }

                @Override
                public void onHalfClose() {
                    try (Scope s = span.makeCurrent()) {
                        super.onHalfClose();
                    }
                }

                @Override
                public void onComplete() {
                    span.end();
                    super.onComplete();
                }

                @Override
                public void onCancel() {
                    span.end();
                    super.onCancel();
                }
            };
        } catch (RuntimeException | Error e) {
            span.recordException(e);
            span.end();
            throw e;
        }
    }
}
