package io.durableflow.server.grpc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import io.durableflow.engine.orchestrator.NotFoundException;
import io.durableflow.engine.orchestrator.OrchestrationService;
import io.durableflow.engine.taskqueue.QueuedTask;
import io.durableflow.engine.taskqueue.TaskQueue;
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
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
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
    private final ObjectMapper objectMapper;
    private final long pollTimeoutMs;
    private final long pollIntervalMs;

    public GrpcWorkerService(
            TaskQueue taskQueue,
            OrchestrationService orchestrationService,
            ObjectMapper objectMapper,
            DurableFlowProperties properties
    ) {
        this.taskQueue = Objects.requireNonNull(taskQueue);
        this.orchestrationService = Objects.requireNonNull(orchestrationService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.pollTimeoutMs = properties.grpc().pollTimeoutMs();
        this.pollIntervalMs = Math.max(50L, properties.grpc().pollIntervalMs());
    }

    @Override
    public void pollTask(PollRequest request, StreamObserver<Task> responseObserver) {
        String namespace = request.getNamespace().isBlank() ? "default" : request.getNamespace();
        String workerId = request.getWorkerId();
        List<String> activityTypes = request.getActivityTypesList();
        if (workerId.isBlank() || activityTypes.isEmpty()) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("worker_id and at least one activity_type are required")
                    .asRuntimeException());
            return;
        }

        long deadlineNanos = System.nanoTime() + pollTimeoutMs * 1_000_000L;
        try {
            while (!Context.current().isCancelled()) {
                Optional<QueuedTask> claimed = taskQueue.poll(
                        namespace, activityTypes, workerId, TaskQueue.DEFAULT_LEASE_DURATION);
                if (claimed.isPresent()) {
                    QueuedTask task = claimed.get();
                    orchestrationService.onActivityStarted(
                            task.executionId(), task.activityId(), task.attempt(), workerId);
                    responseObserver.onNext(toProto(task));
                    responseObserver.onCompleted();
                    return;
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
            JsonNode result = parseJson(request.getResult());
            orchestrationService.onActivityCompleted(taskId, result);
            responseObserver.onNext(CompleteTaskResponse.getDefaultInstance());
            responseObserver.onCompleted();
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
            orchestrationService.onActivityFailed(taskId, request.getError(), request.getRetryable());
            responseObserver.onNext(FailTaskResponse.getDefaultInstance());
            responseObserver.onCompleted();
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
            boolean extended = taskQueue.heartbeat(taskId, TaskQueue.DEFAULT_LEASE_DURATION);
            if (!extended) {
                responseObserver.onError(Status.NOT_FOUND
                        .withDescription("Running task not found for heartbeat: " + taskId)
                        .asRuntimeException());
                return;
            }
            responseObserver.onNext(HeartbeatResponse.getDefaultInstance());
            responseObserver.onCompleted();
        } catch (IllegalArgumentException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            log.error("Error processing heartbeat for task {}", request.getTaskId(), e);
            responseObserver.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    private Task toProto(QueuedTask task) {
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
