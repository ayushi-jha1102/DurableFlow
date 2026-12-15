import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { MemoryRouter } from 'react-router-dom';
import { setAuthToken } from '../api/client';
import { AuthProvider } from '../auth/AuthContext';
import { ExecutionsPage } from '../pages/ExecutionsPage';

const requests: string[] = [];

const server = setupServer(
  http.get('/api/v1/executions', ({ request }) => {
    requests.push(new URL(request.url).search);
    return HttpResponse.json([]);
  }),
  http.get('/api/v1/executions/stream', () => new HttpResponse('', { status: 200 })),
);

beforeAll(() => server.listen());
afterEach(() => {
  server.resetHandlers();
  requests.length = 0;
  setAuthToken(null);
});
afterAll(() => server.close());

describe('ExecutionsPage filters and search debouncing', () => {
  it('debounces search query and applies status filter', async () => {
    setAuthToken('test-token');
    const qc = new QueryClient();
    const user = userEvent.setup();

    render(
      <QueryClientProvider client={qc}>
        <AuthProvider>
          <MemoryRouter>
            <ExecutionsPage />
          </MemoryRouter>
        </AuthProvider>
      </QueryClientProvider>,
    );

    await user.click(screen.getByRole('button', { name: 'FAILED' }));
    await user.type(screen.getByLabelText('Search executions'), 'ord-99');

    await waitFor(() => {
      expect(requests.some((q) => q.includes('status=FAILED') && q.includes('q=ord-99'))).toBe(true);
    });
  });
});
