import '@xyflow/react/dist/style.css';
import {
  Background,
  Controls,
  Handle,
  Position,
  ReactFlow,
  type Edge,
  type Node,
  type NodeProps,
} from '@xyflow/react';
import dagre from 'dagre';
import { useMemo } from 'react';
import type { ActivityStatus, ExecutionGraph, GraphNodeDto } from '../api/types';
import { StatusBadge } from './StatusBadge';

const NODE_WIDTH = 220;
const NODE_HEIGHT = 86;

const NODE_BORDER: Record<ActivityStatus, string> = {
  NOT_SCHEDULED: 'border-slate-300 bg-slate-50 dark:border-slate-700 dark:bg-slate-900',
  SCHEDULED: 'border-blue-400 bg-blue-50/70 dark:border-blue-600 dark:bg-blue-950/40',
  RUNNING: 'border-amber-400 bg-amber-50/80 ring-2 ring-amber-400/40 animate-pulse dark:border-amber-500 dark:bg-amber-950/40',
  COMPLETED: 'border-emerald-500 bg-emerald-50/80 dark:border-emerald-600 dark:bg-emerald-950/40',
  FAILED: 'border-red-500 bg-red-50/80 dark:border-red-600 dark:bg-red-950/40',
  SKIPPED: 'border-dashed border-slate-300 bg-slate-50/60 opacity-75 dark:border-slate-700 dark:bg-slate-900/50',
  WAITING_SIGNAL: 'border-purple-500 bg-purple-50/80 dark:border-purple-600 dark:bg-purple-950/40',
  WAITING_TIMER: 'border-teal-500 bg-teal-50/80 dark:border-teal-600 dark:bg-teal-950/40',
  WAITING_CHILD: 'border-indigo-500 bg-indigo-50/80 dark:border-indigo-600 dark:bg-indigo-950/40',
};

type ActivityFlowData = {
  node: GraphNodeDto;
  highlighted: boolean;
};

function ActivityDagNode({ data }: NodeProps<Node<ActivityFlowData>>) {
  const { node, highlighted } = data;
  const style = NODE_BORDER[node.status] ?? NODE_BORDER.NOT_SCHEDULED;
  return (
    <div
      data-testid={`dag-node-${node.id}`}
      data-status={node.status}
      className={`w-[220px] rounded-lg border-2 p-2.5 shadow-sm transition ${style} ${
        highlighted ? 'ring-2 ring-sky-500' : ''
      }`}
    >
      <Handle type="target" position={Position.Left} className="!bg-slate-400" />
      <div className="flex items-center justify-between gap-2">
        <span className="truncate text-sm font-semibold text-slate-900 dark:text-slate-100">
          {node.id}
        </span>
        {node.attempts > 1 && (
          <span className="rounded bg-amber-200 px-1.5 py-0.5 text-[10px] font-bold text-amber-900 dark:bg-amber-900 dark:text-amber-100">
            x{node.attempts}
          </span>
        )}
      </div>
      <div className="mt-0.5 truncate text-[11px] text-slate-500 dark:text-slate-400">{node.type}</div>
      <div className="mt-2 flex items-center justify-between gap-1">
        <StatusBadge status={node.status} />
        {node.durationMs !== null && (
          <span className="text-[11px] text-slate-500">{node.durationMs}ms</span>
        )}
      </div>
      <Handle type="source" position={Position.Right} className="!bg-slate-400" />
    </div>
  );
}

const nodeTypes = { activity: ActivityDagNode };

export const DAG_LEGEND_STATUSES: ActivityStatus[] = [
  'NOT_SCHEDULED',
  'SCHEDULED',
  'RUNNING',
  'COMPLETED',
  'FAILED',
  'SKIPPED',
  'WAITING_SIGNAL',
  'WAITING_TIMER',
];

export function DagLegend() {
  return (
    <div data-testid="dag-legend" className="flex flex-wrap items-center gap-2 text-xs">
      {DAG_LEGEND_STATUSES.map((s) => (
        <StatusBadge key={s} status={s} />
      ))}
    </div>
  );
}

export function DagViewer({
  graph,
  highlightedNodeId,
  onSelectNode,
}: {
  graph: ExecutionGraph;
  highlightedNodeId?: string | null;
  onSelectNode?: (nodeId: string) => void;
}) {
  const { flowNodes, flowEdges } = useMemo(() => {
    const g = new dagre.graphlib.Graph();
    g.setDefaultEdgeLabel(() => ({}));
    g.setGraph({ rankdir: 'LR', nodesep: 40, ranksep: 70 });

    for (const n of graph.nodes) {
      g.setNode(n.id, { width: NODE_WIDTH, height: NODE_HEIGHT });
    }
    for (const e of graph.edges) {
      g.setEdge(e.from, e.to);
    }
    dagre.layout(g);

    const statusById = new Map(graph.nodes.map((n) => [n.id, n.status]));
    const nodes: Node<ActivityFlowData>[] = graph.nodes.map((n) => {
      const pos = g.node(n.id) ?? { x: 0, y: 0 };
      return {
        id: n.id,
        type: 'activity',
        position: { x: pos.x - NODE_WIDTH / 2, y: pos.y - NODE_HEIGHT / 2 },
        data: { node: n, highlighted: highlightedNodeId === n.id },
      };
    });

    const edges: Edge[] = graph.edges.map((e, idx) => {
      const targetStatus = statusById.get(e.to);
      const animated = targetStatus === 'RUNNING' || targetStatus === 'SCHEDULED';
      return {
        id: `e-${idx}-${e.from}-${e.to}`,
        source: e.from,
        target: e.to,
        animated,
      };
    });

    return { flowNodes: nodes, flowEdges: edges };
  }, [graph, highlightedNodeId]);

  return (
    <div className="space-y-2">
      <div className="h-[380px] w-full rounded-lg border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
        <ReactFlow
          nodes={flowNodes}
          edges={flowEdges}
          nodeTypes={nodeTypes}
          fitView
          panOnDrag
          zoomOnScroll
          onNodeClick={(_evt, node) => onSelectNode?.(node.id)}
        >
          <Background />
          <Controls />
        </ReactFlow>
      </div>
      <DagLegend />
    </div>
  );
}
