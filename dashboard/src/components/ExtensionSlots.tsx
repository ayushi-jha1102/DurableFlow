import { CreateFromTextPanel } from './CreateFromTextPanel';
import { ExplainFailurePanel } from './ExplainFailurePanel';

export function ExecutionsToolbarSlot() {
  return <CreateFromTextPanel />;
}

export function ExecutionDetailSlot({
  executionId,
  executionStatus,
  onSelectSequence,
}: {
  executionId: string;
  executionStatus?: string;
  onSelectSequence?: (seq: number) => void;
}) {
  if (executionStatus !== 'FAILED') {
    return null;
  }
  return <ExplainFailurePanel executionId={executionId} onSelectSequence={onSelectSequence} />;
}
