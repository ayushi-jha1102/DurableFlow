import { render, screen } from '@testing-library/react';
import { DAG_LEGEND_STATUSES, DagLegend } from '../components/DagViewer';

describe('DagLegend', () => {
  it('renders all DAG node state legend items', () => {
    render(<DagLegend />);
    const legend = screen.getByTestId('dag-legend');
    for (const status of DAG_LEGEND_STATUSES) {
      expect(legend.querySelector(`[data-status="${status}"]`)).toBeInTheDocument();
    }
  });
});
