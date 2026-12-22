import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { PromptAssistantProvider, usePromptAssistant } from './PromptAssistant';
import type { StoryboardPromptDocument } from './service';

const mocks = vi.hoisted(() => ({ request: vi.fn(), apply: vi.fn() }));
const source: StoryboardPromptDocument = { version: 3, nodes: [
  { type: 'text', text: '原提示词' },
  { type: 'mention', mediaType: 'IMAGE', sourceType: 'STORYBOARD_FIRST_FRAME', sourceId: 1, displayName: '参考首帧' },
  { type: 'duration', shotId: 'shot-a', seconds: 9 },
  { type: 'dialogue', shotId: 'shot-a', kind: 'DIALOGUE', text: '请等一下。' },
] };
vi.mock('@umijs/max', () => ({ request: mocks.request }));
let current = source;
let revision = 'v1';
function Trigger({ selected = false, canEdit = true }) {
  const open = usePromptAssistant();
  return <button type="button" onClick={() => open({ id: 1, shotNo: 2, canEdit, videoModelId: 7,
    selection: selected ? { start: 0, end: 1 } : undefined,
    read: () => current, editVersion: () => revision, apply: mocks.apply })}>打开助手</button>;
}
const candidate: StoryboardPromptDocument = { version: 3, nodes: [{ type: 'text', text: '新提示词' }, ...source.nodes.slice(1)] };
const version = { id: 9, document: candidate, initial: source, author: '张三', createdAt: '2026-12-22 10:00',
  instruction: '增强氛围', kind: 'DRAFT', requirements: ['保留原话'], ranges: [{ start: 0, end: 1 }], notes: [], questions: [] };
beforeEach(() => {
  vi.clearAllMocks();
  current = source;
  revision = 'v1';
  mocks.apply.mockImplementation(async document => { current = document; revision += '1'; return true; });
  mocks.request.mockImplementation((url: string, options?: { method?: string; data?: object }) => Promise.resolve({ data:
    url.endsWith('/history') ? options?.method === 'POST' ? { ...version, ...options.data, id: 11 } : [version] :
    options?.method === 'POST' ? { id: 9 } : url.endsWith('/9') ? { status: 'SUCCEEDED', version: { ...version, ranges: [] } }
      : { models: [{ id: 5, name: '文本模型' }], defaultModelId: 5 } }));
});
async function openAssistant() {
  render(<PromptAssistantProvider projectId={3}><Trigger /></PromptAssistantProvider>);
  fireEvent.click(screen.getByText('打开助手'));
  await waitFor(() => expect(screen.getByLabelText('优化文本模型')).toBeEnabled());
}
function sendOptimization() {
  fireEvent.change(screen.getByLabelText('优化要求'), { target: { value: '增强氛围' } });
  fireEvent.click(screen.getByLabelText('发送优化要求'));
}
async function optimize() {
  await openAssistant();
  sendOptimization();
  return screen.findByRole('button', { name: '应用到提示词' });
}
it('shows only the Agent waiting bubble until the complete result and references are ready', async () => {
  const complete = Promise.withResolvers<{ data: { status: string; candidate: string } }>();
  const request = mocks.request.getMockImplementation();
  mocks.request.mockImplementation((url, options) => url.endsWith('/9') ? complete.promise : request?.(url, options));
  await openAssistant();
  expect(screen.queryByLabelText('优化 Skill')).not.toBeInTheDocument();
  expect(screen.queryByLabelText('优化引用')).not.toBeInTheDocument();
  sendOptimization();

  const sent = screen.getByRole('group', { name: '本次优化要求' });
  expect(sent).toHaveTextContent('增强氛围');
  expect(sent).not.toHaveTextContent('分镜提示词');
  expect(sent).not.toHaveTextContent('分镜原文');
  expect(await screen.findByRole('status', { name: 'Agent 正在生成' })).toBeVisible();
  expect(screen.queryByRole('textbox', { name: '当前提示词' })).not.toBeInTheDocument();
  expect(screen.queryByRole('textbox', { name: '优化结果' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '应用到提示词' })).not.toBeInTheDocument();

  complete.resolve({ data: { status: 'SUCCEEDED', candidate: '新提示词[[REF:0]][[REF:1]][[REF:2]]\n完整结尾' } });
  const result = await screen.findByRole('textbox', { name: '优化结果' });
  expect(result).toHaveTextContent('新提示词');
  expect(result).toHaveTextContent('完整结尾');
  expect(within(result).getByText('参考首帧')).toBeVisible();
  expect(screen.queryByRole('status', { name: 'Agent 正在生成' })).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '应用到提示词' })).toBeEnabled();
});
it('can leave the selection, follow up from the edited fragment and apply and undo both edits together', async () => {
  const request = mocks.request.getMockImplementation();
  const edited = { ...candidate, nodes: [{ type: 'text', text: '更好提示词' }, ...candidate.nodes.slice(1)] };
  const final = { ...edited, nodes: [...edited.nodes, { type: 'text', text: '推近' }] };
  let turn = 0;
  mocks.request.mockImplementation((url, options) => url.endsWith('/9') ? { data: { status: 'SUCCEEDED',
    version: turn++ ? { ...version, id: 10, document: final, ranges: [{ start: 8, end: 10 }] } : version } } : request?.(url, options));
  render(<PromptAssistantProvider projectId={3}><Trigger selected /></PromptAssistantProvider>);
  fireEvent.click(screen.getByText('打开助手'));
  await waitFor(() => expect(screen.getByLabelText('优化文本模型')).toBeEnabled());
  sendOptimization();
  const fragment = await screen.findByRole('textbox', { name: '本轮改动 1' });
  expect(fragment.textContent).toBe('新');
  expect(mocks.request.mock.calls[1][1].data).toEqual({ modelId: 5, videoModelId: 7, instruction: '增强氛围',
    selection: { start: 0, end: 1 }, document: source });
  fragment.textContent = '更好';
  fireEvent.input(fragment);
  fireEvent.click(screen.getByLabelText('取消选区'));
  sendOptimization();
  await waitFor(() => expect(screen.getByLabelText('本轮改动 1')).toHaveTextContent('推近'));
  expect(mocks.request.mock.calls[3][1].data).toEqual({ modelId: 5, videoModelId: 7, instruction: '增强氛围',
    parentId: 9, document: edited });
  fireEvent.click(screen.getByText('查看完整提示词'));
  expect(screen.getByLabelText('优化结果')).toHaveTextContent('更好提示词');
  expect(mocks.apply).not.toHaveBeenCalled();
  fireEvent.click(screen.getByText('应用到提示词'));
  fireEvent.click(await screen.findByText('撤销应用'));
  await waitFor(() => expect(mocks.apply.mock.calls).toEqual([[final], [source]]));
  await waitFor(() => expect(mocks.request.mock.calls.filter(([url]) => url.endsWith('/history')).map(([, opts]) => opts.data.kind)).toEqual(['APPLY', 'UNDO']));
});

it('tracks the edited selection across turns and unlocks the composer after a scope validation failure', async () => {
  const request = mocks.request.getMockImplementation();
  const message = '无法准确定位，请先选中需要优化的片段。';
  mocks.request.mockImplementation((url, options) => options?.data?.parentId === 9 ?
    Promise.reject({ response: { status: 400, data: { errorMessage: message } } }) :
    url.endsWith('/9') ? { data: { status: 'SUCCEEDED', version } } : request?.(url, options));
  render(<PromptAssistantProvider projectId={3}><Trigger selected /></PromptAssistantProvider>);
  fireEvent.click(screen.getByText('打开助手'));
  await waitFor(() => expect(screen.getByLabelText('优化文本模型')).toBeEnabled());
  sendOptimization();
  const fragment = await screen.findByLabelText('本轮改动 1');
  fragment.textContent = '更好';
  fireEvent.input(fragment);
  sendOptimization();
  expect(await screen.findByRole('alert')).toHaveTextContent(message);
  expect(mocks.request.mock.lastCall?.[1].data.selection).toEqual({ start: 0, end: 2 });
  expect(screen.getByLabelText('优化要求')).toBeEnabled();
  expect(screen.queryByText('重试原请求')).not.toBeInTheDocument();
});

it('retains the candidate if the editor revision changed, even for the same text', async () => {
  const apply = await optimize();
  revision = 'v2';
  fireEvent.click(apply);
  expect(await screen.findByRole('alert')).toHaveTextContent('未覆盖');
  expect(screen.getByLabelText('优化结果')).toHaveTextContent('新提示词');
  expect(mocks.apply).not.toHaveBeenCalled();
});

it('confirms two references against the original offsets in one free history request', async () => {
  const request = mocks.request.getMockImplementation();
  const questions = [{ question: '前两个字', start: 0, end: 2, options: [{ label: '引用甲', node: source.nodes[1] }] },
    { question: '末尾', start: 3, end: 4, options: [{ label: '引用乙', node: source.nodes[1] }] }];
  mocks.request.mockImplementation((url, options) => url.endsWith('/9') ? { data: { status: 'SUCCEEDED',
    version: { ...version, questions } } } : request?.(url, options));
  await optimize();
  fireEvent.click(screen.getByText('引用甲'));
  fireEvent.click(screen.getByText('引用乙'));
  fireEvent.click(screen.getByText('确认所选'));
  await waitFor(() => expect(screen.queryByText('确认所选')).not.toBeInTheDocument());
  expect(mocks.request.mock.calls.filter(([, options]) => options?.method === 'POST')).toHaveLength(2);
  expect(mocks.request.mock.lastCall?.[1].data).toMatchObject({ kind: 'CONFIRM', parentId: 9, document: {
    nodes: [source.nodes[1], { type: 'text', text: '示' }, source.nodes[1], ...source.nodes.slice(1)] } });
  expect(mocks.apply).not.toHaveBeenCalled();
});

it('continues a history version and can restart from its original without charging or deleting history', async () => {
  await openAssistant();
  fireEvent.click(screen.getByText('历史记录'));
  fireEvent.click(await screen.findByText('从此继续'));
  expect(screen.getByLabelText('本轮改动 1')).toHaveTextContent('新');
  fireEvent.change(screen.getByLabelText('优化要求'), { target: { value: '重新来' } });
  fireEvent.click(screen.getByLabelText('发送优化要求'));
  expect(screen.getByLabelText('优化结果')).toHaveTextContent('原提示词');
  expect(mocks.request.mock.calls.every(([, options]) => !options?.method)).toBe(true);
  fireEvent.click(screen.getByText('历史记录'));
  fireEvent.click(await screen.findByText('对比'));
  fireEvent.click(screen.getByText('恢复此版本'));
  await screen.findByText('已应用');
  expect(mocks.apply).toHaveBeenCalledWith(candidate);
  expect(mocks.request.mock.lastCall?.[1].data).toMatchObject({ kind: 'RESTORE', parentId: 9, document: candidate });
});

it('allows a viewer to compare history without requesting model options or writing', async () => {
  render(<PromptAssistantProvider projectId={3}><Trigger canEdit={false} /></PromptAssistantProvider>);
  fireEvent.click(screen.getByText('打开助手'));
  fireEvent.click(screen.getByText('历史记录'));
  fireEvent.click(await screen.findByText('对比'));
  expect(screen.getByLabelText('历史提示词')).toHaveTextContent('新提示词');
  expect(screen.getByLabelText('当前提示词')).toHaveTextContent('原提示词');
  expect(screen.queryByText('恢复此版本')).not.toBeInTheDocument();
  expect(screen.queryByLabelText('发送优化要求')).not.toBeInTheDocument();
  expect(mocks.request.mock.calls.map(([url]) => url)).toEqual(['/api/projects/3/storyboards/1/prompt-optimization/history']);
});
it('keeps the candidate when application fails', async () => {
  mocks.apply.mockResolvedValueOnce(false);
  fireEvent.click(await optimize());
  expect(await screen.findByRole('alert')).toHaveTextContent('保存未完成');
  expect(screen.getByRole('button', { name: '应用到提示词' })).toBeEnabled();
});
it('opens without submitting a paid request and preserves input on close', async () => {
  render(<PromptAssistantProvider projectId={3}><Trigger /></PromptAssistantProvider>);
  screen.getByText('打开助手').focus();
  fireEvent.click(screen.getByText('打开助手'));
  await waitFor(() => expect(screen.getByLabelText('优化文本模型')).toBeEnabled());
  expect(screen.getByRole('textbox', { name: '当前提示词' }).querySelectorAll('.storyboard-prompt-reference')).toHaveLength(3);
  fireEvent.change(screen.getByLabelText('优化要求'), { target: { value: '增强氛围' } });
  fireEvent.click(screen.getByLabelText('关闭优化侧栏'));
  expect(screen.getByText('打开助手')).toHaveFocus();
  fireEvent.click(screen.getByText('打开助手'));
  await waitFor(() => expect(screen.getByLabelText('优化文本模型')).toBeEnabled());
  expect(screen.getByLabelText('优化要求')).toHaveValue('增强氛围');
  expect(mocks.request.mock.calls.every(call => !call[1]?.method)).toBe(true);
});
it('shows the same real reference chips before and after applying the result', async () => {
  const apply = await optimize();
  const preview = screen.getByRole('textbox', { name: '优化结果' });
  expect(preview.querySelector('[data-source-id="1"]')).toHaveTextContent('参考首帧');
  expect(screen.getByRole('button', { name: '编辑时长 9s' })).toBeVisible();
  expect(screen.getByRole('button', { name: /编辑台词.*请等一下/ })).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: '编辑时长 9s' }));
  fireEvent.change(await screen.findByLabelText('镜头时长（秒）'), { target: { value: '8' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(screen.getByRole('button', { name: '编辑时长 8s' })).toBeVisible();
  expect(mocks.apply).not.toHaveBeenCalled();
  fireEvent.click(apply);
  expect(await screen.findByRole('button', { name: '已应用' })).toBeDisabled();
  expect(mocks.apply).toHaveBeenCalledWith({ ...candidate, nodes: candidate.nodes.map((node) =>
    node.type === 'duration' ? { ...node, seconds: 8 } : node) });
  expect(preview.querySelectorAll('.storyboard-prompt-reference')).toHaveLength(3);
});
