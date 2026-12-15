package io.durableflow.worker;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.durableflow.proto.worker.v1.CompleteTaskRequest;
import io.durableflow.proto.worker.v1.FailTaskRequest;
import io.durableflow.proto.worker.v1.HeartbeatRequest;
import io.durableflow.proto.worker.v1.PollRequest;
import io.durableflow.proto.worker.v1.Task;
import io.durableflow.proto.worker.v1.WorkerServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Polls the DurableFlow server over gRPC, dispatches tasks to registered {@link ActivityHandler}s,
 * and reports completion or failure back to the server.
 */
public final class WorkerRunner implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(WorkerRunner.class);
    private static final String TRACEPARENT_HEADER = "traceparent";
    private static final Metadata.Key<String> TRACEPARENT_METADATA_KEY =
            Metadata.Key.of(TRACEPARENT_HEADER, Metadata.ASCII_STRING_MARSHALLER);
    private static final TextMapGetter<Map<String, String>> MAP_GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(Map<String, String> carrier) {
            return carrier != null ? carrier.keySet() : List.of();
        }

        @Override
        public String get(Map<String, String> carrier, String key) {
            return carrier != null ? carrier.get(key) : null;
        }
    };
    private static final TextMapSetter<Map<String, String>> MAP_SETTER = (carrier, key, value) -> {
        if (carrier != null && key != null && value != null) {
            carrier.put(key, value);
        }
    };

    private final String workerId;
    private final String namespace;
    private final ActivityRegistry registry;
    private final int concurrency;
    private final long heartbeatIntervalMs;
    private final ManagedChannel channel;
    private final WorkerServiceGrpc.WorkerServiceBlockingStub stub;
    private final ObjectMapper objectMapper;
    private final Tracer tracer;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final List<Thread> pollerThreads = new ArrayList<>();
    private ExecutorService executor;
    private ScheduledExecutorService heartbeatExecutor;

    private WorkerRunner(Builder builder) {
        this.workerId = builder.workerId;
        this.namespace = builder.namespace;
        this.registry = Objects.requireNonNull(builder.registry, "registry must not be null");
        this.concurrency = builder.concurrency;
        this.heartbeatIntervalMs = builder.heartbeatIntervalMs;
        this.objectMapper = builder.objectMapper != null ? builder.objectMapper : createDefaultMapper();
        OpenTelemetry otel = builder.openTelemetry != null ? builder.openTelemetry : GlobalOpenTelemetry.get();
        this.tracer = otel.getTracer("io.durableflow.worker");
        this.channel = ManagedChannelBuilder.forAddress(builder.host, builder.port)
                .usePlaintext()
                .build();
        WorkerServiceGrpc.WorkerServiceBlockingStub baseStub = WorkerServiceGrpc.newBlockingStub(channel);
        if (builder.apiKey != null && !builder.apiKey.isBlank()) {
            Metadata headers = new Metadata();
            Metadata.Key<String> authKey = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
            headers.put(authKey, "Bearer " + builder.apiKey.trim());
            this.stub = baseStub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
        } else {
            this.stub = baseStub;
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Starts polling threads for all activity types registered in {@link ActivityRegistry}.
     */
    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        List<String> activityTypes = registry.registeredTypes();
        if (activityTypes.isEmpty()) {
            running.set(false);
            throw new IllegalStateException("Cannot start WorkerRunner with no registered activity types");
        }

        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "durableflow-heartbeat-" + workerId);
            t.setDaemon(true);
            return t;
        });
        for (int i = 0; i < concurrency; i++) {
            int idx = i;
            Thread t = Thread.ofVirtual()
                    .name("durableflow-poller-" + workerId + "-" + idx)
                    .start(() -> pollLoop(activityTypes));
            pollerThreads.add(t);
        }
        log.info("WorkerRunner '{}' started with {} polling thread(s) for types {}",
                workerId, concurrency, activityTypes);
    }

    private void pollLoop(List<String> activityTypes) {
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                Task task = stub.pollTask(PollRequest.newBuilder()
                        .setNamespace(namespace)
                        .setWorkerId(workerId)
                        .addAllActivityTypes(activityTypes)
                        .putAllActivityDescriptions(registry.registeredDescriptions())
                        .build());

                if (task.getTaskId().isEmpty()) {
                    continue;
                }
                executeTask(task);
            } catch (StatusRuntimeException e) {
                if (!running.get()) {
                    break;
                }
                log.warn("gRPC poll error on worker '{}': {}", workerId, e.getStatus());
                sleepQuietly(500);
            } catch (Exception e) {
                if (!running.get()) {
                    break;
                }
                log.error("Unexpected error in worker '{}' poll loop", workerId, e);
                sleepQuietly(500);
            }
        }
    }

    private void executeTask(Task task) {
        String taskId = task.getTaskId();
        String activityType = task.getActivityType();
        ActivityHandler handler = registry.find(activityType).orElse(null);
        if (handler == null) {
            reportFailure(taskId, "No handler registered for activity type: " + activityType, false);
            return;
        }

        ScheduledFuture<?> heartbeatFuture = null;
        if (heartbeatExecutor != null && heartbeatIntervalMs > 0) {
            heartbeatFuture = heartbeatExecutor.scheduleAtFixedRate(
                    () -> sendHeartbeat(taskId),
                    heartbeatIntervalMs,
                    heartbeatIntervalMs,
                    TimeUnit.MILLISECONDS
            );
        }

        Context parentContext = extractTraceContext(task.getTraceparent());
        Span span = tracer.spanBuilder("durableflow.activity.execute")
                .setParent(parentContext)
                .setSpanKind(SpanKind.CONSUMER)
                .setAttribute("durableflow.execution.id", task.getExecutionId())
                .setAttribute("durableflow.activity.id", task.getActivityId())
                .setAttribute("durableflow.activity.type", activityType)
                .setAttribute("durableflow.attempt", task.getAttempt())
                .startSpan();

        try (Scope ignored = span.makeCurrent()) {
            JsonNode inputNode = parseInput(task.getInput());
            ActivityContext ctx = new ActivityContext(
                    UUID.fromString(task.getExecutionId()),
                    task.getActivityId(),
                    task.getAttempt(),
                    inputNode,
                    objectMapper
            );
            Object result = handler.execute(ctx);
            String resultJson = serializeResult(result);
            stubWithTrace(Context.current()).completeTask(CompleteTaskRequest.newBuilder()
                    .setTaskId(taskId)
                    .setResult(resultJson)
                    .build());
        } catch (NonRetryableException e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, e.getMessage() != null ? e.getMessage() : "NonRetryableException");
            log.warn("Non-retryable failure for task {} ({}): {}", taskId, activityType, e.getMessage());
            reportFailure(taskId, e.getMessage(), false);
        } catch (Exception e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            log.warn("Retryable failure for task {} ({}): {}", taskId, activityType, e.getMessage());
            reportFailure(taskId, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(), true);
        } finally {
            span.end();
            if (heartbeatFuture != null) {
                heartbeatFuture.cancel(false);
            }
        }
    }

    static Context extractTraceContext(String traceparent) {
        if (traceparent == null || traceparent.isBlank()) {
            return Context.current();
        }
        return W3CTraceContextPropagator.getInstance().extract(
                Context.root(), Map.of(TRACEPARENT_HEADER, traceparent.trim()), MAP_GETTER);
    }

    static String injectTraceContext(Context context) {
        Map<String, String> carrier = new HashMap<>(2);
        W3CTraceContextPropagator.getInstance().inject(
                context != null ? context : Context.current(), carrier, MAP_SETTER);
        return carrier.getOrDefault(TRACEPARENT_HEADER, "");
    }

    private WorkerServiceGrpc.WorkerServiceBlockingStub stubWithTrace(Context context) {
        String traceparent = injectTraceContext(context);
        if (traceparent.isBlank()) {
            return stub;
        }
        Metadata headers = new Metadata();
        headers.put(TRACEPARENT_METADATA_KEY, traceparent);
        return stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }

    private void sendHeartbeat(String taskId) {
        if (!running.get()) {
            return;
        }
        try {
            stub.heartbeat(HeartbeatRequest.newBuilder().setTaskId(taskId).build());
        } catch (Exception e) {
            log.debug("Heartbeat failed for task {}: {}", taskId, e.getMessage());
        }
    }

    private void reportFailure(String taskId, String error, boolean retryable) {
        try {
            stubWithTrace(Context.current()).failTask(FailTaskRequest.newBuilder()
                    .setTaskId(taskId)
                    .setError(error != null ? error : "unknown error")
                    .setRetryable(retryable)
                    .build());
        } catch (Exception ex) {
            log.error("Failed to report failure for task {}", taskId, ex);
        }
    }

    private JsonNode parseInput(String raw) {
        if (raw == null || raw.isBlank()) {
            return NullNode.getInstance();
        }
        try {
            return objectMapper.readTree(raw);
        } catch (JsonProcessingException e) {
            throw new NonRetryableException("Malformed JSON task input", e);
        }
    }

    private String serializeResult(Object result) throws JsonProcessingException {
        if (result == null) {
            return "null";
        }
        if (result instanceof JsonNode node) {
            return objectMapper.writeValueAsString(node);
        }
        return objectMapper.writeValueAsString(result);
    }

    /**
     * Gracefully stops polling, waits for active poller threads, and shuts down the gRPC channel.
     */
    @Override
    public synchronized void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        log.info("Shutting down WorkerRunner '{}'...", workerId);
        channel.shutdown();
        for (Thread t : pollerThreads) {
            t.interrupt();
        }
        for (Thread t : pollerThreads) {
            try {
                t.join(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        pollerThreads.clear();
        if (executor != null) {
            executor.shutdown();
        }
        if (heartbeatExecutor != null) {
            heartbeatExecutor.shutdownNow();
        }
        try {
            if (!channel.awaitTermination(3, TimeUnit.SECONDS)) {
                channel.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            channel.shutdownNow();
        }
    }

    /**
     * Blocks the calling thread until {@link #close()} is invoked or the JVM shuts down.
     */
    public void awaitTermination() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            close();
            latch.countDown();
        }));
        latch.await();
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static ObjectMapper createDefaultMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return mapper;
    }

    /** Fluent builder for {@link WorkerRunner}. */
    public static final class Builder {
        private String host = "localhost";
        private int port = 9090;
        private String workerId = "worker-" + UUID.randomUUID().toString().substring(0, 8);
        private String namespace = "default";
        private String apiKey;
        private int concurrency = 4;
        private long heartbeatIntervalMs = 10_000L;
        private ActivityRegistry registry;
        private ObjectMapper objectMapper;
        private OpenTelemetry openTelemetry;

        public Builder host(String host) {
            this.host = host;
            return this;
        }

        public Builder port(int port) {
            this.port = port;
            return this;
        }

        public Builder workerId(String workerId) {
            this.workerId = workerId;
            return this;
        }

        public Builder namespace(String namespace) {
            this.namespace = namespace;
            return this;
        }

        public Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        public Builder concurrency(int concurrency) {
            if (concurrency < 1) {
                throw new IllegalArgumentException("concurrency must be >= 1");
            }
            this.concurrency = concurrency;
            return this;
        }

        public Builder heartbeatIntervalMs(long heartbeatIntervalMs) {
            if (heartbeatIntervalMs < 0) {
                throw new IllegalArgumentException("heartbeatIntervalMs must be >= 0");
            }
            this.heartbeatIntervalMs = heartbeatIntervalMs;
            return this;
        }

        public Builder registry(ActivityRegistry registry) {
            this.registry = registry;
            return this;
        }

        public Builder objectMapper(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
            return this;
        }

        public Builder openTelemetry(OpenTelemetry openTelemetry) {
            this.openTelemetry = openTelemetry;
            return this;
        }

        public WorkerRunner build() {
            return new WorkerRunner(this);
        }
    }
}
