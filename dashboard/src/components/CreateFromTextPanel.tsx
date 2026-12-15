import { useMemo, useState } from 'react';
import { Sparkles } from 'lucide-react';
import { apiFetch } from '../api/client';
import type { ExecutionGraph, GenerateWorkflowResponse, WorkflowDefinition } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { DagViewer } from './DagViewer';

const EXAMPLE_PROMPTS = [
  'Reserve stock, charge payment with 3 retries, ship order, then notify customer',
  'Wait 5 seconds, wait for approved signal, then notify customer',
];

const BADGE_CLASS: Record<string, string> = {
  VALID: 'bg-emerald-100 text-emerald-800 border-emerald-400',
  REPAIRED: 'bg-amber-100 text-amber-800 border-amber-400',
  INVALID: 'bg-red-100 text-red-800 border-red-400',
  NEEDS_CLARIFICATION: 'bg-purple-100 text-purple-800 border-purple-400',
};

export function CreateFromTextPanel({ initialOpen = false }: { initialOpen?: boolean }) {
  const { canOperate } = useAuth();
  const [open, setOpen] = useState(initialOpen);
  const [description, setDescription] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<GenerateWorkflowResponse | null>(null);
  const [showJson, setShowJson] = useState(false);
  const [editedJson, setEditedJson] = useState('');
  const [registeredDef, setRegisteredDef] = useState<WorkflowDefinition | null>(null);

  const previewGraph: ExecutionGraph | null = useMemo(() => {
    const def = result?.proposal;
    if (!def) return null;
    return {
      definitionName: def.name,
      definitionVersion: def.version,
      executionStatus: 'RUNNING',
      nodes: def.activities.map((a) => ({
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
      edges: def.activities.flatMap((a) => a.dependsOn.map((d) => ({ from: d, to: a.id }))),
    };
  }, [result]);

  if (!canOperate) {
    return null;
  }

  const handleGenerate = async () => {
    if (!description.trim()) return;
    setLoading(true);
    setError(null);
    setRegisteredDef(null);
    try {
      const res = await apiFetch<GenerateWorkflowResponse>('/v1/ai/workflows/generate', {
        method: 'POST',
        body: JSON.stringify({ description }),
      });
      setResult(res);
      setEditedJson(res.proposal ? JSON.stringify(res.proposal, null, 2) : '');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Generation failed');
    } finally {
      setLoading(false);
    }
  };

  const handleConfirmRegister = async () => {
    if (!result?.proposal) return;
    setError(null);
    try {
      const payload = editedJson.trim() ? (JSON.parse(editedJson) as WorkflowDefinition) : result.proposal;
      const saved = await apiFetch<WorkflowDefinition>('/v1/definitions', {
        method: 'POST',
        body: JSON.stringify(payload),
      });
      setRegisteredDef(saved);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Registration failed');
    }
  };

  const handleDiscard = () => {
    setResult(null);
    setRegisteredDef(null);
    setError(null);
    setEditedJson('');
  };

  if (!open) {
    return (
      <button
        type="button"
        onClick={() => setOpen(true)}
        className="inline-flex items-center gap-1.5 rounded-md bg-sky-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-sky-700"
      >
        <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
        Create from text
      </button>
    );
  }

  const canConfirm = result?.status === 'VALID' || result?.status === 'REPAIRED';
  const allErrors = [
    ...(result?.validation.schemaErrors ?? []),
    ...(result?.validation.semanticErrors ?? []),
  ];

  return (
    <div className="w-full rounded-lg border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900 space-y-3">
      <div className="flex items-center justify-between">
        <h2 className="text-sm font-bold flex items-center gap-1.5">
          <Sparkles className="h-4 w-4 text-sky-500" aria-hidden="true" />
          Create Workflow from Text
        </h2>
        {!initialOpen && (
          <button type="button" onClick={() => setOpen(false)} className="text-xs text-slate-500 hover:underline">
            Close
          </button>
        )}
      </div>

      <p className="rounded bg-amber-50 px-3 py-1.5 text-xs text-amber-800 dark:bg-amber-950/60 dark:text-amber-300">
        AI-generated proposals are not active until you click Confirm and register.
      </p>

      <div className="flex flex-wrap gap-1.5">
        {EXAMPLE_PROMPTS.map((ex) => (
          <button
            key={ex}
            type="button"
            onClick={() => setDescription(ex)}
            className="rounded-full border border-slate-300 px-2.5 py-1 text-[11px] hover:bg-slate-100 dark:border-slate-700 dark:hover:bg-slate-800"
          >
            {ex}
          </button>
        ))}
      </div>

      <div>
        <textarea
          aria-label="Workflow description"
          rows={3}
          maxLength={2000}
          placeholder="Describe the workflow steps, retries, timers, or conditions..."
          value={description}
          onChange={(e) => setDescription(e.target.value)}
          className="w-full rounded-md border border-slate-300 bg-white p-2.5 text-sm dark:border-slate-700 dark:bg-slate-950"
        />
        <div className="mt-1 flex items-center justify-between text-xs text-slate-500">
          <span>{description.length} / 2000 chars</span>
          <button
            type="button"
            disabled={loading || !description.trim()}
            onClick={handleGenerate}
            className="rounded-md bg-sky-600 px-3 py-1.5 font-semibold text-white hover:bg-sky-700 disabled:opacity-50"
          >
            {loading ? 'Generating...' : 'Generate'}
          </button>
        </div>
      </div>

      {error && (
        <div role="alert" className="rounded border border-red-300 bg-red-50 p-2.5 text-xs text-red-700">
          {error}
        </div>
      )}

      {result && (
        <div className="space-y-3 border-t border-slate-200 pt-3 dark:border-slate-800">
          <div className="flex flex-wrap items-center gap-2 text-xs">
            <span className={`rounded-full border px-2.5 py-0.5 font-semibold ${BADGE_CLASS[result.status] ?? ''}`}>
              {result.status}
            </span>
            <span className="text-slate-500">{result.explanation}</span>
          </div>

          {allErrors.length > 0 && (
            <ul className="list-disc pl-5 text-xs text-red-600">
              {allErrors.map((e, i) => (
                <li key={i}>{e}</li>
              ))}
            </ul>
          )}

          {previewGraph && <DagViewer graph={previewGraph} />}

          {result.proposal && (
            <div>
              <button
                type="button"
                onClick={() => setShowJson((v) => !v)}
                className="text-xs text-sky-600 hover:underline dark:text-sky-400"
              >
                {showJson ? 'Hide' : 'Show'} JSON editor
              </button>
              {showJson && (
                <textarea
                  rows={8}
                  value={editedJson}
                  onChange={(e) => setEditedJson(e.target.value)}
                  className="mt-2 w-full rounded bg-slate-950 p-2 font-mono text-xs text-slate-100"
                />
              )}
            </div>
          )}

          {registeredDef && (
            <div className="rounded border border-emerald-400 bg-emerald-50 p-2.5 text-xs text-emerald-800">
              Registered {registeredDef.name} v{registeredDef.version}
            </div>
          )}

          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={!canConfirm}
              onClick={handleConfirmRegister}
              className="rounded-md bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-40"
            >
              Confirm and register
            </button>
            <button
              type="button"
              onClick={handleDiscard}
              className="rounded-md border border-slate-300 px-3 py-1.5 text-xs dark:border-slate-700"
            >
              Discard
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
