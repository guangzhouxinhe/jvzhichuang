import { recordedPointEstimates } from '@root/tests/mockPointEstimate';
import '@testing-library/jest-dom/vitest';
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import Tasks from '.';

const mocks = vi.hoisted(() => ({
  list: vi.fn(),
  summary: vi.fn(),
  detail: vi.fn(),
  content: vi.fn(),
  contentSection: vi.fn(),
  contentItems: vi.fn(),
  children: vi.fn(),
  control: vi.fn(),
  previewDispatch: vi.fn(),
  controlDispatch: vi.fn(),
  tenantId: 1,
}));
vi.mock('@umijs/max', () => ({
  useModel: () => ({ initialState: { currentTenantId: mocks.tenantId } }),
  history: { push: vi.fn() },
}));
vi.mock('@ant-design/pro-components', async () => {
  const React = await import('react');
  return {
    PageContainer: ({ children }: { children: React.ReactNode }) => React.createElement('div', null, children),
    ProTable: ({ columns = [], dataSource = [] }: { columns?: any[]; dataSource?: any[] }) => React.createElement(
      'div',
      null,
      dataSource.map((row) => React.createElement('div', { key: row.taskKey }, columns[0]?.render?.(undefined, row))),
    ),
  };
});
vi.mock('./service', () => ({
  listTasks: mocks.list,
  taskSummary: mocks.summary,
  taskDetail: mocks.detail,
  taskContent: mocks.content,
  taskContentSection: mocks.contentSection,
  taskContentItems: mocks.contentItems,
  taskChildren: mocks.children,
  controlTask: mocks.control,
  previewScriptDispatch: mocks.previewDispatch,
  controlScriptDispatch: mocks.controlDispatch,
}));
beforeEach(() => {
  vi.clearAllMocks();
  mocks.tenantId = 1;
  window.history.replaceState({}, '', '/tasks');
  mocks.list.mockResolvedValue({
    items: [
      {
        taskKey: 'REVIEW:1',
        type: 'REVIEW',
        title: '审核任务一',
        statusGroup: 'SUCCEEDED',
        createdAt: '2026-09-12',
        childCounts: { total: 0 },
        allowedActions: [],
      },
    ],
    total: 1,
    page: 1,
    pageSize: 20,
    canViewTeamTasks: false,
  });
  mocks.summary.mockResolvedValue({ total: 1, counts: { SUCCEEDED: 1 } });
  mocks.content.mockResolvedValue({ schemaVersion: 1, taskKey: 'REVIEW:1', contentRevision: '1', sections: [] });
  mocks.contentSection.mockResolvedValue({ text: '完整保存的提示词', hasMore: false });
  mocks.contentItems.mockResolvedValue({ items: [{ id: 2, url: '/result-2.png' }], page: 2, pageSize: 20, hasMore: false });
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.restoreAllMocks();
});

it('shows paused dispatch separately from successful analysis and previews a resume before posting', async () => {
  const task = {
    taskKey: 'SCRIPT_ANALYSIS:20', type: 'SCRIPT_ANALYSIS', title: '剧本解析示例',
    statusGroup: 'SUCCEEDED', childCounts: { total: 0 }, allowedActions: [],
    scriptRecovery: {
      executionId: 30,
      analysis: { status: 'COMPLETED', progress: 100, normalizationStatus: 'SUCCEEDED', recognized: 70, total: 70 },
      settlement: { status: 'SETTLEMENT_REVIEW_REQUIRED', reason: 'USAGE_UNVERIFIED', frozenPoints: 12, settledPoints: 0,
        recordedCalls: 9, confirmedCalls: 8, unverifiedAttempts: 0, canReview: false },
      dispatch: { status: 'PAUSED', total: 70, pending: 70, dispatched: 0, generationFailed: 0, protectedCount: 0,
        dispatchFailed: 0, blockedFunds: 0, deferred: 0, inFlight: 0, version: 90, controlRevision: 7,
        reason: '人工暂缓', operator: '管理员', canControl: true },
    },
  };
  mocks.list.mockResolvedValue({ items: [task], total: 1 });
  mocks.detail.mockResolvedValue(task);
  mocks.previewDispatch.mockResolvedValue({ episodes: 70, estimatedPoints: 23 });
  mocks.controlDispatch.mockResolvedValue(task);
  render(<Tasks />);
  fireEvent.click(await screen.findByText('剧本解析示例'));
  expect(await screen.findByText('管理员暂停')).toBeInTheDocument();
  expect(screen.getByText('待复核 · 用量未核实')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '复核积分' })).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '恢复派发' }));
  expect(await screen.findByText(/预计影响 70 集，预计消耗 23 积分/)).toBeInTheDocument();
  expect(mocks.controlDispatch).not.toHaveBeenCalled();
  fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '可以继续' } });
  fireEvent.click(screen.getByRole('button', { name: '恢复自动分镜' }));
  await waitFor(() => expect(mocks.controlDispatch).toHaveBeenCalledWith(
    1, 'SCRIPT_ANALYSIS:20', { version: 90, revision: 7, paused: false, reason: '可以继续' },
  ));
});
it('loads mine without fetching every row detail and hides team scope for members', async () => {
  render(<Tasks />);
  expect(await screen.findByText('审核任务一')).toBeInTheDocument();
  expect(
    screen.queryByRole('tab', { name: '团队任务' }),
  ).not.toBeInTheDocument();
  expect(mocks.detail).not.toHaveBeenCalled();
  expect(mocks.list.mock.calls[0][1].scope).toBe('mine');
});
it('keeps task result video resources absent until play and releases them on drawer close', async () => {
  mocks.detail.mockResolvedValue({
    taskKey: 'REVIEW:1',
    title: '视频任务',
    childCounts: { total: 0 },
    allowedActions: [],
    statusGroup: 'SUCCEEDED',
  });
  mocks.content.mockResolvedValue({
    schemaVersion: 1,
    taskKey: 'REVIEW:1',
    contentRevision: '1',
    sections: [
      {
        key: 'videos',
        title: '视频结果',
        kind: 'VIDEO',
        availability: 'AVAILABLE',
        fields: [],
        items: [
          {
            id: 1,
            url: '/api/video-results/1/file',
            thumbnailUrl: '/cover.png',
            downloadUrl: '/api/video-results/1/download-file',
            downloadSource: { kind: 'VIDEO', projectId: 1, id: 1 },
          },
        ],
        hasMore: false,
      },
    ],
  });
  const view = render(<Tasks />);
  fireEvent.click(await screen.findByText('审核任务一'));
  await screen.findByText('视频结果');
  expect(screen.getByRole('button', { name: '下载' })).toBeInTheDocument();
  expect(view.baseElement.querySelector('video,source')).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '播放视频结果 1' }));
  const video = view.baseElement.querySelector('video');
  expect(video).toHaveAttribute('src', '/api/video-results/1/file');
  fireEvent.click(screen.getByRole('button', { name: 'Close' }));
  expect(video).not.toHaveAttribute('src');
});
it('loads just the selected detail and persists selection', async () => {
  mocks.detail.mockResolvedValue({
    taskKey: 'REVIEW:1',
    title: '任务详情内容',
    childCounts: { total: 0 },
    allowedActions: [],
    statusGroup: 'SUCCEEDED',
  });
  render(<Tasks />);
  fireEvent.click(await screen.findByText('审核任务一'));
  await waitFor(() =>
    expect(mocks.detail).toHaveBeenCalledWith(1, 'REVIEW:1', expect.anything()),
  );
  expect(mocks.children).not.toHaveBeenCalled();
  expect(window.location.search).toContain('task=REVIEW');
});
it('keeps the batch parent and child page when opening a child task', async () => {
  window.history.replaceState({}, '', '/tasks?task=VIDEO_DECOMPOSITION:1&childPage=2');
  mocks.detail.mockImplementation((_tenant, key) => Promise.resolve(
    key === 'VIDEO_DECOMPOSITION:1'
      ? { taskKey: key, title: '视频批次', childCounts: { total: 21 }, allowedActions: [], statusGroup: 'SUCCEEDED' }
      : { taskKey: key, title: '第 21 集', childCounts: { total: 0 }, allowedActions: [], statusGroup: 'SUCCEEDED' },
  ));
  mocks.children.mockResolvedValue({ items: [{ taskKey: 'VIDEO_EPISODE:21', title: '第 21 集', childCounts: { total: 0 }, allowedActions: [], statusGroup: 'SUCCEEDED' }], total: 21 });
  render(<Tasks />);
  fireEvent.click(await screen.findByText('第 21 集'));
  await waitFor(() => expect(mocks.detail).toHaveBeenCalledWith(1, 'VIDEO_EPISODE:21', expect.anything()));
  expect(window.location.search).toContain('parent=VIDEO_DECOMPOSITION%3A1');
  expect(window.location.search).toContain('childPage=2');
  expect(await screen.findByRole('button', { name: '返回批次' })).toBeInTheDocument();
});
it('submits filters only after the query command', async () => {
  render(<Tasks />);
  await screen.findByText('审核任务一');
  expect(mocks.list).toHaveBeenCalledTimes(1);
  fireEvent.change(screen.getByLabelText('项目编号'), { target: { value: '7' } });
  expect(mocks.list).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole('button', { name: /查\s*询/ }));
  await waitFor(() => expect(mocks.list).toHaveBeenLastCalledWith(1, expect.objectContaining({ projectId: '7', page: 1 }), expect.anything()));
});
it('reveals advanced filters without applying drafts until Query', async () => {
  render(<Tasks />);
  await screen.findByText('审核任务一');
  expect(screen.queryByLabelText('开始时间')).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '更多' }));
  expect(screen.getByRole('button', { name: '更多' })).toHaveAttribute('aria-expanded', 'true');
  fireEvent.change(screen.getByLabelText('开始时间'), { target: { value: '2026-11-01T09:00' } });
  expect(mocks.list).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole('button', { name: /查\s*询/ }));
  await waitFor(() => expect(mocks.list).toHaveBeenLastCalledWith(1, expect.objectContaining({ createdFrom: '2026-11-01T09:00', page: 1 }), expect.anything()));
  expect(screen.getAllByRole('button', { name: /刷\s*新/ })).toHaveLength(1);
});
it('restores advanced filters from the URL and summarizes across statuses', async () => {
  window.history.replaceState({}, '', '/tasks?scope=mine&page=2&pageSize=50&statusGroup=PARTIAL&createdFrom=2026-11-01T09%3A00');
  render(<Tasks />);
  await screen.findByText('审核任务一');
  expect(screen.getByRole('button', { name: '更多' })).toHaveAttribute('aria-expanded', 'true');
  expect(screen.getByLabelText('开始时间')).toHaveValue('2026-11-01T09:00');
  expect(mocks.list).toHaveBeenLastCalledWith(1, expect.objectContaining({ statusGroup: 'PARTIAL', page: 2, pageSize: 50 }), expect.anything());
  expect(mocks.summary).toHaveBeenLastCalledWith(1, expect.objectContaining({ statusGroup: undefined, createdFrom: '2026-11-01T09:00' }), expect.anything());
});
it('filters by status while retaining applied filters and deferring unrelated drafts', async () => {
  window.history.replaceState({}, '', '/tasks?scope=team&page=3&pageSize=50&projectId=7');
  mocks.list.mockResolvedValue({ items: [], total: 8, page: 3, pageSize: 50, canViewTeamTasks: true });
  mocks.summary.mockResolvedValue({ total: 8, counts: { SUCCEEDED: 5, FAILED: 3 } });
  render(<Tasks />);
  await screen.findByRole('tab', { name: '团队任务' });
  fireEvent.change(screen.getByLabelText('项目编号'), { target: { value: '9' } });
  fireEvent.click(await screen.findByRole('button', { name: '失败 3' }));
  await waitFor(() => expect(mocks.list).toHaveBeenLastCalledWith(1, expect.objectContaining({ scope: 'team', statusGroup: 'FAILED', projectId: '7', page: 1, pageSize: 50 }), expect.anything()));
  fireEvent.click(screen.getByRole('button', { name: /查\s*询/ }));
  await waitFor(() => expect(mocks.list).toHaveBeenLastCalledWith(1, expect.objectContaining({ statusGroup: 'FAILED', projectId: '9' }), expect.anything()));
});
it('keeps existing task actions in the drawer footer', async () => {
  mocks.detail.mockResolvedValue({ taskKey: 'REVIEW:1', type: 'REVIEW', title: '任务详情内容', statusGroup: 'QUEUED', childCounts: { total: 0 }, allowedActions: ['CANCEL'], destination: '/script-review-library' });
  render(<Tasks />);
  fireEvent.click(await screen.findByText('审核任务一'));
  const cancel = await screen.findByRole('button', { name: '取消任务' });
  expect(cancel.closest('.ant-drawer-footer')).not.toBeNull();
  expect(screen.getByRole('button', { name: '返回业务' }).closest('.ant-drawer-footer')).not.toBeNull();
  expect(mocks.control).not.toHaveBeenCalled();
});
it('loads content only for the open task and renders its saved sections', async () => {
  mocks.detail.mockResolvedValue({
    taskKey: 'REVIEW:1', title: '任务详情内容', childCounts: { total: 0 }, allowedActions: [], statusGroup: 'SUCCEEDED',
  });
  mocks.content.mockResolvedValue({
    schemaVersion: 1,
    taskKey: 'REVIEW:1',
    contentRevision: '1',
    sections: [
      { key: 'submission', title: '本次提交', kind: 'TEXT', availability: 'AVAILABLE', sourceVersion: 'REVIEW:1@2026-09-12', preview: '保存的提示词', fields: [], items: [], hasMore: false },
      { key: 'results', title: '生成结果', kind: 'IMAGE', availability: 'AVAILABLE', fields: [], items: [{ id: 1, url: '/result.png' }], hasMore: true },
    ],
  });
  render(<Tasks />);
  expect(mocks.content).not.toHaveBeenCalled();
  fireEvent.click(await screen.findByText('审核任务一'));
  await waitFor(() => expect(mocks.content).toHaveBeenCalledWith(1, 'REVIEW:1', expect.anything()));
  expect(await screen.findByText('保存的提示词')).toBeInTheDocument();
  expect(screen.getByText('来源版本：剧本审核 #1 · 2026-09-12')).toBeInTheDocument();
  expect(screen.getByText('生成结果')).toBeInTheDocument();
  expect(screen.getByAltText('生成结果 1')).not.toHaveAttribute(
    'src',
    '/result.png',
  );
  expect(screen.getByText('仅展示前 20 项结果。')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '复制全文' })).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '加载更多结果' }));
  await waitFor(() => expect(mocks.contentItems).toHaveBeenCalledWith(1, 'REVIEW:1', 'results', 2, 20));
});
it('loads the full text only after the user asks to copy a truncated preview', async () => {
  mocks.contentSection.mockImplementation((_tenant, _task, _section, offset) => Promise.resolve(offset === 5 ? { text: '后续正文', hasMore: false } : { text: '完整保存的提示词', hasMore: false }));
  mocks.detail.mockResolvedValue({
    taskKey: 'REVIEW:1', title: '任务详情内容', childCounts: { total: 0 }, allowedActions: [], statusGroup: 'SUCCEEDED',
  });
  mocks.content.mockResolvedValue({
    schemaVersion: 1,
    taskKey: 'REVIEW:1',
    contentRevision: '1',
    sections: [{ key: 'submission', title: '本次提交', kind: 'TEXT', availability: 'AVAILABLE', preview: '截断提示词', fields: [], items: [], hasMore: true }],
  });
  render(<Tasks />);
  fireEvent.click(await screen.findByText('审核任务一'));
  fireEvent.click(await screen.findByRole('button', { name: '继续展开' }));
  expect(await screen.findByText(/截断提示词后续正文/)).toBeInTheDocument();
  expect(mocks.contentSection).toHaveBeenCalledWith(1, 'REVIEW:1', 'submission', 5, expect.anything());
  fireEvent.click(await screen.findByRole('button', { name: '复制全文' }));
  await waitFor(() => expect(mocks.contentSection).toHaveBeenCalledWith(1, 'REVIEW:1', 'submission', 0, expect.anything()));
  const signal = mocks.contentSection.mock.calls.at(-1)?.[4] as AbortSignal;
  fireEvent.click(screen.getByRole('button', { name: 'Close' }));
  expect(signal.aborted).toBe(true);
});
it('removes loaded content when the refreshed task becomes restricted', async () => {
  mocks.detail.mockResolvedValue({
    taskKey: 'REVIEW:1', title: '任务详情内容', childCounts: { total: 0 }, allowedActions: [], statusGroup: 'SUCCEEDED', restricted: true,
  });
  mocks.content.mockResolvedValue({
    schemaVersion: 1, taskKey: 'REVIEW:1', contentRevision: '1',
    sections: [{ key: 'submission', title: '本次提交', kind: 'TEXT', availability: 'AVAILABLE', preview: '已撤销内容', fields: [], items: [], hasMore: false }],
  });
  render(<Tasks />);
  fireEvent.click(await screen.findByText('审核任务一'));
  expect(await screen.findByText('无权查看此任务内容')).toBeInTheDocument();
  expect(screen.queryByText('已撤销内容')).not.toBeInTheDocument();
});
it('rejects team URL errors without falling back to a wider or different query', async () => {
  window.history.replaceState({}, '', '/tasks?scope=team');
  mocks.list.mockRejectedValue(new Error('无权访问团队任务'));
  render(<Tasks />);
  expect(await screen.findByText('无权访问团队任务')).toBeInTheDocument();
  expect(mocks.list.mock.calls.every((call) => call[1].scope === 'team')).toBe(
    true,
  );
});

it('restores deep links and page size, and exposes the server-authorized team tab', async () => {
  window.history.replaceState(
    {},
    '',
    '/tasks?scope=team&page=2&pageSize=50&task=REVIEW:1',
  );
  mocks.list.mockResolvedValue({ items: [], total: 0, canViewTeamTasks: true });
  mocks.detail.mockResolvedValue({
    taskKey: 'REVIEW:1',
    title: '深链接任务',
    statusGroup: 'SUCCEEDED',
    childCounts: { total: 0 },
    allowedActions: ['OPEN'],
  });
  render(<Tasks />);
  expect(await screen.findByText('深链接任务')).toBeInTheDocument();
  expect(screen.getByRole('tab', { name: '团队任务' })).toBeInTheDocument();
  expect(mocks.list.mock.calls[0][1]).toMatchObject({
    scope: 'team',
    page: 2,
    pageSize: 50,
  });
  expect(
    screen.queryByRole('button', { name: '取消任务' }),
  ).not.toBeInTheDocument();
});

it('discards old team responses and selection even when the transport ignores abort', async () => {
  let resolveOld: (value: unknown) => void = () => {};
  mocks.list.mockImplementationOnce(
    () =>
      new Promise((resolve) => {
        resolveOld = resolve;
      }),
  );
  const view = render(<Tasks />);
  const oldSignal = mocks.list.mock.calls[0][2];
  mocks.tenantId = 2;
  mocks.list.mockResolvedValue({
    items: [],
    total: 0,
    canViewTeamTasks: false,
  });
  view.rerender(<Tasks />);
  await waitFor(() =>
    expect(mocks.list).toHaveBeenCalledWith(
      2,
      expect.objectContaining({ scope: 'mine' }),
      expect.anything(),
    ),
  );
  await act(async () =>
    resolveOld({
      items: [{ taskKey: 'REVIEW:9', title: '旧团队机密' }],
      total: 1,
    }),
  );
  expect(oldSignal.aborted).toBe(true);
  expect(screen.queryByText('旧团队机密')).not.toBeInTheDocument();
});

it('polls active results, stops after terminal state, and clears requests on exit', async () => {
  vi.useFakeTimers();
  const page = (state: string) => ({
    items: [{ taskKey: 'REVIEW:1', title: '轮询任务', statusGroup: state }],
    total: 1,
  });
  mocks.list
    .mockResolvedValueOnce(page('RUNNING'))
    .mockResolvedValue(page('SUCCEEDED'));
  const view = render(<Tasks />);
  await act(async () => {});
  expect(mocks.list).toHaveBeenCalledTimes(1);
  const visibility = vi
    .spyOn(document, 'visibilityState', 'get')
    .mockReturnValue('hidden');
  await act(async () => {
    await vi.advanceTimersByTimeAsync(5000);
  });
  expect(mocks.list).toHaveBeenCalledTimes(1);
  visibility.mockReturnValue('visible');
  await act(async () => {
    await vi.advanceTimersByTimeAsync(5000);
  });
  expect(mocks.list).toHaveBeenCalledTimes(2);
  await act(async () => {
    await vi.advanceTimersByTimeAsync(15000);
  });
  expect(mocks.list).toHaveBeenCalledTimes(2);
  view.unmount();
  expect(mocks.list.mock.calls[1][2].aborted).toBe(true);
});

it('reloads open content when an active task becomes terminal', async () => {
  vi.useFakeTimers();
  window.history.replaceState({}, '', '/tasks?task=REVIEW:1');
  const detail = (statusGroup: string) => ({ taskKey: 'REVIEW:1', title: '轮询详情', statusGroup, childCounts: { total: 0 }, allowedActions: [] });
  mocks.detail.mockResolvedValueOnce(detail('RUNNING')).mockResolvedValue(detail('SUCCEEDED'));
  render(<Tasks />);
  await act(async () => {});
  expect(mocks.content).toHaveBeenCalledTimes(1);
  await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
  await act(async () => {});
  expect(mocks.content).toHaveBeenCalledTimes(2);
});

it('reuses regeneration idempotency after a lost response', async () => {
  window.history.replaceState({}, '', '/tasks?task=IMAGE:1');
  mocks.detail.mockResolvedValue({
    taskKey: 'IMAGE:1',
    title: '图片任务',
    statusGroup: 'SUCCEEDED',
    childCounts: { total: 0 },
    allowedActions: ['REGENERATE'],
  });
  mocks.control
    .mockRejectedValueOnce(new Error('连接中断'))
    .mockResolvedValue({ taskKey: 'IMAGE:2' });
  render(<Tasks />);
  fireEvent.click(await screen.findByRole('button', { name: '重新生成' }));
  await screen.findByText('连接中断');
  fireEvent.click(await screen.findByRole('button', { name: /重新生成/ }));
  await waitFor(() => expect(mocks.control).toHaveBeenCalledTimes(2));
  expect(mocks.control.mock.calls[0][3]).toBe(mocks.control.mock.calls[1][3]);
});

it('controls free creations and follows the newly created task with audio references', async () => {
  window.history.replaceState({}, '', '/tasks?task=FREE_CREATION:12');
  mocks.detail.mockImplementation(async (_tenant, key) => ({
    taskKey: key, type: 'FREE_CREATION', title: key === 'FREE_CREATION:12' ? '失败创作' : '重试创作',
    statusGroup: key === 'FREE_CREATION:12' ? 'FAILED' : 'QUEUED', childCounts: { total: 0 },
    allowedActions: key === 'FREE_CREATION:12' ? ['RETRY'] : ['CANCEL'],
  }));
  mocks.content.mockResolvedValue({ schemaVersion: 1, taskKey: 'FREE_CREATION:12', contentRevision: '1', sections: [{
    key: 'references-AUDIO', title: '参考音频', kind: 'AUDIO', availability: 'AVAILABLE', fields: [], hasMore: false,
    items: [{ id: 7, fileName: '声音参考', url: '/signed/audio', downloadUrl: '/signed/download' }],
  }] });
  mocks.control.mockResolvedValue({ taskKey: 'FREE_CREATION:13' });
  render(<Tasks />);
  const audio = await screen.findByLabelText('声音参考');
  expect(audio).toHaveAttribute('preload', 'none');
  fireEvent.click(await screen.findByRole('button', { name: /重\s*试/ }));
  await screen.findByRole('button', { name: '取消任务' });
  expect(mocks.control).toHaveBeenCalledWith(1, 'FREE_CREATION:12', 'RETRY', expect.any(String));
  expect(new URLSearchParams(window.location.search).get('task')).toBe('FREE_CREATION:13');
});

it('shows subtitle erasure content and retries the same task from the task center', async () => {
  window.history.replaceState({}, '', '/tasks?task=SUBTITLE_ERASE:4');
  mocks.detail.mockResolvedValue({ taskKey: 'SUBTITLE_ERASE:4', type: 'SUBTITLE_ERASE', title: '字幕擦除 #4', statusGroup: 'FAILED',
    childCounts: { total: 0 }, allowedActions: ['RETRY'], destination: '/projects/1/production-workbench/storyboard?episodeNo=1&storyboardId=3' });
  mocks.content.mockResolvedValue({ schemaVersion: 1, taskKey: 'SUBTITLE_ERASE:4', contentRevision: '1', sections: [{
    key: 'results', title: '擦除结果', kind: 'VIDEO', availability: 'AVAILABLE', fields: [], hasMore: false,
    items: [{ id: 33, url: '/api/projects/1/ai-video-results/33/playback', width: 720, height: 1280 }],
  }] });
  mocks.control.mockResolvedValue({ taskKey: 'SUBTITLE_ERASE:4' });
  render(<Tasks />); await screen.findByText('擦除结果');
  fireEvent.click(await screen.findByRole('button', { name: /重\s*试/ }));
  await waitFor(() => expect(mocks.control).toHaveBeenCalledWith(1, 'SUBTITLE_ERASE:4', 'RETRY', expect.any(String)));
});

it('shows saved references, translated settings and the task overview', async () => {
  mocks.detail.mockResolvedValue({
    taskKey: 'VIDEO:46', type: 'VIDEO', title: '视频生成 #46', projectName: '测试项目', creatorName: '张三',
    childCounts: { total: 0 }, allowedActions: [], statusGroup: 'SUCCEEDED', phase: 'SUCCEEDED',
    createdAt: '2026-10-26T16:48:05',
  });
  mocks.content.mockResolvedValue({ schemaVersion: 1, taskKey: 'VIDEO:46', contentRevision: '1', sections: [
    { key: 'settings', title: '生成设置', kind: 'FIELDS', availability: 'AVAILABLE',
      fields: [{ label: '服务商', value: 'VOLCENGINE_ARK' }, { label: '运动强度', value: 'MEDIUM' },
        { label: '镜头运动', value: 'PAN' }, { label: '生成音频', value: 'true' }], items: [], hasMore: false },
    { key: 'references', title: '参考素材', kind: 'IMAGE', availability: 'AVAILABLE',
      sourceVersion: 'VIDEO:46@2026-10-26T16:48:05', fields: [], hasMore: false, items: [
        { id: 1, mediaType: 'IMAGE', displayName: '王大山 / 默认形态', role: 'reference_image', thumbnailUrl: '/api/image/thumbnail', url: '/api/image/display' },
        { id: 2, mediaType: 'VIDEO', displayName: '动作参考', role: 'reference_video', url: '/api/video/playback' },
        { id: 3, mediaType: 'AUDIO', displayName: '角色音色', role: 'reference_audio', url: '/api/audio/playback' },
      ] },
  ] });
  render(<Tasks />);
  fireEvent.click(await screen.findByText('审核任务一'));
  expect(await screen.findByText('王大山 / 默认形态')).toBeInTheDocument();
  expect(screen.getByText('动作参考')).toBeInTheDocument();
  expect(screen.getByText('角色音色')).toBeInTheDocument();
  expect(screen.getByAltText('参考素材 1')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '播放参考素材 2' })).toBeInTheDocument();
  expect(screen.getByLabelText('角色音色')).toHaveAttribute('preload', 'none');
  expect(screen.getByText('火山引擎')).toBeInTheDocument();
  expect(screen.getByText('中')).toBeInTheDocument();
  expect(screen.getByText('平移')).toBeInTheDocument();
  expect(screen.getByText('是')).toBeInTheDocument();
  expect(screen.getByText('参考图片')).toBeInTheDocument();
  expect(screen.getByText('来源版本：视频生成 #46 · 2026-10-26 16:48:05')).toBeInTheDocument();
  expect(document.querySelector('.ant-descriptions-bordered')).toBeInTheDocument();
  expect(screen.getByRole('region', { name: '任务信息' })).toHaveTextContent('测试项目');
  expect(screen.getByRole('region', { name: '任务信息' })).toHaveTextContent('张三');
  for (const value of ['VOLCENGINE_ARK', 'MEDIUM', 'PAN', 'SUCCEEDED', 'reference_image']) {
    expect(screen.queryByText(value)).not.toBeInTheDocument();
  }
  expect(screen.queryByRole('link', { name: '下载' })).not.toBeInTheDocument();
});

it.each(['VIRTUAL_AVATAR', 'SUBTITLE_ERASE'])('retries %s without requesting an unsupported point estimate', async (type) => {
  const taskKey = `${type}:9`;
  window.history.replaceState({}, '', `/tasks?task=${taskKey}`);
  mocks.detail.mockResolvedValue({ taskKey, type, title: '免费素材处理', statusGroup: 'FAILED', childCounts: { total: 0 }, allowedActions: ['RETRY'] });
  mocks.control.mockResolvedValue({ taskKey });
  render(<Tasks />);
  const retry = await screen.findByRole('button', { name: /重\s*试/ });
  expect(recordedPointEstimates().at(-1)?.operations).toEqual([]);
  expect(retry).toBeEnabled();
  fireEvent.click(retry);
  await waitFor(() => expect(mocks.control).toHaveBeenCalledWith(1, taskKey, 'RETRY', expect.any(String)));
});

it('continues estimating points for paid task retries', async () => {
  window.history.replaceState({}, '', '/tasks?task=REVIEW:1');
  mocks.detail.mockResolvedValue({ taskKey: 'REVIEW:1', type: 'REVIEW', title: '审核重试', statusGroup: 'FAILED', childCounts: { total: 0 }, allowedActions: ['RETRY'] });
  render(<Tasks />);
  await screen.findByRole('button', { name: /重\s*试/ });
  expect(recordedPointEstimates().at(-1)?.operations).toEqual([{ url: '/api/tenants/1/production-tasks/REVIEW%3A1/retry' }]);
});
