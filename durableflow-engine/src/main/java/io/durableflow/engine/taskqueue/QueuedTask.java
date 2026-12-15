package io.durableflow.engine.taskqueue;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * Representation of a task row in the PostgreSQL {@code tasks} table.
 *
 * @param id           unique task identifier
 * @param executionId  parent workflow execution identifier
 * @param activityId   activity id within the workflow definition
 * @param activityType activity type routed to workers
 * @param attempt      1-based attempt number
 * @param status       current task status
 * @param input        JSON input payload for the activity
 * @param scheduledAt  timestamp when the task was enqueued
 * @param startedAt    timestamp when a worker claimed the task (nullable)
 * @param workerId     id of the worker that claimed the task (nullable)
 */
public record QueuedTask(
        UUID id,
        UUID executionId,
        String activityId,
        String activityType,
        int attempt,
        TaskStatus status,
        JsonNode input,
        Instant scheduledAt,
        Instant startedAt,
        String workerId
) {
}
