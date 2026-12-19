import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import PointsReport from './PointsReport';

const api = vi.hoisted(() => ({ request: vi.fn(), tenant: 10, detail: vi.fn(), review: vi.fn(), admin: true }));
beforeEach(() => {
  vi.resetAllMocks();
  api.tenant = 10;
  api.admin = true;
});
vi.mock('@umijs/max', () => ({
  request: api.request, useAccess: () => ({ canViewProductionTasks: true, canReviewScriptSettlement: api.admin }),
  useModel: () => ({ initialState: { currentTenantId: api.tenant } }),
}));
vi.mock('../tasks/service', () => ({ taskDetail: api.detail, reviewScriptSettlement: api.review }));
vi.mock('../tasks/ScriptTaskRecovery', () => ({ default: () => <div>复核操作</div> }));

async function openFrozen() {
  const rows = Array.from({ length: 10 }, (_, i) => ({
    task: i === 7 ? undefined : i + 1, execution: 100 + i, scene: i === 7 ? '视频' : '剧本解析',
    status: i === 8 ? 'RESERVED' : 'SETTLEMENT_REVIEW_REQUIRED', spent: 1, frozen: i === 9 ? 0 : 1.25,
  }));
  api.request.mockResolvedValue({ data: { team: true, groups: [], rows, total: rows.length } });
  const view = render(<PointsReport />);
  await screen.findByText('团队消耗');
  fireEvent.click(screen.getByText('冻结与待复核'));
  await screen.findByText(/任务明细 · 冻结与待复核/);
  return view;
}

function detail(id: number, reason = 'RELEASE', version = 11) {
  return { taskKey: `SCRIPT_ANALYSIS:${id}`, scriptRecovery: { executionId: 99 + id,
    settlement: { status: 'SETTLEMENT_REVIEW_REQUIRED', reason, canReview: true, frozenPoints: 1.25, version } } };
}

it('previews only exempt calls, rechecks before each release and distinguishes uncertain writes', async () => {
  await openFrozen();
  expect(await screen.findByLabelText('选择执行 #108')).toBeDisabled();
  expect(screen.getByLabelText('选择执行 #109')).toBeDisabled();
  api.detail.mockImplementation(async (_, key: string) => {
    const id = Number(key.split(':')[1]);
    const result = detail(id, id === 2 ? 'SETTLE' : id === 3 ? 'USAGE_UNVERIFIED' : 'RELEASE');
    if (id === 4) result.scriptRecovery.executionId++;
    if (id === 5) result.scriptRecovery.settlement.canReview = false;
    if (id === 6 && api.review.mock.calls.length) result.scriptRecovery.settlement.version++;
    return result;
  });
  api.review.mockResolvedValueOnce({ taskKey: 'SCRIPT_ANALYSIS:1', scriptRecovery: {
    executionId: 100, settlement: { status: 'RELEASED', frozenPoints: 0 },
  } }).mockRejectedValueOnce(new Error('timeout'));
  fireEvent.click(screen.getAllByRole('checkbox')[0]);
  fireEvent.click(screen.getByText('批量复核解冻'));
  await screen.findByText('可解冻 3 笔，共 3.75 积分，跳过 5 笔');
  expect(api.review).not.toHaveBeenCalled();
  expect(screen.getByRole('button', { name: '确认解冻' })).toBeDisabled();
  fireEvent.change(screen.getByLabelText('批量复核原因'), { target: { value: '核对免计' } });
  fireEvent.click(screen.getByRole('button', { name: '确认解冻' }));
  await screen.findByText('已解冻 1 笔，跳过 6 笔，待核实 1 笔');
  expect(api.review.mock.calls).toEqual([1, 7].map(id => [10, `SCRIPT_ANALYSIS:${id}`, {
    executionId: 99 + id, version: 11, action: 'RELEASE', note: '批量解冻：核对免计',
  }]));
  fireEvent.click(screen.getByText('完成并刷新'));
  await waitFor(() => expect(api.request).toHaveBeenCalledTimes(3));
  expect(await screen.findByLabelText('选择执行 #100')).not.toBeChecked();
});

it('stops a pending preview on team switch and hides batch actions without permission', async () => {
  const view = await openFrozen();
  api.detail.mockImplementation(() => new Promise(() => {}));
  fireEvent.click(await screen.findByLabelText('选择执行 #100'));
  fireEvent.click(screen.getByText('批量复核解冻'));
  await screen.findByText('正在复核 0/1 笔');
  api.tenant = 20;
  api.admin = false;
  view.rerender(<PointsReport />);
  expect(api.detail.mock.calls[0][2].aborted).toBe(true);
  await screen.findByText('团队消耗');
  fireEvent.click(screen.getByText('冻结与待复核'));
  await screen.findByText(/任务明细 · 冻结与待复核/);
  expect(screen.queryByText('批量复核解冻')).toBeNull();
  expect(api.review).not.toHaveBeenCalled();
});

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
