import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import StoryboardInsertActions from './StoryboardInsertActions';

afterEach(cleanup);

it('does not open insertion controls for a read-only user', () => {
  render(<StoryboardInsertActions add={vi.fn()} copy={vi.fn()} disabled />);
  expect(screen.getByRole('button', { name: '新增分镜' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '复制分镜' })).toBeDisabled();
});

it.each([
  ['新增分镜', '在当前分镜前新增', 'BEFORE', 'add'],
  ['新增分镜', '在当前分镜后新增', 'AFTER', 'add'],
  ['复制分镜', '复制到当前分镜前', 'BEFORE', 'copy'],
  ['复制分镜', '复制到当前分镜后', 'AFTER', 'copy'],
])('opens %s and submits only the selected %s action', async (button, label, position, action) => {
  const add = vi.fn().mockResolvedValue(undefined);
  const copy = vi.fn().mockResolvedValue(undefined);
  render(<StoryboardInsertActions add={add} copy={copy} />);
  fireEvent.click(screen.getByRole('button', { name: button }));
  expect(add).not.toHaveBeenCalled();
  expect(copy).not.toHaveBeenCalled();
  fireEvent.click(await screen.findByRole('menuitem', { name: label }));
  expect(action === 'add' ? add : copy).toHaveBeenCalledExactlyOnceWith(position);
  await act(async () => {});
});

it('disables both actions while a request is pending', async () => {
  let finish!: () => void;
  const add = vi.fn(() => new Promise<void>((resolve) => { finish = resolve; }));
  render(<StoryboardInsertActions add={add} copy={vi.fn()} />);
  fireEvent.click(screen.getByRole('button', { name: '新增分镜' }));
  fireEvent.click(await screen.findByRole('menuitem', { name: '在当前分镜后新增' }));
  expect(screen.getByRole('button', { name: '新增分镜' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '复制分镜' })).toBeDisabled();
  await act(async () => finish());
  expect(screen.getByRole('button', { name: '复制分镜' })).not.toBeDisabled();
});
