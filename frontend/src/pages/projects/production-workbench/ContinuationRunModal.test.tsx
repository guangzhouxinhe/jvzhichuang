import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import ContinuationRunModal from './ContinuationRunModal';
import type { StoryboardShot } from './service';
import type { ContinuationPreview } from './video-continuation-run-service';

const latest = vi.hoisted(() => vi.fn(async () => ({ data: null as unknown })));
const availability = vi.hoisted(() => vi.fn(async () => ({ data: { available: true, canStart: true } })));
vi.mock('./video-continuation-run-service', () => ({ videoContinuationRunApi: () => ({
  latest,
  availability,
}) }));

it('keeps a viewer from estimating or starting even when the feature is enabled', async () => {
  availability.mockResolvedValueOnce({ data: { available: true, canStart: false } });
  const preview = vi.fn();
  render(<ContinuationRunModal projectId={2} episodeNo={1} open
    shots={[{ id: 9, episodeNo: 1, shotNo: 1 } as StoryboardShot]} busy={false}
    onClose={vi.fn()} onPreview={preview} onStart={vi.fn()} />);
  await waitFor(() => expect(screen.queryByText('正在恢复运行状态…')).not.toBeInTheDocument());
  expect(screen.getByRole('button', { name: '预览费用' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '确认预算并启动' })).toBeDisabled();
});

it('notifies the workbench once for a recovered completed run', async () => {
  latest.mockResolvedValueOnce({ data: { id: 7, status: 'SUCCEEDED', steps: [], reservedPoints: 0, budgetLimit: 0 } });
  const finished = vi.fn();
  const props = { projectId: 2, episodeNo: 1, open: true, shots: [], busy: false,
    onClose: vi.fn(), onStart: vi.fn(), onPreview: vi.fn(), onFinished: finished };
  const view = render(<ContinuationRunModal {...props} />);
  await waitFor(() => expect(finished).toHaveBeenCalledTimes(1));
  view.rerender(<ContinuationRunModal {...props} onFinished={() => finished()} />);
  expect(finished).toHaveBeenCalledTimes(1);
});

it('requires a current preview before starting and invalidates it after choice changes', async () => {
  const preview = vi.fn().mockResolvedValue({ totalPoints: 12, paidBalance: 20, sufficient: true, steps: [] });
  const start = vi.fn().mockResolvedValue(undefined);
  render(<ContinuationRunModal projectId={2} episodeNo={1} open shots={[
    { id: 9, episodeNo: 1, shotNo: 1, currentVideoResultId: 90 } as StoryboardShot,
  ]} busy={false} onClose={vi.fn()} onPreview={preview} onStart={start} />);
  expect(screen.getByRole('button', { name: '确认预算并启动' })).toBeDisabled();
  await waitFor(() => expect(screen.getByRole('button', { name: '预览费用' })).toBeEnabled());
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: '预览费用' })); });
  await waitFor(() => expect(screen.getByRole('button', { name: '确认预算并启动' })).toBeEnabled());
  expect(start).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('checkbox', { name: '分镜1 重新生成' }));
  expect(screen.getByRole('button', { name: '确认预算并启动' })).toBeDisabled();
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: '预览费用' })); });
  await waitFor(() => expect(screen.getByRole('button', { name: '确认预算并启动' })).toBeEnabled());
  fireEvent.click(screen.getByRole('button', { name: '确认预算并启动' }));
  await waitFor(() => expect(start).toHaveBeenCalledWith(expect.arrayContaining([
    expect.objectContaining({ storyboardId: 9, regenerate: true }),
  ]), 12));
});

it.each([{ projectId: 3, episodeNo: 1 }, { projectId: 2, episodeNo: 2 }])(
  'invalidates the quote when its scope changes to %o with the same shot array', async (scope) => {
    const props = { projectId: 2, episodeNo: 1, open: true,
      shots: [{ id: 9, episodeNo: 1, shotNo: 1 } as StoryboardShot], busy: false,
      onClose: vi.fn(), onStart: vi.fn(),
      onPreview: vi.fn().mockResolvedValue({ totalPoints: 12, paidBalance: 20, sufficient: true, steps: [] }) };
    const view = render(<ContinuationRunModal {...props} />);
    await waitFor(() => expect(screen.getByRole('button', { name: '预览费用' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '预览费用' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '确认预算并启动' })).toBeEnabled());
    view.rerender(<ContinuationRunModal {...props} {...scope} />);
    await waitFor(() => expect(screen.getByRole('button', { name: '预览费用' })).toBeEnabled());
    expect(screen.getByRole('button', { name: '确认预算并启动' })).toBeDisabled();
    expect(screen.queryByText(/预估上限/)).not.toBeInTheDocument();
    expect(props.onStart).not.toHaveBeenCalled();
  },
);

it('ignores an old preview response after switching episodes', async () => {
  let resolve!: (preview: ContinuationPreview) => void;
  const props = { projectId: 2, episodeNo: 1, open: true,
    shots: [{ id: 9, episodeNo: 1, shotNo: 1 } as StoryboardShot], busy: false,
    onClose: vi.fn(), onStart: vi.fn(),
    onPreview: vi.fn(() => new Promise<ContinuationPreview>(done => { resolve = done; })) };
  const view = render(<ContinuationRunModal {...props} />);
  await waitFor(() => expect(screen.getByRole('button', { name: '预览费用' })).toBeEnabled());
  fireEvent.click(screen.getByRole('button', { name: '预览费用' }));
  view.rerender(<ContinuationRunModal {...props} episodeNo={2} />);
  await waitFor(() => expect(screen.getByRole('button', { name: '预览费用' })).toBeEnabled());
  await act(async () => { resolve({ totalPoints: 12, paidBalance: 20, sufficient: true, steps: [] }); });
  expect(screen.queryByText(/预估上限/)).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '确认预算并启动' })).toBeDisabled();
});
