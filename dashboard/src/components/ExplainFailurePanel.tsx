import { useState } from 'react';
import { RefreshCw, Sparkles } from 'lucide-react';
import { apiFetch } from '../api/client';
import type { FailureAnalysisResponse } from '../api/types';

export function ExplainFailurePanel({
  executionId,
  onSelectSequence,
}: {
  executionId: string;
  onSelectSequence?: (seq: number) => void;
}) {
  const [open, setOpen] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [analysis, setAnalysis] = useState<FailureAnalysisResponse | null>(null);

  const runAnalysis = async (refresh: boolean) => {
    setOpen(true);
    setLoading(true);
    setError(null);
    try {
      const res = await apiFetch<FailureAnalysisResponse>(
        `/v1/ai/executions/${executionId}/analyze?refresh=${refresh}`,
        { method: 'POST' },
      );
      setAnalysis(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failure analysis failed');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="space-y-2">
      <button
        type="button"
        onClick={() => runAnalysis(false)}
        className="inline-flex items-center gap-1.5 rounded-md bg-indigo-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-indigo-700"
      >
        <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
        Explain failure
      </button>

      {open && (
        <div className="rounded-lg border border-indigo-200 bg-indigo-50/40 p-4 text-xs dark:border-indigo-900 dark:bg-indigo-950/30 space-y-3">
          <div className="flex items-center justify-between">
            <span className="font-bold text-sm">AI Failure Explanation</span>
            <button
              type="button"
              disabled={loading}
              onClick={() => runAnalysis(true)}
              className="inline-flex items-center gap-1 rounded border border-slate-300 px-2 py-1 text-xs dark:border-slate-700"
            >
              <RefreshCw className={`h-3 w-3 ${loading ? 'animate-spin' : ''}`} aria-hidden="true" />
              Refresh
            </button>
          </div>

          {loading && <div className="text-slate-500">Analyzing execution history...</div>}
          {error && (
            <div role="alert" className="rounded border border-red-300 bg-red-50 p-2 text-red-700">
              {error}
            </div>
          )}

          {analysis && !loading && (
            <div className="space-y-2.5">
              <div className="flex flex-wrap items-center gap-2">
                <span className="rounded-full bg-red-100 px-2.5 py-0.5 font-semibold text-red-800">
                  {analysis.category}
                </span>
                <span className="rounded-full bg-slate-200 px-2.5 py-0.5 font-semibold text-slate-800">
                  Confidence: {analysis.confidence}
                </span>
                {analysis.redactionApplied && (
                  <span className="text-slate-600 dark:text-slate-400">
                    Sensitive fields were redacted before analysis.
                  </span>
                )}
              </div>

              <div>
                <div className="font-semibold">Root cause</div>
                <p className="mt-0.5 text-slate-700 dark:text-slate-300">{analysis.rootCause}</p>
              </div>

              <div>
                <div className="font-semibold">Suggested fix</div>
                <p className="mt-0.5 text-slate-700 dark:text-slate-300">{analysis.suggestedFix}</p>
              </div>

              {analysis.evidence.length > 0 && (
                <div>
                  <div className="font-semibold">Evidence</div>
                  <ul className="mt-1 space-y-1">
                    {analysis.evidence.map((ev, idx) => (
                      <li key={idx}>
                        <button
                          type="button"
                          onClick={() => onSelectSequence?.(ev.eventSequence)}
                          className="text-left text-sky-600 hover:underline dark:text-sky-400"
                        >
                          Event #{ev.eventSequence}: &ldquo;{ev.quote}&rdquo;
                        </button>
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              <div className="text-[11px] text-slate-500">
                Tokens: {analysis.usage.inputTokens} in / {analysis.usage.outputTokens} out ({analysis.usage.latencyMs}ms)
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
