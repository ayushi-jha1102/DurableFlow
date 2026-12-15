import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { AuthProvider } from '../auth/AuthContext';
import { CreateFromTextPanel } from '../components/CreateFromTextPanel';
import { ExplainFailurePanel } from '../components/ExplainFailurePanel';

const server = setupServer(
  http.post('/api/v1/ai/workflows/generate', async ({ request }) => {
    const body = (await request.json()) as { description: string };
    if (body.description.includes('503')) {
      return HttpResponse.json({ message: 'AI provider is not configured' }, { status: 503 });
    }
    if (body.description.includes('429')) {
      return HttpResponse.json({ message: 'AI rate limit exceeded' }, { status: 429 });
    }
    if (body.description.includes('invalid')) {
      return HttpResponse.json({
        proposal: null,
        status: 'INVALID',
        validation: { schemaErrors: ['missing activities'], semanticErrors: [] },
        explanation: 'Invalid workflow',
        repairAttempted: true,
        promptVersion: 'generate-workflow.v1',
        usage: { inputTokens: 20, outputTokens: 10, latencyMs: 5 },
      });
    }
    return HttpResponse.json({
      proposal: {
        name: 'ai-order',
        version: 1,
        activities: [{ id: 'reserve', type: 'reserve-stock', dependsOn: [] }],
      },
      status: body.description.includes('repair') ? 'REPAIRED' : 'VALID',
      validation: { schemaErrors: [], semanticErrors: [] },
      explanation: 'Generated valid workflow',
      repairAttempted: body.description.includes('repair'),
      promptVersion: 'generate-workflow.v1',
      usage: { inputTokens: 50, outputTokens: 30, latencyMs: 12 },
    });
  }),
  http.post('/api/v1/definitions', () =>
    HttpResponse.json({ name: 'ai-order', version: 1, activities: [] }, { status: 201 }),
  ),
  http.post('/api/v1/ai/executions/e-fail/analyze', () =>
    HttpResponse.json({
      rootCause: 'Payment gateway timed out',
      category: 'DOWNSTREAM_TIMEOUT',
      evidence: [{ eventSequence: 4, quote: '504 Gateway Timeout' }],
      droppedInvalidEvidenceCount: 0,
      suggestedFix: 'Add retryPolicy',
      confidence: 'HIGH',
      usage: { inputTokens: 80, outputTokens: 25, latencyMs: 15 },
      redactionApplied: true,
      cached: false,
      promptVersion: 'analyze-failure.v1',
    }),
  ),
);

beforeAll(() => server.listen());
afterEach(() => {
  server.resetHandlers();
  sessionStorage.clear();
});
afterAll(() => server.close());

function setOperatorSession() {
  sessionStorage.setItem(
    'durableflow_auth',
    JSON.stringify({ accessToken: 'tok', username: 'op', role: 'OPERATOR', namespace: 'default' }),
  );
}

describe('Phase 6 AI Panels', () => {
  it('generates and registers valid workflow and handles 503/429/INVALID', async () => {
    setOperatorSession();
    const qc = new QueryClient();
    const user = userEvent.setup();

    render(
      <QueryClientProvider client={qc}>
        <AuthProvider>
          <CreateFromTextPanel initialOpen />
        </AuthProvider>
      </QueryClientProvider>,
    );

    const textarea = screen.getByLabelText('Workflow description');
    await user.type(textarea, 'Reserve stock for order');
    await user.click(screen.getByRole('button', { name: 'Generate' }));

    await waitFor(() => expect(screen.getByText('VALID')).toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: 'Confirm and register' }));
    await waitFor(() => expect(screen.getByText(/Registered ai-order v1/)).toBeInTheDocument());

    // Invalid disables Confirm and register
    await user.clear(textarea);
    await user.type(textarea, 'invalid workflow');
    await user.click(screen.getByRole('button', { name: 'Generate' }));
    await waitFor(() => expect(screen.getByText('INVALID')).toBeInTheDocument());
    expect(screen.getByRole('button', { name: 'Confirm and register' })).toBeDisabled();

    // 503 unconfigured
    await user.clear(textarea);
    await user.type(textarea, 'trigger 503');
    await user.click(screen.getByRole('button', { name: 'Generate' }));
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('not configured'));

    // 429 rate limited
    await user.clear(textarea);
    await user.type(textarea, 'trigger 429');
    await user.click(screen.getByRole('button', { name: 'Generate' }));
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('rate limit'));
  });

  it('explains failure and invokes callback on evidence click', async () => {
    const onSelectSeq = vi.fn();
    const user = userEvent.setup();

    render(<ExplainFailurePanel executionId="e-fail" onSelectSequence={onSelectSeq} />);

    await user.click(screen.getByRole('button', { name: 'Explain failure' }));
    await waitFor(() => expect(screen.getByText('DOWNSTREAM_TIMEOUT')).toBeInTheDocument());
    expect(screen.getByText(/Sensitive fields were redacted/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Event #4/ }));
    expect(onSelectSeq).toHaveBeenCalledWith(4);
  });
});
