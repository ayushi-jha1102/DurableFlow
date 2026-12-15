package io.durableflow.server.security;

import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * gRPC {@link ServerInterceptor} that validates worker API keys sent via {@code authorization: Bearer <key>}
 * metadata and binds the key's namespace into the gRPC {@link Context}.
 */
@Component
public class WorkerApiKeyInterceptor implements ServerInterceptor {

    public static final Metadata.Key<String> AUTHORIZATION_METADATA_KEY =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    public static final Context.Key<String> NAMESPACE_CONTEXT_KEY =
            Context.key("durableflow-namespace");

    private final SecurityRepository securityRepository;

    public WorkerApiKeyInterceptor(SecurityRepository securityRepository) {
        this.securityRepository = securityRepository;
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call,
            Metadata headers,
            ServerCallHandler<ReqT, RespT> next
    ) {
        String authHeader = headers.get(AUTHORIZATION_METADATA_KEY);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            call.close(Status.UNAUTHENTICATED.withDescription("Missing Bearer worker API key"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }

        String rawKey = authHeader.substring("Bearer ".length()).trim();
        Optional<String> namespace = securityRepository.validateApiKey(rawKey);
        if (namespace.isEmpty()) {
            call.close(Status.UNAUTHENTICATED.withDescription("Invalid or revoked worker API key"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }

        Context ctx = Context.current().withValue(NAMESPACE_CONTEXT_KEY, namespace.get());
        return Contexts.interceptCall(ctx, call, headers, next);
    }
}
