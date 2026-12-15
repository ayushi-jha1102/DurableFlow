package io.durableflow.engine.orchestrator;

import io.durableflow.engine.decider.ActivityStatus;
import io.durableflow.engine.decider.ExecutionStatus;

import java.time.Instant;
import java.util.List;

/**
 * DAG graph projection of a workflow execution, built from its {@code WorkflowDefinition}
 * and replayed {@code HistoryEvent}s.
 */
public record ExecutionGraph(
        String definitionName,
        int definitionVersion,
        ExecutionStatus executionStatus,
        List<GraphNode> nodes,
        List<GraphEdge> edges
) {
    /**
     * Activity node within {@link ExecutionGraph}.
     */
    public record GraphNode(
            String id,
            String type,
            String kind,
            ActivityStatus status,
            int attempts,
            Instant startedAt,
            Instant completedAt,
            Long durationMs,
            String lastError
    ) {
    }

    /**
     * Directed dependency edge from {@code from} to {@code to}.
     */
    public record GraphEdge(String from, String to) {
    }
}
