import { fetchEventSource } from '@microsoft/fetch-event-source';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Check, Copy } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { API_BASE_URL, apiFetch, getAuthToken } from '../api/client';
import type { ExecutionStatus, WorkflowExecution } from '../api/types';
import { ExecutionsToolbarSlot } from '../components/ExtensionSlots';
import { StatusBadge } from '../components/StatusBadge';

const ALL_STATUSES: ExecutionStatus[] = ['RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED'];

function useDebouncedValue<T>(value: T, delayMs: number): T {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(value), delayMs);
    return () => clearTimeout(t);
  }, [value, delayMs]);
  return debounced;
}

export function ExecutionsPage() {
  const queryClient = useQueryClient();
  const [selectedStatuses, setSelectedStatuses] = useState<ExecutionStatus[]>([]);
  const [definitionFilter, setDefinitionFilter] = useState('');
  const [searchInput, setSearchInput] = useState('');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [sort, setSort] = useState<'created_desc' | 'created_asc'>('created_desc');
  const [page, setPage] = useState(0);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const [flashingIds, setFlashingIds] = useState<Record<string, number>>({});

  const debouncedQuery = useDebouncedValue(searchInput, 250);

  const queryParams = new URLSearchParams();
  if (selectedStatuses.length > 0) queryParams.set('status', selectedStatuses.join(','));
  if (definitionFilter.trim()) queryParams.set('definition', definitionFilter.trim());
  if (debouncedQuery.trim()) queryParams.set('q', debouncedQuery.trim());
  if (fromDate) queryParams.set('from', new Date(fromDate).toISOString());
  if (toDate) queryParams.set('to', new Date(toDate).toISOString());
  queryParams.set('sort', sort);
  queryParams.set('page', String(page));
  queryParams.set('size', '20');

  const queryKey = ['executions', queryParams.toString()];

  const { data: executions, isLoading, isError, error } = useQuery({
    queryKey,
    queryFn: () => apiFetch<WorkflowExecution[]>(`/v1/executions?${queryParams.toString()}`),
  });

  useEffect(() => {
    const token = getAuthToken();
    if (!token) return;
    const ctrl = new AbortController();

    fetchEventSource(`${API_BASE_URL}/v1/executions/stream`, {
      headers: { Authorization: `Bearer ${token}` },
      signal: ctrl.signal,
      onmessage(msg) {
        if (msg.event !== 'execution-update' || !msg.data) return;
        try {
          const update = JSON.parse(msg.data) as { executionId: string; status: ExecutionStatus };
          setFlashingIds((prev) => ({ ...prev, [update.executionId]: Date.now() }));
          queryClient.invalidateQueries({ queryKey: ['executions'] });
        } catch {
          // Ignore malformed SSE message
        }
      },
    }).catch(() => {});

    return () => ctrl.abort();
  }, [queryClient]);

  const toggleStatus = (status: ExecutionStatus) => {
    setPage(0);
    setSelectedStatuses((prev) =>
      prev.includes(status) ? prev.filter((s) => s !== status) : [...prev, status],
    );
  };

  const copyId = async (id: string) => {
    await navigator.clipboard?.writeText(id);
    setCopiedId(id);
    setTimeout(() => setCopiedId(null), 1500);
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h1 className="text-xl font-bold">Workflow Executions</h1>
        <ExecutionsToolbarSlot />
      </div>

      {/* Filters */}
      <div className="rounded-lg border border-slate-200 bg-white p-3 dark:border-slate-800 dark:bg-slate-900 space-y-3">
        <div className="flex flex-wrap items-center gap-2">
          {ALL_STATUSES.map((s) => {
            const active = selectedStatuses.includes(s);
            return (
              <button
                key={s}
                type="button"
                aria-pressed={active}
                onClick={() => toggleStatus(s)}
                className={`rounded-full border px-3 py-1 text-xs font-medium ${
                  active
                    ? 'border-sky-600 bg-sky-600 text-white'
                    : 'border-slate-300 bg-slate-50 text-slate-700 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-300'
                }`}
              >
                {s}
              </button>
            );
          })}
        </div>

        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-5">
          <input
            type="search"
            aria-label="Search executions"
            placeholder="Search ID prefix or definition..."
            value={searchInput}
            onChange={(e) => {
              setPage(0);
              setSearchInput(e.target.value);
            }}
            className="rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-950"
          />
          <input
            type="text"
            aria-label="Filter by definition"
            placeholder="Definition name"
            value={definitionFilter}
            onChange={(e) => {
              setPage(0);
              setDefinitionFilter(e.target.value);
            }}
            className="rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-950"
          />
          <input
            type="datetime-local"
            aria-label="From time"
            value={fromDate}
            onChange={(e) => {
              setPage(0);
              setFromDate(e.target.value);
            }}
            className="rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-950"
          />
          <input
            type="datetime-local"
            aria-label="To time"
            value={toDate}
            onChange={(e) => {
              setPage(0);
              setToDate(e.target.value);
            }}
            className="rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-950"
          />
          <select
            aria-label="Sort order"
            value={sort}
            onChange={(e) => setSort(e.target.value as 'created_desc' | 'created_asc')}
            className="rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-950"
          >
            <option value="created_desc">Newest first</option>
            <option value="created_asc">Oldest first</option>
          </select>
        </div>
      </div>

      {isLoading && <div className="p-6 text-center text-sm text-slate-500">Loading executions...</div>}
      {isError && (
        <div role="alert" className="rounded-md border border-red-300 bg-red-50 p-4 text-sm text-red-700">
          {error instanceof Error ? error.message : 'Failed to load executions'}
        </div>
      )}

      {!isLoading && !isError && executions && executions.length === 0 && (
        <div className="rounded-lg border border-dashed border-slate-300 p-8 text-center text-sm text-slate-500">
          No executions match the current filters.
        </div>
      )}

      {!isLoading && !isError && executions && executions.length > 0 && (
        <>
          {/* Desktop table */}
          <div className="hidden md:block overflow-x-auto rounded-lg border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase text-slate-500 dark:border-slate-800 dark:bg-slate-950">
                <tr>
                  <th className="px-4 py-3">Status</th>
                  <th className="px-4 py-3">Definition</th>
                  <th className="px-4 py-3">Execution ID</th>
                  <th className="px-4 py-3">Started</th>
                  <th className="px-4 py-3">Duration</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-800">
                {executions.map((ex) => {
                  const durationMs = Math.max(
                    0,
                    Date.parse(ex.updatedAt) - Date.parse(ex.createdAt),
                  );
                  const flash = Boolean(flashingIds[ex.id]);
                  return (
                    <tr
                      key={`${ex.id}-${flashingIds[ex.id] || 0}`}
                      className={`hover:bg-slate-50 dark:hover:bg-slate-800/50 ${
                        flash ? 'row-flash' : ''
                      }`}
                    >
                      <td className="px-4 py-3">
                        <StatusBadge status={ex.status} />
                      </td>
                      <td className="px-4 py-3 font-medium">
                        <Link to={`/executions/${ex.id}`} className="text-sky-600 hover:underline dark:text-sky-400">
                          {ex.definitionName} v{ex.definitionVersion}
                        </Link>
                      </td>
                      <td className="px-4 py-3 font-mono text-xs">
                        <div className="flex items-center gap-1.5">
                          <Link to={`/executions/${ex.id}`} className="hover:underline">
                            {ex.id}
                          </Link>
                          <button
                            type="button"
                            aria-label={`Copy execution id ${ex.id}`}
                            onClick={() => copyId(ex.id)}
                            className="rounded p-1 text-slate-400 hover:text-slate-700 dark:hover:text-slate-200"
                          >
                            {copiedId === ex.id ? (
                              <Check className="h-3.5 w-3.5 text-emerald-500" />
                            ) : (
                              <Copy className="h-3.5 w-3.5" />
                            )}
                          </button>
                        </div>
                      </td>
                      <td className="px-4 py-3 text-xs text-slate-500">
                        {new Date(ex.createdAt).toLocaleString()}
                      </td>
                      <td className="px-4 py-3 text-xs text-slate-500">{durationMs} ms</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          {/* Mobile card list (360px friendly) */}
          <div className="space-y-3 md:hidden">
            {executions.map((ex) => (
              <Link
                key={ex.id}
                to={`/executions/${ex.id}`}
                className="block rounded-lg border border-slate-200 bg-white p-3 dark:border-slate-800 dark:bg-slate-900"
              >
                <div className="flex items-center justify-between">
                  <span className="font-semibold text-sm">
                    {ex.definitionName} v{ex.definitionVersion}
                  </span>
                  <StatusBadge status={ex.status} />
                </div>
                <div className="mt-1 truncate font-mono text-xs text-slate-500">{ex.id}</div>
                <div className="mt-1 text-xs text-slate-500">
                  {new Date(ex.createdAt).toLocaleString()}
                </div>
              </Link>
            ))}
          </div>
        </>
      )}

      <div className="flex items-center justify-between">
        <button
          type="button"
          disabled={page === 0}
          onClick={() => setPage((p) => Math.max(0, p - 1))}
          className="rounded border border-slate-300 px-3 py-1 text-xs disabled:opacity-40 dark:border-slate-700"
        >
          Previous
        </button>
        <span className="text-xs text-slate-500">Page {page + 1}</span>
        <button
          type="button"
          disabled={!executions || executions.length < 20}
          onClick={() => setPage((p) => p + 1)}
          className="rounded border border-slate-300 px-3 py-1 text-xs disabled:opacity-40 dark:border-slate-700"
        >
          Next
        </button>
      </div>
    </div>
  );
}
