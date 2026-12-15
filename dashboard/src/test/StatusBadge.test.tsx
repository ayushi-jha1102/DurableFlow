import { render, screen } from '@testing-library/react';
import { StatusBadge } from '../components/StatusBadge';
import type { ActivityStatus } from '../api/types';

describe('StatusBadge', () => {
  const statuses: ActivityStatus[] = [
    'NOT_SCHEDULED',
    'SCHEDULED',
    'RUNNING',
    'COMPLETED',
    'FAILED',
    'SKIPPED',
    'WAITING_SIGNAL',
    'WAITING_TIMER',
  ];

  it.each(statuses)('renders accessible label and data-status for %s', (status) => {
    const { container } = render(<StatusBadge status={status} />);
    const badge = container.querySelector(`[data-status="${status}"]`);
    expect(badge).toBeInTheDocument();
    expect(badge?.textContent).not.toBe('');
  });

  it('renders Completed label for COMPLETED', () => {
    render(<StatusBadge status="COMPLETED" />);
    expect(screen.getByText('Completed')).toBeInTheDocument();
  });
});
