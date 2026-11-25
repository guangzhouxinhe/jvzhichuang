import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { App } from 'antd';
import { beforeEach, expect, it, vi } from 'vitest';
import AssetVisualPromptEditor from './AssetVisualPromptEditor';
import type { VisualVariant } from './service';

const mocks = vi.hoisted(() => ({ request: vi.fn(), save: vi.fn() }));
vi.mock('@umijs/max', () => ({ request: mocks.request }));
vi.mock('./service', () => ({ updateVisualVariant: mocks.save }));
const variant = { id: 11, name: '主要形态', prompt: '原提示词', generationStatus: 'IDLE' } as VisualVariant;
const setup = () => render(<App><AssetVisualPromptEditor projectId={1} assetName="角色" primaryVariant={variant} fallbackPrompt="" onSaved={vi.fn()} /></App>);
const edit = () => {
  fireEvent.click(screen.getByRole('button', { name: '编辑主要形态提示词' }));
  fireEvent.change(screen.getByRole('textbox', { name: '修改意见' }), { target: { value: '改为蓝色外套' } });
};
beforeEach(() => { vi.clearAllMocks(); mocks.save.mockResolvedValue({ data: {} }); });

it('polishes the current draft but only persists through the existing save action', async () => {
  mocks.request.mockResolvedValue({ data: { prompt: '蓝色外套' } });
  setup(); edit();
  fireEvent.click(screen.getByRole('button', { name: 'AI 润色' }));
  await waitFor(() => expect(screen.getByRole('textbox', { name: '角色主要形态提示词' })).toHaveValue('蓝色外套'));
  expect(mocks.save).not.toHaveBeenCalled();
  expect(mocks.request).toHaveBeenCalledWith('/api/projects/1/visual-prompts/polish', expect.objectContaining({ data: { prompt: '原提示词', instruction: '改为蓝色外套' } }));
  fireEvent.click(screen.getByRole('button', { name: /保\s*存/ }));
  await waitFor(() => expect(mocks.save).toHaveBeenCalledWith(1, 11, expect.objectContaining({ prompt: '蓝色外套' })));
});

it('keeps manual input on failure', async () => {
  mocks.request.mockRejectedValue(new Error('timeout'));
  setup(); edit();
  fireEvent.click(screen.getByRole('button', { name: 'AI 润色' }));
  await screen.findByRole('alert');
  expect(screen.getByRole('textbox', { name: '角色主要形态提示词' })).toHaveValue('原提示词');
});

it('does not overwrite text typed while polishing', async () => {
  let finish!: (value: unknown) => void;
  mocks.request.mockReturnValue(new Promise((resolve) => { finish = resolve; }));
  setup(); edit();
  fireEvent.click(screen.getByRole('button', { name: 'AI 润色' }));
  fireEvent.change(screen.getByRole('textbox', { name: '角色主要形态提示词' }), { target: { value: '新的人工草稿' } });
  await act(async () => finish({ data: { prompt: '过期结果' } }));
  expect(screen.getByRole('textbox', { name: '角色主要形态提示词' })).toHaveValue('新的人工草稿');
});

it('ignores a response after canceling edit', async () => {
  let finish!: (value: unknown) => void;
  mocks.request.mockReturnValue(new Promise((resolve) => { finish = resolve; }));
  setup(); edit();
  fireEvent.click(screen.getByRole('button', { name: 'AI 润色' }));
  fireEvent.click(screen.getByRole('button', { name: /取\s*消/ }));
  await act(async () => finish({ data: { prompt: '过期结果' } }));
  expect(screen.getByRole('textbox', { name: '角色主要形态提示词' })).toHaveValue('原提示词');
  expect(mocks.save).not.toHaveBeenCalled();
});
