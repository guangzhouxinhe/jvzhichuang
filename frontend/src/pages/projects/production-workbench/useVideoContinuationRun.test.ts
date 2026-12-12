import { act, renderHook, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { useVideoContinuationRun } from './useVideoContinuationRun';

const api = vi.hoisted(() => ({ availability: vi.fn(), latest: vi.fn(), status: vi.fn(), control: vi.fn(), start: vi.fn(), resolveConflict: vi.fn() }));
vi.mock('./video-continuation-run-service', () => ({ videoContinuationRunApi: () => api }));
beforeEach(() => {
  vi.resetAllMocks();
  api.availability.mockResolvedValue({ data: { available: true, canStart: true } });
});

it('keeps a disabled feature readable without allowing a new run', async () => {
  api.availability.mockResolvedValue({ data: { available: false } });
  api.latest.mockResolvedValue({ data: null });
  const view = renderHook(() => useVideoContinuationRun(2, 3, true));
  await waitFor(() => expect(view.result.current.loading).toBe(false));
  expect(view.result.current.available).toBe(false);
  await act(async () => { await view.result.current.start({ episodeNo: 3, budget: 0, choices: [], requests: [] }); });
  expect(api.start).not.toHaveBeenCalled();
  view.unmount();
});

it('recovers an uncertain start by reading the server without resubmitting', async () => {
  api.latest.mockResolvedValueOnce({ data: null })
    .mockResolvedValueOnce({ data: { id: 7, status: 'PAUSED' } });
  api.start.mockRejectedValue(new Error('Response lost'));
  const view = renderHook(() => useVideoContinuationRun(2, 3, true));
  await waitFor(() => expect(view.result.current.loading).toBe(false));
  await act(async () => {
    await view.result.current.start({ episodeNo: 3, budget: 10, choices: [], requests: [] });
  });
  expect(view.result.current.error).toBe('Response lost');
  expect(view.result.current.busy).toBe(false);
  act(() => { view.result.current.reload(); });
  await waitFor(() => expect(view.result.current.run?.id).toBe(7));
  expect(view.result.current.error).toBeUndefined();
  expect(api.start).toHaveBeenCalledTimes(1);
  view.unmount();
});

it('restores paused runs without creating or resuming work', async () => {
  api.latest.mockResolvedValue({ data: { id: 7, status: 'PAUSED' } });
  const view = renderHook(() => useVideoContinuationRun(2, 3, true));
  await waitFor(() => expect(view.result.current.run?.id).toBe(7));
  expect(view.result.current.loading).toBe(false);
  expect(api.latest).toHaveBeenCalledWith(3);
  expect(api.start).not.toHaveBeenCalled();
  expect(api.control).not.toHaveBeenCalled();
  expect(api.status).not.toHaveBeenCalled();
  view.unmount();
});

it('ignores a previous episodes late response', async () => {
  let finish!: (value: unknown) => void;
  api.latest.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }))
    .mockResolvedValueOnce({ data: { id: 8, status: 'SUCCEEDED' } });
  const view = renderHook(({ episode }) => useVideoContinuationRun(2, episode, true), { initialProps: { episode: 3 } });
  view.rerender({ episode: 4 });
  await waitFor(() => expect(view.result.current.run?.id).toBe(8));
  await act(async () => { finish({ data: { id: 7, status: 'RUNNING' } }); });
  expect(view.result.current.run?.id).toBe(8);
  view.unmount();
});

it('never polls the previous run while the next episode is loading', async () => {
  api.latest.mockResolvedValueOnce({ data: { id: 7, status: 'RUNNING' } })
    .mockImplementationOnce(() => new Promise(() => {}));
  api.status.mockImplementation(() => new Promise(() => {}));
  const view = renderHook(({ episode }) => useVideoContinuationRun(2, episode, true), { initialProps: { episode: 3 } });
  await waitFor(() => expect(api.status).toHaveBeenCalledTimes(1));
  view.rerender({ episode: 4 });
  expect(view.result.current.run).toBeUndefined();
  expect(api.status).toHaveBeenCalledTimes(1);
  view.unmount();
});

it('fences in-flight polling when pausing and blocks duplicate actions', async () => {
  let poll!: (value: unknown) => void;
  let pause!: (value: unknown) => void;
  api.latest.mockResolvedValue({ data: { id: 7, status: 'RUNNING' } });
  api.status.mockImplementation(() => new Promise(resolve => { poll = resolve; }));
  api.control.mockImplementation(() => new Promise(resolve => { pause = resolve; }));
  const view = renderHook(() => useVideoContinuationRun(2, 3, true));
  await waitFor(() => expect(api.status).toHaveBeenCalled());
  let pending!: Promise<void>;
  act(() => {
    pending = view.result.current.control('PAUSE');
    void view.result.current.control('PAUSE');
  });
  await act(async () => { pause({ data: { id: 7, status: 'PAUSED' } }); await pending; });
  await act(async () => { poll({ data: { id: 7, status: 'RUNNING' } }); });
  expect(view.result.current.run?.status).toBe('PAUSED');
  expect(api.control).toHaveBeenCalledTimes(1);
  expect(view.result.current.busy).toBe(false);
  view.unmount();
});
