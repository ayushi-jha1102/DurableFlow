import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { AuthProvider } from '../auth/AuthContext';
import { ExecutionDetailPage } from '../pages/ExecutionDetailPage';

const server = setupServer(
  http.get('/api/v1/executions/e1', () =>
    HttpResponse.json({
      id: 'e1',
      namespace: 'default',
      definitionName: 'order-fulfilment',
      definitionVersion: 1,
      status: 'FAILED',
      input: {},
      result: null,
      createdAt: '2026-12-15T10:00:00Z',
      updatedAt: '2026-12-15T10:00:05Z',
    }),
  ),
  http.get('/api/v1/executions/e1/graph', () =>
    HttpResponse.json({
      definitionName: 'order-fulfilment',
      definitionVersion: 1,
      executionStatus: 'FAILED',
      nodes: [],
      edges: [],
    }),
  ),
  http.get('/api/v1/executions/e1/history', () => HttpResponse.json([])),
  http.get('/api/v1/dlq', () => HttpResponse.json([])),
);

beforeAll(() => server.listen());
afterEach(() => {
  server.resetHandlers();
  sessionStorage.clear();
});
afterAll(() => server.close());

describe('Role-based action visibility', () => {
  it('hides Signal and Retry failed buttons for VIEWER role', async () => {
    sessionStorage.setItem(
      'durableflow_auth',
      JSON.stringify({
        accessToken: 'tok',
        username: 'viewer1',
        role: 'VIEWER',
        namespace: 'default',
      }),
    );

    const qc = new QueryClient();
    render(
      <QueryClientProvider client={qc}>
        <AuthProvider>
          <MemoryRouter initialEntries={['/executions/e1']}>
            <Routes>
              <Route path="/executions/:id" element={<ExecutionDetailPage />} />
            </Routes>
          </MemoryRouter>
        </AuthProvider>
      </QueryClientProvider>,
    );

    await waitFor(() => {
      expect(screen.getByText('order-fulfilment v1')).toBeInTheDocument();
    });
    expect(screen.queryByRole('button', { name: 'Signal' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Retry failed' })).not.toBeInTheDocument();
  });
});
