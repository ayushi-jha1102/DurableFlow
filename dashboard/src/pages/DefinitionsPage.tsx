import { useQuery } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { apiFetch } from '../api/client';
import type { ExecutionGraph, WorkflowDefinition } from '../api/types';
import { DagViewer } from '../components/DagViewer';

export function DefinitionsPage() {
  const [selectedKey, setSelectedKey] = useState<string | null>(null);

  const { data: definitions, isLoading } = useQuery({
    queryKey: ['definitions'],
    queryFn: () => apiFetch<WorkflowDefinition[]>('/v1/definitions'),
  });

  const selectedDef = useMemo(() => {
    if (!definitions || definitions.length === 0) return null;
    if (!selectedKey) return definitions[0];
    return definitions.find((d) => `${d.name}@${d.version}` === selectedKey) ?? definitions[0];
  }, [definitions, selectedKey]);

  const previewGraph: ExecutionGraph | null = useMemo(() => {
    if (!selectedDef) return null;
    return {
      definitionName: selectedDef.name,
      definitionVersion: selectedDef.version,
      executionStatus: 'RUNNING',
      nodes: selectedDef.activities.map((a) => ({
        id: a.id,
        type: a.type,
        kind: a.waitForSignal ? 'SIGNAL' : a.delaySeconds ? 'TIMER' : 'ACTIVITY',
        status: 'NOT_SCHEDULED',
        attempts: 0,
        startedAt: null,
        completedAt: null,
        durationMs: null,
        lastError: null,
      })),
      edges: selectedDef.activities.flatMap((a) =>
        a.dependsOn.map((dep) => ({ from: dep, to: a.id })),
      ),
    };
  }, [selectedDef]);

  return (
    <div className="space-y-4">
      <h1 className="text-xl font-bold">Workflow Definitions</h1>
      {isLoading && <div className="text-sm text-slate-500">Loading definitions...</div>}

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <div className="rounded-lg border border-slate-200 bg-white p-3 dark:border-slate-800 dark:bg-slate-900 space-y-1.5">
          {(definitions ?? []).map((def) => {
            const key = `${def.name}@${def.version}`;
            const active = selectedDef && `${selectedDef.name}@${selectedDef.version}` === key;
            return (
              <button
                key={key}
                type="button"
                onClick={() => setSelectedKey(key)}
                className={`w-full rounded-md px-3 py-2 text-left text-sm ${
                  active
                    ? 'bg-sky-600 text-white'
                    : 'hover:bg-slate-100 dark:hover:bg-slate-800'
                }`}
              >
                <div className="font-semibold">{def.name}</div>
                <div className="text-xs opacity-80">
                  Version {def.version} · {def.activities.length} activities
                </div>
              </button>
            );
          })}
          {definitions && definitions.length === 0 && (
            <p className="p-2 text-xs text-slate-500">No workflow definitions registered in this namespace.</p>
          )}
        </div>

        <div className="lg:col-span-2">
          {previewGraph ? (
            <DagViewer graph={previewGraph} />
          ) : (
            <div className="rounded-lg border border-dashed border-slate-300 p-8 text-center text-sm text-slate-500">
              Select a definition to preview its DAG.
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
