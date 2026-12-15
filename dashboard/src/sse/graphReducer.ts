import type { ActivityStatus, ExecutionGraph, ExecutionStatus, StoredEvent } from '../api/types';

export interface GraphLiveState {
  graph: ExecutionGraph;
  lastSequence: number;
}

/**
 * Pure reducer that patches an {@link ExecutionGraph} from incoming {@link StoredEvent}s.
 * Ignores duplicate or out-of-order events whose sequenceNumber <= lastSequence.
 */
export function applyEventToGraph(state: GraphLiveState, event: StoredEvent): GraphLiveState {
  if (event.sequenceNumber <= state.lastSequence) {
    return state;
  }

  let nextStatus: ExecutionStatus = state.graph.executionStatus;
  const payload = event.payload;
  const activityId = typeof payload.activityId === 'string' ? payload.activityId : null;

  const nodes = state.graph.nodes.map((node) => {
    if (activityId && node.id !== activityId) {
      return node;
    }
    if (!activityId) {
      return node;
    }

    switch (event.type) {
      case 'ActivityScheduled': {
        const attempt = typeof payload.attempt === 'number' ? payload.attempt : node.attempts + 1;
        return { ...node, status: 'SCHEDULED' as ActivityStatus, attempts: attempt };
      }
      case 'ActivityStarted': {
        const attempt = typeof payload.attempt === 'number' ? payload.attempt : node.attempts;
        return {
          ...node,
          status: 'RUNNING' as ActivityStatus,
          attempts: attempt,
          startedAt: node.startedAt ?? event.timestamp,
        };
      }
      case 'ActivityCompleted':
      case 'SignalConsumed':
      case 'ChildWorkflowCompleted': {
        const startMs = node.startedAt ? Date.parse(node.startedAt) : null;
        const endMs = Date.parse(event.timestamp);
        const durationMs =
          startMs !== null && !Number.isNaN(startMs) && !Number.isNaN(endMs)
            ? Math.max(0, endMs - startMs)
            : node.durationMs;
        return {
          ...node,
          status: 'COMPLETED' as ActivityStatus,
          completedAt: event.timestamp,
          durationMs,
        };
      }
      case 'ActivityFailed':
      case 'ActivityTimedOut':
      case 'ChildWorkflowFailed': {
        const err =
          typeof payload.error === 'string'
            ? payload.error
            : typeof payload.reason === 'string'
              ? payload.reason
              : node.lastError;
        return { ...node, status: 'FAILED' as ActivityStatus, lastError: err };
      }
      case 'ActivitySkipped':
        return { ...node, status: 'SKIPPED' as ActivityStatus, completedAt: event.timestamp };
      case 'TimerScheduled':
        return {
          ...node,
          status: (node.kind === 'SIGNAL' ? 'WAITING_SIGNAL' : 'WAITING_TIMER') as ActivityStatus,
          startedAt: node.startedAt ?? event.timestamp,
        };
      case 'TimerFired':
        return node.kind === 'SIGNAL'
          ? { ...node, status: 'FAILED' as ActivityStatus, lastError: 'Signal timed out' }
          : { ...node, status: 'COMPLETED' as ActivityStatus, completedAt: event.timestamp };
      case 'ChildWorkflowStarted':
        return { ...node, status: 'WAITING_CHILD' as ActivityStatus };
      default:
        return node;
    }
  });

  if (event.type === 'WorkflowCompleted') {
    nextStatus = 'COMPLETED';
  } else if (event.type === 'WorkflowFailed') {
    nextStatus = 'FAILED';
  } else if (event.type === 'WorkflowCancelled') {
    nextStatus = 'CANCELLED';
  }

  return {
    lastSequence: event.sequenceNumber,
    graph: {
      ...state.graph,
      executionStatus: nextStatus,
      nodes,
    },
  };
}
