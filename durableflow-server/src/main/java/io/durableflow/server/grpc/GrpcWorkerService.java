package io.durableflow.server.grpc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import io.durableflow.engine.orchestrator.NotFoundException;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.taskqueue.QueuedTask;
import io.durableflow.engine.taskqueue.TaskQueue;
import io.durableflow.engine.tracing.DurableFlowTracing;
import io.durableflow.proto.worker.v1.CompleteTaskRequest;
import io.durableflow.proto.worker.v1.CompleteTaskResponse;
import io.durableflow.proto.worker.v1.FailTaskRequest;
import io.durableflow.proto.worker.v1.FailTaskResponse;
import io.durableflow.proto.worker.v1.HeartbeatRequest;
import io.durableflow.proto.worker.v1.HeartbeatResponse;
import io.durableflow.proto.worker.v1.PollRequest;
import io.durableflow.proto.worker.v1.Task;
import io.durableflow.proto.worker.v1.WorkerServiceGrpc;
import io.durableflow.server.DurableFlowProperties;
import io.durableflow.server.rest.ActivityTypeRepository;
import io.durableflow.server.security.WorkerApiKeyInterceptor;
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * gRPC implementation of {@link WorkerServiceGrpc.WorkerServiceImplBase} backed by
 * {@link TaskQueue} and {@link OrchestrationService}.
 */
@Component
public class GrpcWorkerService extends WorkerServiceGrpc.WorkerServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(GrpcWorkerService.class);

    private final TaskQueue taskQueue;
    private final OrchestrationService orchestrationService;
    private final ActivityTypeRepository activityTypeRepository;
    private final ObjectMapper objectMapper;
    private final long pollTimeoutMs;
    private final long pollIntervalMs;

    public GrpcWorkerService(
            TaskQueue taskQueue,
            OrchestrationService orchestrationService,
            ActivityTypeRepository activityTypeRepository,
            ObjectMapper objectMapper,
            DurableFlowProperties properties
    ) {
        this.taskQueue = Objects.requireNonNull(taskQueue);
        this.orchestrationService = Objects.requireNonNull(orchestrationService);
        this.activityTypeRepository = Objects.requireNonNull(activityTypeRepository);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.pollTimeoutMs = properties.grpc().pollTimeoutMs();
        this.pollIntervalMs = Math.max(50L, properties.grpc().pollIntervalMs());
    }

    @Override
    public void pollTask(PollRequest request, StreamObserver<Task> responseObserver) {
        String keyNamespace = WorkerApiKeyInterceptor.NAMESPACE_CONTEXT_KEY.get();
        String requestedNs = request.getNamespace();
        if (keyNamespace != null && !requestedNs.isBlank() && !requestedNs.equals(keyNamespace)) {
            responseObserver.onError(Status.PERMISSION_DENIED
                    .withDescription("API key for namespace '" + keyNamespace
                            + "' cannot poll namespace '" + requestedNs + "'")
                    .asRuntimeException());
            return;
        }
        String namespace = keyNamespace != null ? keyNamespace
                : (requestedNs.isBlank() ? "default" : requestedNs);
        String workerId = request.getWorkerId();
        List<String> activityTypes = request.getActivityTypesList();
        if (workerId.isBlank() || activityTypes.isEmpty()) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("worker_id and at least one activity_type are required")
                    .asRuntimeException());
            return;
        }

        if (!request.getActivityDescriptionsMap().isEmpty()) {
            activityTypeRepository.upsertAll(namespace, activityTypes, request.getActivityDescriptionsMap());
        }

        long deadlineNanos = System.nanoTime() + pollTimeoutMs * 1_000_000L;
        try {
            while (!Context.current().isCancelled()) {
                Optional<QueuedTask> claimed = taskQueue.poll(
                        namespace, activityTypes, workerId, TaskQueue.DEFAULT_LEASE_DURATION);
                if (claimed.isPresent()) {
                    QueuedTask task = claimed.get();
                    Span dispatchSpan = DurableFlowTracing.tracer("io.durableflow.server.grpc")
                            .spanBuilder("durableflow.task.dispatch")
                            .setSpanKind(SpanKind.PRODUCER)
                            .setAttribute("durableflow.execution.id", task.executionId().toString())
                            .setAttribute("durableflow.activity.id", task.activityId())
                            .setAttribute("durableflow.activity.type", task.activityType())
                            .setAttribute("durableflow.worker.id", workerId)
                            .startSpan();
                    try (Scope ignored = dispatchSpan.makeCurrent()) {
                        String traceparent = DurableFlowTracing.injectTraceparent(
                                io.opentelemetry.context.Context.current());
                        orchestrationService.onActivityStarted(
                                task.executionId(), task.activityId(), task.attempt(), workerId);
                        responseObserver.onNext(toProto(task, traceparent));
                        responseObserver.onCompleted();
                        return;
                    } finally {
                        dispatchSpan.end();
                    }
                }
                if (System.nanoTime() >= deadlineNanos) {
                    break;
                }
                Thread.sleep(pollIntervalMs);
            }
            responseObserver.onNext(Task.getDefaultInstance());
            responseObserver.onCompleted();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            responseObserver.onNext(Task.getDefaultInstance());
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("Error polling task for worker {}", workerId, e);
            responseObserver.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void completeTask(CompleteTaskRequest request, StreamObserver<CompleteTaskResponse> responseObserver) {
        try {
            UUID taskId = UUID.fromString(request.getTaskId());
            verifyTaskNamespace(taskId);
            JsonNode result = parseJson(request.getResult());
            orchestrationService.onActivityCompleted(taskId, result);
            responseObserver.onNext(CompleteTaskResponse.getDefaultInstance());
            responseObserver.onCompleted();
        } catch (SecurityException e) {
            responseObserver.onError(Status.PERMISSION_DENIED.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (NotFoundException e) {
            responseObserver.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            log.error("Error completing task {}", request.getTaskId(), e);
            responseObserver.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void failTask(FailTaskRequest request, StreamObserver<FailTaskResponse> responseObserver) {
        try {
            UUID taskId = UUID.fromString(request.getTaskId());
            verifyTaskNamespace(taskId);
            orchestrationService.onActivityFailed(taskId, request.getError(), request.getRetryable());
            responseObserver.onNext(FailTaskResponse.getDefaultInstance());
            responseObserver.onCompleted();
        } catch (SecurityException e) {
            responseObserver.onError(Status.PERMISSION_DENIED.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (NotFoundException e) {
            responseObserver.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            log.error("Error failing task {}", request.getTaskId(), e);
            responseObserver.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void heartbeat(HeartbeatRequest request, StreamObserver<HeartbeatResponse> responseObserver) {
        try {
            UUID taskId = UUID.fromString(request.getTaskId());
            verifyTaskNamespace(taskId);
            boolean extended = taskQueue.heartbeat(taskId, TaskQueue.DEFAULT_LEASE_DURATION);
            if (!extended) {
                responseObserver.onError(Status.NOT_FOUND
                        .withDescription("Running task not found for heartbeat: " + taskId)
                        .asRuntimeException());
                return;
            }
            responseObserver.onNext(HeartbeatResponse.getDefaultInstance());
            responseObserver.onCompleted();
        } catch (SecurityException e) {
            responseObserver.onError(Status.PERMISSION_DENIED.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            log.error("Error processing heartbeat for task {}", request.getTaskId(), e);
            responseObserver.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    private void verifyTaskNamespace(UUID taskId) {
        String keyNamespace = WorkerApiKeyInterceptor.NAMESPACE_CONTEXT_KEY.get();
        if (keyNamespace == null) {
            return;
        }
        QueuedTask task = taskQueue.findById(taskId)
                .orElseThrow(() -> new NotFoundException("Task not found: " + taskId));
        if (!keyNamespace.equals(task.namespace())) {
            throw new SecurityException("API key for namespace '" + keyNamespace
                    + "' cannot access task in namespace '" + task.namespace() + "'");
        }
    }

    private Task toProto(QueuedTask task, String traceparent) {
        try {
            String inputJson = objectMapper.writeValueAsString(
                    task.input() != null ? task.input() : NullNode.getInstance());
            return Task.newBuilder()
                    .setTaskId(task.id().toString())
                    .setExecutionId(task.executionId().toString())
                    .setActivityId(task.activityId())
                    .setActivityType(task.activityType())
                    .setAttempt(task.attempt())
                    .setInput(inputJson)
                    .setTraceparent(traceparent != null ? traceparent : "")
                    .build();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize task input", e);
        }
    }

    private JsonNode parseJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return NullNode.getInstance();
        }
        try {
            return objectMapper.readTree(raw);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid JSON result payload: " + e.getMessage(), e);
        }
    }
}
