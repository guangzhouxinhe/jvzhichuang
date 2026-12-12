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
function Trigger() {
  const open = usePromptAssistant();
  return <button type="button" onClick={() => open({ id: 1, shotNo: 2, source: '剧情',
    read: () => source, apply: mocks.apply })}>打开助手</button>;
}
const candidate = { version: 3, nodes: [{ type: 'text', text: '新提示词' }, ...source.nodes.slice(1)] };
beforeEach(() => {
  vi.clearAllMocks();
  mocks.request.mockImplementation((url: string, options?: { method?: string }) => Promise.resolve({ data:
    options?.method === 'POST' ? { id: 9 } : url.endsWith('/9') ? { status: 'SUCCEEDED', candidate: '新提示词[[REF:0]][[REF:1]][[REF:2]]' }
      : { models: [{ id: 5, name: '文本模型' }], defaultModelId: 5, skills: [] } }));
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
  fireEvent.click(screen.getByRole('button', { name: '移除分镜原文' }));
  fireEvent.click(screen.getByRole('button', { name: '添加分镜原文' }));
  fireEvent.click(screen.getByRole('button', { name: '移除分镜原文' }));
  sendOptimization();

  const sent = screen.getByRole('group', { name: '本次优化要求' });
  expect(sent).toHaveTextContent('增强氛围');
  expect(sent).toHaveTextContent('分镜提示词');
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
