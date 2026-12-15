import { applyEventToGraph, type GraphLiveState } from '../sse/graphReducer';
import type { StoredEvent } from '../api/types';

describe('applyEventToGraph SSE reducer', () => {
  const baseState: GraphLiveState = {
    lastSequence: 1,
    graph: {
      definitionName: 'order-fulfilment',
      definitionVersion: 1,
      executionStatus: 'RUNNING',
      nodes: [
        {
          id: 'reserve',
          type: 'reserve-stock',
          kind: 'ACTIVITY',
          status: 'NOT_SCHEDULED',
          attempts: 0,
          startedAt: null,
          completedAt: null,
          durationMs: null,
          lastError: null,
        },
        {
          id: 'charge',
          type: 'charge-payment',
          kind: 'ACTIVITY',
          status: 'NOT_SCHEDULED',
          attempts: 0,
          startedAt: null,
          completedAt: null,
          durationMs: null,
          lastError: null,
        },
      ],
      edges: [{ from: 'reserve', to: 'charge' }],
    },
  };

  it('patches node and execution states in sequence and ignores duplicates/out-of-order', () => {
    const events: StoredEvent[] = [
      {
        executionId: 'e1',
        sequenceNumber: 2,
        timestamp: '2026-12-15T10:00:00Z',
        type: 'ActivityScheduled',
        payload: { activityId: 'reserve', attempt: 1 },
      },
      // Duplicate seq 2 -> ignored
      {
        executionId: 'e1',
        sequenceNumber: 2,
        timestamp: '2026-12-15T10:00:00Z',
        type: 'ActivityFailed',
        payload: { activityId: 'reserve', error: 'should-ignore' },
      },
      {
        executionId: 'e1',
        sequenceNumber: 3,
        timestamp: '2026-12-15T10:00:01Z',
        type: 'ActivityStarted',
        payload: { activityId: 'reserve', attempt: 1 },
      },
      {
        executionId: 'e1',
        sequenceNumber: 4,
        timestamp: '2026-12-15T10:00:02Z',
        type: 'ActivityCompleted',
        payload: { activityId: 'reserve', attempt: 1 },
      },
      {
        executionId: 'e1',
        sequenceNumber: 5,
        timestamp: '2026-12-15T10:00:03Z',
        type: 'ActivitySkipped',
        payload: { activityId: 'charge' },
      },
      {
        executionId: 'e1',
        sequenceNumber: 6,
        timestamp: '2026-12-15T10:00:04Z',
        type: 'WorkflowCompleted',
        payload: {},
      },
      // Out-of-order seq 4 -> ignored
      {
        executionId: 'e1',
        sequenceNumber: 4,
        timestamp: '2026-12-15T10:00:02Z',
        type: 'WorkflowFailed',
        payload: { reason: 'should-ignore' },
      },
    ];

    const finalState = events.reduce(applyEventToGraph, baseState);

    expect(finalState.lastSequence).toBe(6);
    expect(finalState.graph.executionStatus).toBe('COMPLETED');
    expect(finalState.graph.nodes[0].status).toBe('COMPLETED');
    expect(finalState.graph.nodes[0].durationMs).toBe(1000);
    expect(finalState.graph.nodes[1].status).toBe('SKIPPED');
  });
});
