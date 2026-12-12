import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import VideoContinuationControl from './VideoContinuationControl';

const mocks = vi.hoisted(() => ({
  save: vi.fn(),
  retry: vi.fn(),
  reload: vi.fn(),
  state: {} as Record<string, unknown>,
}));
vi.mock('./useVideoContinuation', () => ({
  useVideoContinuation: () => ({
    ...mocks.state,
    saveAndPrepare: mocks.save,
    retry: mocks.retry,
    reload: mocks.reload,
  }),
}));
vi.mock('./video-continuation-service', () => ({
  videoContinuationApi: () => ({
    sourcePreview: async () => ({ data: { url: '/materials/source.mp4' } }),
  }),
}));
beforeEach(() => {
  vi.clearAllMocks();
  mocks.state = {
    loading: false,
    busy: false,
    available: true,
    settings: { enabled: true, sourceResultId: 9, keepAudio: false },
    sources: [
      {
        resultId: 9,
        storyboardId: 2,
        shotNo: 2,
        durationSeconds: 5,
        selected: true,
      },
    ],
  };
});

it('opens from the reference tool without saving configuration', async () => {
  const changed = vi.fn();
  render(
    <VideoContinuationControl
      projectId={1}
      storyboardId={3}
      disabled={false}
      open
      onOpenChange={changed}
    />,
  );
  expect(await screen.findByRole('dialog')).toBeInTheDocument();
  expect(mocks.save).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: 'Close' }));
  expect(changed).toHaveBeenCalledWith(false);
  expect(mocks.save).not.toHaveBeenCalled();
});

it('opens existing-style configuration and prepares the frozen source', async () => {
  render(
    <VideoContinuationControl
      projectId={1}
      storyboardId={3}
      disabled={false}
    />,
  );
  expect(screen.queryByRole('button', { name: '视频续写' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '承接上一镜头' }));
  await waitFor(() => expect(screen.getByRole('dialog')).toBeInTheDocument());
  fireEvent.click(screen.getByRole('button', { name: '保存并准备' }));
  expect(mocks.save).toHaveBeenCalledWith({
    enabled: true,
    sourceResultId: 9,
    keepAudio: false,
  });
});

it('allows detaching continuation without a source and exposes explicit retry', async () => {
  mocks.state = {
    ...mocks.state,
    sources: [],
    progress: {
      preparation: { status: 'PREPARED' },
      clip: { status: 'FAILED', errorMessage: 'Copy failed' },
    },
  };
  render(
    <VideoContinuationControl
      projectId={1}
      storyboardId={3}
      disabled={false}
    />,
  );
  fireEvent.click(screen.getByRole('button', { name: '承接上一镜头' }));
  fireEvent.click(await screen.findByRole('button', { name: '解除承接' }));
  expect(mocks.save).toHaveBeenCalledWith({
    enabled: false,
    sourceResultId: null,
    keepAudio: false,
  });
  fireEvent.click(screen.getByRole('button', { name: '重试片段准备' }));
  expect(mocks.retry).toHaveBeenCalledTimes(1);
});

it('prevents opening without edit permission', () => {
  render(<VideoContinuationControl projectId={1} storyboardId={3} disabled />);
  expect(screen.getByRole('button', { name: '承接上一镜头' })).toBeDisabled();
});

it('blocks preparation for unsupported models without hiding detach', async () => {
  render(
    <VideoContinuationControl
      projectId={1}
      storyboardId={3}
      disabled={false}
      modelSupported={false}
    />,
  );
  fireEvent.click(screen.getByRole('button', { name: '承接上一镜头' }));
  expect(
    await screen.findByRole('button', { name: '保存并准备' }),
  ).toBeDisabled();
  expect(screen.getByRole('button', { name: '解除承接' })).not.toBeDisabled();
  expect(screen.getByText('当前模型不支持视频参考')).toBeInTheDocument();
});

it('disables preparation but allows detaching when the server feature is off', async () => {
  mocks.state = { ...mocks.state, available: false };
  render(
    <VideoContinuationControl
      projectId={1}
      storyboardId={3}
      disabled={false}
    />,
  );
  fireEvent.click(screen.getByRole('button', { name: '承接上一镜头' }));
  expect(
    await screen.findByRole('button', { name: '保存并准备' }),
  ).toBeDisabled();
  expect(screen.getByRole('button', { name: '解除承接' })).not.toBeDisabled();
  expect(screen.getByText('视频续写暂未开放')).toBeInTheDocument();
});

it('offers read-only reload after initial loading fails', async () => {
  mocks.state = {
    loading: false,
    busy: false,
    sources: [],
    error: 'Network unavailable',
  };
  render(
    <VideoContinuationControl
      projectId={1}
      storyboardId={3}
      disabled={false}
    />,
  );
  fireEvent.click(screen.getByRole('button', { name: '承接上一镜头' }));
  fireEvent.click(await screen.findByRole('button', { name: '重新加载' }));
  expect(mocks.reload).toHaveBeenCalledTimes(1);
  expect(mocks.save).not.toHaveBeenCalled();
  expect(mocks.retry).not.toHaveBeenCalled();
});
