import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import {
  CartesianGrid,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { apiFetch } from '../api/client';
import type { ClusterStats, ShardInfo } from '../api/types';

const NODE_COLORS = [
  'bg-sky-500',
  'bg-emerald-500',
  'bg-amber-500',
  'bg-purple-500',
  'bg-teal-500',
  'bg-rose-500',
];

interface HistoryPoint {
  time: string;
  activitiesPerSec: number;
  workflowsPerSec: number;
  p99Ms: number;
}

export function ClusterPage() {
  const [series, setSeries] = useState<HistoryPoint[]>([]);

  const { data: stats } = useQuery({
    queryKey: ['cluster-stats'],
    queryFn: () => apiFetch<ClusterStats>('/v1/cluster/stats'),
    refetchInterval: 5_000,
  });

  const { data: shards } = useQuery({
    queryKey: ['cluster-shards'],
    queryFn: () => apiFetch<ShardInfo[]>('/v1/cluster/shards'),
    refetchInterval: 5_000,
  });

  useEffect(() => {
    if (!stats) return;
    setSeries((prev) => [
      ...prev.slice(-19),
      {
        time: new Date(stats.cachedAt).toLocaleTimeString(),
        activitiesPerSec: Number(stats.throughputActivitiesPerSec.toFixed(2)),
        workflowsPerSec: Number(stats.throughputWorkflowsPerSec.toFixed(2)),
        p99Ms: Number(stats.p99ScheduleToDispatchMs.toFixed(1)),
      },
    ]);
  }, [stats]);

  const nodeNames = Array.from(new Set(shards?.map((s) => s.ownerNode) ?? []));
  const colorOf = (node: string) => {
    const idx = nodeNames.indexOf(node);
    return NODE_COLORS[idx >= 0 ? idx % NODE_COLORS.length : 0];
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h1 className="text-xl font-bold">Cluster State &amp; Metrics</h1>
        {stats?.source === 'local' && (
          <span className="rounded-md border border-amber-400 bg-amber-50 px-3 py-1 text-xs font-medium text-amber-800 dark:border-amber-700 dark:bg-amber-950/60 dark:text-amber-300">
            Metrics source: local in-process registry (Prometheus URL not configured)
          </span>
        )}
      </div>

      {stats && (
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
          <div className="rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
            <div className="text-xs text-slate-500">Workflow Throughput</div>
            <div className="mt-1 text-2xl font-bold">{stats.throughputWorkflowsPerSec.toFixed(2)} /s</div>
          </div>
          <div className="rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
            <div className="text-xs text-slate-500">Activity Throughput</div>
            <div className="mt-1 text-2xl font-bold">{stats.throughputActivitiesPerSec.toFixed(2)} /s</div>
          </div>
          <div className="rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
            <div className="text-xs text-slate-500">p99 Schedule-to-Dispatch</div>
            <div className="mt-1 text-2xl font-bold">{stats.p99ScheduleToDispatchMs.toFixed(1)} ms</div>
          </div>
        </div>
      )}

      {/* Throughput chart */}
      <div className="rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
        <h2 className="mb-3 text-sm font-bold">Throughput Over Time</h2>
        <div className="h-52 w-full">
          <ResponsiveContainer width="100%" height="100%">
            <LineChart data={series}>
              <CartesianGrid strokeDasharray="3 3" />
              <XAxis dataKey="time" fontSize={11} />
              <YAxis fontSize={11} />
              <Tooltip />
              <Line type="monotone" dataKey="workflowsPerSec" stroke="#0284c7" name="Workflows/s" />
              <Line type="monotone" dataKey="activitiesPerSec" stroke="#10b981" name="Activities/s" />
            </LineChart>
          </ResponsiveContainer>
        </div>
      </div>

      {/* 64-Shard Grid */}
      <div className="rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900 space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="text-sm font-bold">Shard Ownership Grid (64 Shards)</h2>
          <div className="flex flex-wrap gap-3 text-xs">
            {nodeNames.map((n) => (
              <span key={n} className="inline-flex items-center gap-1.5">
                <span className={`h-3 w-3 rounded ${colorOf(n)}`} />
                {n}
              </span>
            ))}
          </div>
        </div>
        <div className="grid grid-cols-8 sm:grid-cols-16 gap-1.5">
          {(shards ?? []).map((s) => (
            <div
              key={s.shard}
              title={`Shard ${s.shard} | Owner: ${s.ownerNode} | Lease: ${s.leaseExpiresAt}`}
              className={`flex h-7 items-center justify-center rounded text-[10px] font-mono text-white ${colorOf(
                s.ownerNode,
              )}`}
            >
              {s.shard}
            </div>
          ))}
        </div>
      </div>

      {/* Nodes & Queue Depth */}
      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <div className="rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <h2 className="mb-2 text-sm font-bold">Server Nodes</h2>
          <table className="w-full text-left text-xs">
            <thead className="text-slate-500">
              <tr>
                <th className="py-1">Node ID</th>
                <th className="py-1">Shards</th>
                <th className="py-1">Status</th>
              </tr>
            </thead>
            <tbody>
              {(stats?.nodes ?? []).map((n) => (
                <tr key={n.nodeId} className="border-t border-slate-200 dark:border-slate-800">
                  <td className="py-2 font-mono">{n.nodeId}</td>
                  <td className="py-2">{n.shardsOwned}</td>
                  <td className="py-2 font-semibold text-emerald-600">{n.status}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>

        <div className="rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <h2 className="mb-2 text-sm font-bold">Pending Queue Depth by Activity Type</h2>
          {stats && Object.keys(stats.queueDepthByType).length === 0 ? (
            <p className="text-xs text-slate-500">No pending tasks queued.</p>
          ) : (
            <ul className="space-y-1 text-xs">
              {Object.entries(stats?.queueDepthByType ?? {}).map(([type, count]) => (
                <li key={type} className="flex justify-between border-t border-slate-200 py-1.5 dark:border-slate-800">
                  <span className="font-mono">{type}</span>
                  <span className="font-bold">{count}</span>
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    </div>
  );
}
