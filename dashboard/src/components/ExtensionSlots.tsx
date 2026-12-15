/**
 * Phase 6 extension point slots.
 * Reserved for AI workflow authoring ("Create from text") and failure explanation ("Explain failure")
 * without coupling Phase 5 components to Phase 6 features.
 */
export function ExecutionsToolbarSlot() {
  return <div data-testid="executions-toolbar-slot" className="hidden" aria-hidden="true" />;
}

export function ExecutionDetailSlot({ executionId: _executionId }: { executionId: string }) {
  return <div data-testid="execution-detail-slot" className="hidden" aria-hidden="true" />;
}
