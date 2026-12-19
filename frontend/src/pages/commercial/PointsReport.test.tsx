import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import PointsReport from './PointsReport';

const api = vi.hoisted(() => ({ request: vi.fn(), tenant: 10, detail: vi.fn() }));
vi.mock('@umijs/max', () => ({
  request: api.request, useAccess: () => ({ canViewProductionTasks: true }),
  useModel: () => ({ initialState: { currentTenantId: api.tenant } }),
}));
vi.mock('../tasks/service', () => ({ taskDetail: api.detail }));
vi.mock('../tasks/ScriptTaskRecovery', () => ({ default: () => <div>复核操作</div> }));

it('opens all frozen tasks, rejects stale task details and resets admin data on team change', async () => {
  api.request.mockImplementation(async (url: string) => {
    if (url.endsWith('/reviews')) return { data: { total: 1, rows: [
      { id: 2, automatic: true, outcome: 'DEFERRED', task: 51, execution: 90 },
    ] } };
    return { data: { team: api.tenant === 10, groups: [], rows: api.tenant === 10 ? [
      { task: 51, execution: 90, scene: '剧本解析', status: 'SETTLEMENT_REVIEW_REQUIRED', spent: 0, frozen: 3 },
    ] : [], total: 1 } };
  });
  api.detail.mockResolvedValue({ scriptRecovery: { executionId: 91 } });
  const view = render(<PointsReport />);
  await screen.findByText('团队消耗');
  fireEvent.click(screen.getByText('冻结与待复核'));
  await waitFor(() => expect(api.request).toHaveBeenLastCalledWith('/api/tenants/10/points/report',
    expect.objectContaining({ params: expect.objectContaining({ state: 'FROZEN', from: undefined, mine: false }) })));
  fireEvent.click(await screen.findByText(/查看复核/));
  expect(await screen.findByRole('alert')).toHaveTextContent('执行记录已变更');
  expect(screen.queryByText('复核操作')).toBeNull();
  fireEvent.click(screen.getByText('复核记录'));
  expect(await screen.findByText('保留冻结')).toBeInTheDocument();
  api.tenant = 20;
  view.rerender(<PointsReport />);
  await waitFor(() => expect(api.request).toHaveBeenLastCalledWith('/api/tenants/20/points/report', expect.anything()));
  expect(screen.queryByText('保留冻结')).toBeNull();
  expect(screen.queryByText('复核记录')).toBeNull();
  expect(screen.queryByText('团队消耗')).toBeNull();
});
