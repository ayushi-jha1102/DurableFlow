package io.durableflow.server;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Set;

/**
 * Externalized configuration properties for {@link DurableFlowServerApplication}.
 *
 * @param grpc                    gRPC server settings
 * @param registeredActivityTypes set of allowed activity types when validating definitions
 */
@ConfigurationProperties(prefix = "durableflow")
public record DurableFlowProperties(
        GrpcProperties grpc,
        Set<String> registeredActivityTypes
) {
    public DurableFlowProperties {
        grpc = grpc == null ? new GrpcProperties(9090, 10_000L, 200L) : grpc;
        registeredActivityTypes = registeredActivityTypes == null ? Set.of() : Set.copyOf(registeredActivityTypes);
    }

    /**
     * gRPC server configuration.
     *
     * @param port           gRPC listen port (0 for ephemeral port in tests)
     * @param pollTimeoutMs  maximum long-poll duration in milliseconds
     * @param pollIntervalMs interval between DB poll checks during long-polling
     */
    public record GrpcProperties(int port, long pollTimeoutMs, long pollIntervalMs) {
    }
}
