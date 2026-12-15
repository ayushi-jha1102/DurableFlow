package io.durableflow.server.tracing;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Configures OpenTelemetry {@link OpenTelemetrySdk} with W3C trace context propagation
 * and optional OTLP gRPC span export via {@code DURABLEFLOW_OTEL_ENDPOINT}.
 */
@Configuration
public class TracingConfig {

    private static final Logger log = LoggerFactory.getLogger(TracingConfig.class);

    @Bean
    public OpenTelemetry openTelemetry(
            @Value("${durableflow.tracing.enabled:true}") boolean enabled,
            @Value("${durableflow.tracing.otlp-endpoint:}") String otlpEndpoint,
            @Value("${spring.application.name:durableflow-server}") String serviceName
    ) {
        if (!enabled) {
            return OpenTelemetry.noop();
        }
        Resource resource = Resource.getDefault().merge(Resource.create(
                Attributes.of(AttributeKey.stringKey("service.name"), serviceName)));
        SdkTracerProviderBuilder providerBuilder = SdkTracerProvider.builder().setResource(resource);
        if (otlpEndpoint != null && !otlpEndpoint.isBlank()) {
            OtlpGrpcSpanExporter exporter = OtlpGrpcSpanExporter.builder()
                    .setEndpoint(otlpEndpoint.trim())
                    .setTimeout(Duration.ofSeconds(5))
                    .build();
            providerBuilder.addSpanProcessor(BatchSpanProcessor.builder(exporter).build());
            log.info("OpenTelemetry OTLP exporter configured for endpoint {}", otlpEndpoint.trim());
        }
        OpenTelemetrySdk sdk = OpenTelemetrySdk.builder()
                .setTracerProvider(providerBuilder.build())
                .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                .build();
        try {
            GlobalOpenTelemetry.set(sdk);
        } catch (IllegalStateException e) {
            log.debug("GlobalOpenTelemetry already initialized; reusing existing instance");
        }
        return sdk;
    }
}
