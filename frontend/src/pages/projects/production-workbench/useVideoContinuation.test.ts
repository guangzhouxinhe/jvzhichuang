import { act, renderHook, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { useVideoContinuation } from './useVideoContinuation';

const api = vi.hoisted(() => ({
  settings: vi.fn(),
  sources: vi.fn(),
  save: vi.fn(),
  prepare: vi.fn(),
  progress: vi.fn(),
  find: vi.fn(),
  retryPreparation: vi.fn(),
  retryClip: vi.fn(),
}));
vi.mock('./video-continuation-service', () => ({
  videoContinuationApi: () => api,
}));
const settings = { enabled: true, sourceResultId: 9, keepAudio: false };
beforeEach(() => {
  vi.resetAllMocks();
  api.settings.mockResolvedValue({ data: { ...settings, available: true } });
  api.sources.mockResolvedValue({ data: [] });
  api.save.mockImplementation(async (data) => ({ data }));
  api.find.mockResolvedValue({ data: null });
});

it('keeps saved configuration readable when the server disables preparation', async () => {
  api.settings.mockResolvedValue({ data: { ...settings, available: false } });
  const view = renderHook(() => useVideoContinuation(2, 3, true));
  await waitFor(() => expect(view.result.current.loading).toBe(false));
  expect(view.result.current.available).toBe(false);
  expect(view.result.current.settings).toEqual(settings);
  expect(api.find).not.toHaveBeenCalled();
  view.unmount();
});

it('restores existing preparation on reopen using read-only lookup', async () => {
  api.find.mockResolvedValue({
    data: { id: 7, status: 'PREPARED', clipId: 8 },
  });
  api.progress.mockResolvedValue({
    preparation: { id: 7, status: 'PREPARED' },
    clip: { id: 8, status: 'READY' },
    previewUrl: '/materials/tail.mp4',
  });
  const view = renderHook(() => useVideoContinuation(2, 3, true));
  await waitFor(() =>
    expect(view.result.current.progress?.previewUrl).toBe(
      '/materials/tail.mp4',
    ),
  );
  expect(api.find).toHaveBeenCalledExactlyOnceWith(9, false);
  expect(api.prepare).not.toHaveBeenCalled();
  view.unmount();
});

it('opening reads configuration without starting preparation', async () => {
  const view = renderHook(() => useVideoContinuation(2, 3, true));
  await waitFor(() => expect(view.result.current.loading).toBe(false));
  expect(view.result.current.settings).toEqual(settings);
  expect(api.prepare).not.toHaveBeenCalled();
  view.unmount();
});

it('shows saved tail progress and allows detaching from the closed card', async () => {
  api.find.mockResolvedValue({
    data: { id: 7, status: 'PREPARED', clipId: 8 },
  });
  api.progress.mockResolvedValue({
    preparation: { id: 7, status: 'PREPARED' },
    clip: { id: 8, status: 'READY' },
  });
  const view = renderHook(() => useVideoContinuation(2, 3, false));
  await waitFor(() =>
    expect(view.result.current.progress?.clip?.status).toBe('READY'),
  );
  await act(async () => {
    await view.result.current.saveAndPrepare({
      enabled: false,
      sourceResultId: null,
      keepAudio: false,
    });
  });
  expect(view.result.current.settings?.enabled).toBe(false);
  expect(api.prepare).not.toHaveBeenCalled();
  view.unmount();
});

it('reloads a failed initial read without creating or retrying work', async () => {
  api.settings.mockRejectedValueOnce(new Error('Network unavailable'));
  const view = renderHook(() => useVideoContinuation(2, 3, true));
  await waitFor(() =>
    expect(view.result.current.error).toBe('Network unavailable'),
  );
  act(() => {
    view.result.current.reload();
  });
  await waitFor(() => expect(view.result.current.settings).toEqual(settings));
  expect(view.result.current.error).toBeUndefined();
  expect(api.settings).toHaveBeenCalledTimes(2);
  expect(api.prepare).not.toHaveBeenCalled();
  expect(api.retryPreparation).not.toHaveBeenCalled();
  expect(api.retryClip).not.toHaveBeenCalled();
  view.unmount();
});

it('preserves saved settings when preparation fails', async () => {
  api.prepare.mockRejectedValue(new Error('Preparation unavailable'));
  const view = renderHook(() => useVideoContinuation(2, 3, true));
  await waitFor(() => expect(view.result.current.loading).toBe(false));
  await act(async () => {
    await view.result.current.saveAndPrepare(settings);
  });
  expect(view.result.current.settings).toEqual(settings);
  expect(view.result.current.error).toBe('Preparation unavailable');
  expect(view.result.current.busy).toBe(false);
  expect(api.prepare).toHaveBeenCalledTimes(1);
  view.unmount();
});

it('does not prepare after a save response arrives for a closed panel', async () => {
  let resolve!: (value: unknown) => void;
  api.save.mockImplementation(
    () =>
      new Promise((done) => {
        resolve = done;
      }),
  );
  const view = renderHook(({ open }) => useVideoContinuation(2, 3, open), {
    initialProps: { open: true },
  });
  await waitFor(() => expect(view.result.current.loading).toBe(false));
  let action!: Promise<void>;
  act(() => {
    action = view.result.current.saveAndPrepare(settings);
  });
  view.rerender({ open: false });
  await act(async () => {
    resolve({ data: settings });
    await action;
  });
  expect(api.prepare).not.toHaveBeenCalled();
  view.unmount();
});

it('loads READY preview and stops polling', async () => {
  api.prepare.mockResolvedValue({
    data: { id: 7, status: 'PREPARED', clipId: 8 },
  });
  api.progress.mockResolvedValue({
    preparation: { id: 7 },
    clip: { id: 8, status: 'READY' },
    previewUrl: '/materials/tail.mp4',
  });
  const view = renderHook(() => useVideoContinuation(2, 3, true));
  await waitFor(() => expect(view.result.current.loading).toBe(false));
  await act(async () => {
    await view.result.current.saveAndPrepare(settings);
  });
  await waitFor(() =>
    expect(view.result.current.progress?.previewUrl).toBe(
      '/materials/tail.mp4',
    ),
  );
  expect(view.result.current.busy).toBe(false);
  expect(api.progress).toHaveBeenCalledTimes(1);
  view.unmount();
});

it('retries a failed clip without creating another preparation', async () => {
  api.prepare.mockResolvedValue({ data: { id: 7 } });
  api.progress
    .mockResolvedValueOnce({
      preparation: { id: 7, status: 'PREPARED' },
      clip: { id: 8, status: 'FAILED' },
    })
    .mockResolvedValueOnce({
      preparation: { id: 7, status: 'PREPARED' },
      clip: { id: 8, status: 'READY' },
      previewUrl: '/materials/tail.mp4',
    });
  api.retryClip.mockResolvedValue({ data: { id: 8, status: 'UPLOADED' } });
  const view = renderHook(() => useVideoContinuation(2, 3, true));
  await waitFor(() => expect(view.result.current.loading).toBe(false));
  await act(async () => {
    await view.result.current.saveAndPrepare(settings);
  });
  await waitFor(() =>
    expect(view.result.current.progress?.clip?.status).toBe('FAILED'),
  );
  expect(api.retryClip).not.toHaveBeenCalled();
  await act(async () => {
    await view.result.current.retry();
  });
  await waitFor(() =>
    expect(view.result.current.progress?.clip?.status).toBe('READY'),
  );
  expect(api.retryClip).toHaveBeenCalledExactlyOnceWith(8);
  expect(api.retryPreparation).not.toHaveBeenCalled();
  expect(api.prepare).toHaveBeenCalledTimes(1);
  view.unmount();
});

it('clears the old preview immediately and ignores a second save while the first is pending', async () => {
  api.find.mockResolvedValue({ data: { id: 7 } });
  api.progress.mockResolvedValue({
    preparation: { id: 7 },
    clip: { id: 8, status: 'READY' },
    previewUrl: '/materials/old.mp4',
  });
  let reject!: (error: Error) => void;
  api.save.mockImplementation(
    () =>
      new Promise((_resolve, fail) => {
        reject = fail;
      }),
  );
  const view = renderHook(() => useVideoContinuation(2, 3, true));
  await waitFor(() =>
    expect(view.result.current.progress?.previewUrl).toBe('/materials/old.mp4'),
  );
  let pending!: Promise<void>;
  act(() => {
    pending = view.result.current.saveAndPrepare({
      ...settings,
      sourceResultId: 10,
    });
    void view.result.current.saveAndPrepare({
      ...settings,
      sourceResultId: 11,
    });
  });
  expect(view.result.current.progress).toBeUndefined();
  expect(api.save).toHaveBeenCalledTimes(1);
  await act(async () => {
    reject(new Error('Save failed'));
    await pending;
  });
  expect(view.result.current.settings).toEqual(settings);
  expect(view.result.current.error).toBe('Save failed');
  expect(api.prepare).not.toHaveBeenCalled();
  view.unmount();
});

it('ignores an old in-flight poll that resolves during a new save', async () => {
  api.find.mockResolvedValue({ data: { id: 7 } });
  let resolvePoll!: (value: unknown) => void;
  let rejectSave!: (error: Error) => void;
  api.progress.mockImplementation(
    () =>
      new Promise((resolve) => {
        resolvePoll = resolve;
      }),
  );
  api.save.mockImplementation(
    () =>
      new Promise((_resolve, reject) => {
        rejectSave = reject;
      }),
  );
  const view = renderHook(() => useVideoContinuation(2, 3, true));
  await waitFor(() => expect(api.progress).toHaveBeenCalledTimes(1));
  let pending!: Promise<void>;
  await act(async () => {
    pending = view.result.current.saveAndPrepare({
      ...settings,
      sourceResultId: 10,
    });
    resolvePoll({
      preparation: { id: 7 },
      clip: { id: 8, status: 'READY' },
      previewUrl: '/materials/old.mp4',
    });
    await Promise.resolve();
  });
  expect(view.result.current.progress).toBeUndefined();
  await act(async () => {
    rejectSave(new Error('Save failed'));
    await pending;
  });
  expect(view.result.current.progress).toBeUndefined();
  view.unmount();
});
