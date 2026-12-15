package io.durableflow.server;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Set;

/**
 * Externalized configuration properties for {@link DurableFlowServerApplication}.
 */
@ConfigurationProperties(prefix = "durableflow")
public record DurableFlowProperties(
        GrpcProperties grpc,
        Set<String> registeredActivityTypes,
        SecurityProperties security,
        CorsProperties cors,
        PrometheusProperties prometheus
) {
    public DurableFlowProperties {
        grpc = grpc == null ? new GrpcProperties(9090, 10_000L, 200L) : grpc;
        registeredActivityTypes = registeredActivityTypes == null ? Set.of() : Set.copyOf(registeredActivityTypes);
        security = security == null ? new SecurityProperties("", 3600L, "", "") : security;
        cors = cors == null ? new CorsProperties(List.of("http://localhost:5173", "http://localhost:3000")) : cors;
        prometheus = prometheus == null ? new PrometheusProperties("") : prometheus;
    }

    public record GrpcProperties(int port, long pollTimeoutMs, long pollIntervalMs) {
    }

    public record SecurityProperties(String jwtSecret, long jwtTtlSeconds, String adminUser, String adminPassword) {
        public SecurityProperties {
            if (jwtTtlSeconds <= 0) {
                jwtTtlSeconds = 3600L;
            }
        }
    }

    public record CorsProperties(List<String> allowedOrigins) {
        public CorsProperties {
            allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
        }
    }

    public record PrometheusProperties(String url) {
    }
}
