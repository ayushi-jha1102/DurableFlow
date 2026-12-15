package io.durableflow.chaos.fault;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Shared environment context passed to {@link FaultInjector} implementations.
 */
public record FaultContext(
        boolean dryRun,
        String orchestratorMode,
        String workerContainer,
        String serverContainer,
        String postgresContainer,
        String redisContainer,
        String toxiproxyUrl,
        String toxiproxyDbProxy,
        String toxiproxyGrpcProxy,
        long faultDurationMs,
        HttpClient httpClient
) {
    public static FaultContext defaults(boolean dryRun) {
        return new FaultContext(
                dryRun,
                "docker",
                "durableflow-chaos-worker",
                "durableflow-server",
                "durableflow-postgres",
                "durableflow-redis",
                "http://localhost:8474",
                "postgres",
                "grpc",
                2_000L,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
        );
    }
}
