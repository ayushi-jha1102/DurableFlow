package io.durableflow.server.grpc;

import io.durableflow.server.DurableFlowProperties;
import io.durableflow.server.security.WorkerApiKeyInterceptor;
import io.durableflow.server.tracing.GrpcTracingInterceptor;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerInterceptors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Manages the embedded gRPC {@link Server} lifecycle alongside the Spring Boot application context.
 */
@Component
public class GrpcServerLifecycle implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GrpcServerLifecycle.class);

    private final GrpcWorkerService workerService;
    private final WorkerApiKeyInterceptor apiKeyInterceptor;
    private final GrpcTracingInterceptor tracingInterceptor;
    private final int configuredPort;
    private Server server;
    private volatile boolean running;

    public GrpcServerLifecycle(
            GrpcWorkerService workerService,
            WorkerApiKeyInterceptor apiKeyInterceptor,
            GrpcTracingInterceptor tracingInterceptor,
            DurableFlowProperties properties
    ) {
        this.workerService = workerService;
        this.apiKeyInterceptor = apiKeyInterceptor;
        this.tracingInterceptor = tracingInterceptor;
        this.configuredPort = properties.grpc().port();
    }

    @Override
    public void start() {
        try {
            server = ServerBuilder.forPort(configuredPort)
                    .addService(ServerInterceptors.intercept(workerService, tracingInterceptor, apiKeyInterceptor))
                    .build()
                    .start();
            running = true;
            log.info("DurableFlow gRPC server listening on port {}", server.getPort());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to start gRPC server on port " + configuredPort, e);
        }
    }

    @Override
    public void stop() {
        if (server != null) {
            log.info("Shutting down DurableFlow gRPC server...");
            server.shutdown();
            try {
                if (!server.awaitTermination(5, TimeUnit.SECONDS)) {
                    server.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                server.shutdownNow();
            }
        }
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /**
     * Returns the actual bound gRPC port (useful when configured with port {@code 0} in tests).
     *
     * @return bound port, or -1 if not started
     */
    public int getPort() {
        return server != null ? server.getPort() : -1;
    }
}
