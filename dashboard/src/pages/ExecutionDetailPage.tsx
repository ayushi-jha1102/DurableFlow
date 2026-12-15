import { fetchEventSource } from '@microsoft/fetch-event-source';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useParams } from 'react-router-dom';
import { API_BASE_URL, apiFetch, getAuthToken } from '../api/client';
import type { DeadLetterTask, ExecutionGraph, StoredEvent, WorkflowExecution } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { DagViewer } from '../components/DagViewer';
import { ExecutionDetailSlot } from '../components/ExtensionSlots';
import { StatusBadge } from '../components/StatusBadge';
import { applyEventToGraph, type GraphLiveState } from '../sse/graphReducer';

export function ExecutionDetailPage() {
  const { id } = useParams<{ id: string }>();
  const { canOperate } = useAuth();
  const queryClient = useQueryClient();

  const [liveGraph, setLiveGraph] = useState<GraphLiveState | null>(null);
  const [liveEvents, setLiveEvents] = useState<StoredEvent[]>([]);
  const lastSeqRef = useRef(0);
  const [selectedNodeId, setSelectedNodeId] = useState<string | null>(null);
  const [eventTypeFilter, setEventTypeFilter] = useState('');
  const [expandedEventSeq, setExpandedEventSeq] = useState<number | null>(null);
  const [showJsonViewer, setShowJsonViewer] = useState(false);

  const [signalOpen, setSignalOpen] = useState(false);
  const [signalName, setSignalName] = useState('');
  const [signalPayload, setSignalPayload] = useState('{}');
  const [cancelOpen, setCancelOpen] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  const { data: execution } = useQuery({
    queryKey: ['execution', id],
    queryFn: () => apiFetch<WorkflowExecution>(`/v1/executions/${id}`),
    enabled: Boolean(id),
  });

  const { data: initialGraph, refetch: refetchGraph } = useQuery({
    queryKey: ['execution-graph', id],
    queryFn: () => apiFetch<ExecutionGraph>(`/v1/executions/${id}/graph`),
    enabled: Boolean(id),
  });

  const { data: initialHistory } = useQuery({
    queryKey: ['execution-history', id],
    queryFn: () => apiFetch<StoredEvent[]>(`/v1/executions/${id}/history`),
    enabled: Boolean(id),
  });

  const { data: dlqTasks } = useQuery({
    queryKey: ['dlq-for-exec', id],
    queryFn: () => apiFetch<DeadLetterTask[]>('/v1/dlq?size=100'),
    enabled: Boolean(id) && execution?.status === 'FAILED',
  });

  useEffect(() => {
    if (initialGraph) {
      const maxSeq = initialHistory?.length
        ? initialHistory[initialHistory.length - 1].sequenceNumber
        : 0;
      setLiveGraph({ graph: initialGraph, lastSequence: maxSeq });
    }
  }, [initialGraph, initialHistory]);

  useEffect(() => {
    if (initialHistory) {
      setLiveEvents(initialHistory);
      if (initialHistory.length > 0) {
        lastSeqRef.current = Math.max(
          lastSeqRef.current,
          initialHistory[initialHistory.length - 1].sequenceNumber,
        );
      }
    }
  }, [initialHistory]);

  useEffect(() => {
    const token = getAuthToken();
    if (!id || !token) return;

    const ctrl = new AbortController();

    fetchEventSource(`${API_BASE_URL}/v1/executions/${id}/stream`, {
      headers: {
        Authorization: `Bearer ${token}`,
        ...(lastSeqRef.current > 0 ? { 'Last-Event-ID': String(lastSeqRef.current) } : {}),
      },
      signal: ctrl.signal,
      onopen: async (res) => {
        if (res.ok && lastSeqRef.current > 0) {
          await refetchGraph();
        }
      },
      onmessage(msg) {
        if (msg.event !== 'history-event' || !msg.data) return;
        try {
          const event = JSON.parse(msg.data) as StoredEvent;
          lastSeqRef.current = Math.max(lastSeqRef.current, event.sequenceNumber);
          setLiveEvents((prev) =>
            prev.some((e) => e.sequenceNumber === event.sequenceNumber) ? prev : [...prev, event],
          );
          setLiveGraph((prev) => (prev ? applyEventToGraph(prev, event) : prev));
        } catch {
          // Ignore malformed event
        }
      },
    }).catch(() => {});

    return () => ctrl.abort();
  }, [id, refetchGraph]);

  const activeGraph = liveGraph?.graph ?? initialGraph;
  const selectedNode = useMemo(
    () => activeGraph?.nodes.find((n) => n.id === selectedNodeId) ?? null,
    [activeGraph, selectedNodeId],
  );

  const selectedNodeEvents = useMemo(
    () =>
      liveEvents.filter(
        (e) => !selectedNodeId || e.payload.activityId === selectedNodeId,
      ),
    [liveEvents, selectedNodeId],
  );

  const filteredEvents = useMemo(
    () =>
      liveEvents.filter(
        (e) =>
          !eventTypeFilter ||
          e.type.toLowerCase().includes(eventTypeFilter.toLowerCase()),
      ),
    [liveEvents, eventTypeFilter],
  );

  const handleSendSignal = async () => {
    if (!id || !signalName.trim()) return;
    setActionError(null);
    try {
      const parsed = signalPayload.trim() ? JSON.parse(signalPayload) : {};
      await apiFetch(`/v1/executions/${id}/signals/${encodeURIComponent(signalName.trim())}`, {
        method: 'POST',
        body: JSON.stringify(parsed),
      });
      setSignalOpen(false);
      setSignalName('');
    } catch (err) {
      setActionError(err instanceof Error ? err.message : 'Failed to send signal');
    }
  };

  const handleCancel = async () => {
    if (!id) return;
    setActionError(null);
    try {
      await apiFetch(`/v1/executions/${id}/cancel`, {
        method: 'POST',
        body: JSON.stringify({ reason: 'Cancelled via Dashboard' }),
      });
      setCancelOpen(false);
      queryClient.invalidateQueries({ queryKey: ['execution', id] });
    } catch (err) {
      setActionError(err instanceof Error ? err.message : 'Failed to cancel execution');
    }
  };

  const handleRetryFailed = async () => {
    const target = dlqTasks?.find((t) => t.executionId === id && !t.replayedAt);
    if (!target) return;
    setActionError(null);
    try {
      await apiFetch(`/v1/dlq/${target.dlqId}/replay`, { method: 'POST' });
      queryClient.invalidateQueries({ queryKey: ['execution', id] });
      refetchGraph();
    } catch (err) {
      setActionError(err instanceof Error ? err.message : 'Failed to retry failed task');
    }
  };

  if (!activeGraph || !execution) {
    return <div className="p-6 text-sm text-slate-500">Loading execution {id}...</div>;
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4 rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <h1 className="text-lg font-bold">
              {execution.definitionName} v{execution.definitionVersion}
            </h1>
            <StatusBadge status={activeGraph.executionStatus} />
          </div>
          <div className="mt-1 font-mono text-xs text-slate-500">{execution.id}</div>
          <div className="mt-1 text-xs text-slate-500">
            Started: {new Date(execution.createdAt).toLocaleString()} | Updated:{' '}
            {new Date(execution.updatedAt).toLocaleString()}
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <ExecutionDetailSlot
            executionId={execution.id}
            executionStatus={activeGraph.executionStatus}
            onSelectSequence={(seq) => {
              setExpandedEventSeq(seq);
              const match = liveEvents.find((e) => e.sequenceNumber === seq);
              const actId = match && typeof match.payload.activityId === 'string'
                ? match.payload.activityId
                : null;
              if (actId) setSelectedNodeId(actId);
              document.getElementById(`event-seq-${seq}`)?.scrollIntoView({ behavior: 'smooth', block: 'center' });
            }}
          />
          {canOperate && (
            <>
              <button
                type="button"
                onClick={() => setSignalOpen(true)}
                className="rounded-md bg-purple-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-purple-700"
              >
                Signal
              </button>
              {activeGraph.executionStatus === 'RUNNING' && (
                <button
                  type="button"
                  onClick={() => setCancelOpen(true)}
                  className="rounded-md bg-red-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-red-700"
                >
                  Cancel
                </button>
              )}
              {activeGraph.executionStatus === 'FAILED' && (
                <button
                  type="button"
                  onClick={handleRetryFailed}
                  className="rounded-md bg-amber-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-amber-700"
                >
                  Retry failed
                </button>
              )}
            </>
          )}
        </div>
      </div>

      {actionError && (
        <div role="alert" className="rounded-md border border-red-300 bg-red-50 p-3 text-xs text-red-700">
          {actionError}
        </div>
      )}

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <div className="lg:col-span-2">
          <DagViewer
            graph={activeGraph}
            highlightedNodeId={selectedNodeId}
            onSelectNode={(nodeId) => setSelectedNodeId(nodeId)}
          />
        </div>

        {/* Node Side Panel */}
        <div className="rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <h2 className="text-sm font-bold">Activity Inspector</h2>
          {!selectedNode ? (
            <p className="mt-2 text-xs text-slate-500">Click a DAG node to inspect attempts, payloads, and errors.</p>
          ) : (
            <div className="mt-3 space-y-3 text-xs">
              <div className="flex items-center justify-between">
                <span className="font-semibold text-sm">{selectedNode.id}</span>
                <StatusBadge status={selectedNode.status} />
              </div>
              <div>Type: {selectedNode.type} ({selectedNode.kind})</div>
              <div>Attempts: {selectedNode.attempts}</div>
              {selectedNode.durationMs !== null && <div>Duration: {selectedNode.durationMs} ms</div>}
              {selectedNode.lastError && (
                <div className="rounded bg-red-50 p-2 text-red-700 dark:bg-red-950/60 dark:text-red-300">
                  {selectedNode.lastError}
                </div>
              )}
              <div>
                <button
                  type="button"
                  onClick={() => setShowJsonViewer((v) => !v)}
                  className="text-sky-600 hover:underline dark:text-sky-400"
                >
                  {showJsonViewer ? 'Hide' : 'Show'} activity payloads ({selectedNodeEvents.length} events)
                </button>
                {showJsonViewer && (
                  <pre className="mt-2 max-h-48 overflow-auto rounded bg-slate-950 p-2 text-[11px] text-slate-100">
                    {JSON.stringify(selectedNodeEvents.map((e) => e.payload), null, 2)}
                  </pre>
                )}
              </div>
            </div>
          )}
        </div>
      </div>

      {/* Event History Timeline */}
      <div className="rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
          <h2 className="text-sm font-bold">Event History Timeline ({filteredEvents.length})</h2>
          <input
            type="text"
            placeholder="Filter by event type..."
            value={eventTypeFilter}
            onChange={(e) => setEventTypeFilter(e.target.value)}
            className="rounded border border-slate-300 bg-white px-2.5 py-1 text-xs dark:border-slate-700 dark:bg-slate-950"
          />
        </div>
        <div className="space-y-1.5 max-h-80 overflow-y-auto">
          {filteredEvents.map((ev) => {
            const actId = typeof ev.payload.activityId === 'string' ? ev.payload.activityId : null;
            const expanded = expandedEventSeq === ev.sequenceNumber;
            return (
              <div
                id={`event-seq-${ev.sequenceNumber}`}
                key={ev.sequenceNumber}
                onClick={() => {
                  if (actId) setSelectedNodeId(actId);
                  setExpandedEventSeq(expanded ? null : ev.sequenceNumber);
                }}
                className={`cursor-pointer rounded border p-2 text-xs hover:bg-slate-50 dark:hover:bg-slate-800/50 ${
                  expanded
                    ? 'border-sky-500 ring-1 ring-sky-500 dark:border-sky-400'
                    : 'border-slate-200 dark:border-slate-800'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <span className="font-mono text-slate-400">#{ev.sequenceNumber}</span>
                    <span className="font-semibold">{ev.type}</span>
                    {actId && <span className="rounded bg-slate-100 px-1.5 py-0.5 dark:bg-slate-800">{actId}</span>}
                  </div>
                  <span className="text-slate-500">{new Date(ev.timestamp).toLocaleTimeString()}</span>
                </div>
                {expanded && (
                  <pre className="mt-2 overflow-auto rounded bg-slate-950 p-2 text-[11px] text-slate-100">
                    {JSON.stringify(ev.payload, null, 2)}
                  </pre>
                )}
              </div>
            );
          })}
        </div>
      </div>

      {/* Signal Modal */}
      {signalOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <div className="w-full max-w-md rounded-lg bg-white p-5 dark:bg-slate-900 space-y-3">
            <h3 className="text-base font-bold">Send Signal</h3>
            <input
              type="text"
              placeholder="Signal name (e.g. approved)"
              value={signalName}
              onChange={(e) => setSignalName(e.target.value)}
              className="w-full rounded border border-slate-300 px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-950"
            />
            <textarea
              rows={4}
              value={signalPayload}
              onChange={(e) => setSignalPayload(e.target.value)}
              className="w-full rounded border border-slate-300 p-2 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setSignalOpen(false)}
                className="rounded border px-3 py-1.5 text-xs dark:border-slate-700"
              >
                Close
              </button>
              <button
                type="button"
                onClick={handleSendSignal}
                className="rounded bg-purple-600 px-3 py-1.5 text-xs font-semibold text-white"
              >
                Send
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Cancel Confirm Dialog */}
      {cancelOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <div className="w-full max-w-sm rounded-lg bg-white p-5 dark:bg-slate-900 space-y-3">
            <h3 className="text-base font-bold">Cancel Execution?</h3>
            <p className="text-xs text-slate-500">
              Pending tasks and timers for this execution will be cancelled immediately.
            </p>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setCancelOpen(false)}
                className="rounded border px-3 py-1.5 text-xs dark:border-slate-700"
              >
                Keep Running
              </button>
              <button
                type="button"
                onClick={handleCancel}
                className="rounded bg-red-600 px-3 py-1.5 text-xs font-semibold text-white"
              >
                Confirm Cancel
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
