import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import VideoFrameReferencePicker from './VideoFrameReferencePicker';

const mocks = vi.hoisted(() => ({ query: vi.fn() }));
vi.mock('./service', () => ({ queryStoryboardVideoFrames: mocks.query }));
beforeEach(() => mocks.query.mockReset());

it('inserts the saved image identity from another episode', async () => {
  mocks.query.mockResolvedValue({ success: true, data: {
    items: { data: [{ id: 501, resourceType: 'AI_IMAGE_RESULT', category: 'VIDEO_FRAME',
      name: 'EP7 · 分镜9 · 视频版本23 · 2.5s', thumbnailUrl: '/thumb', previewUrl: '/display',
      sourceType: '视频截帧', episodeNo: 7, shotNo: 9, current: false, updatedAt: '' }],
    total: 1, current: 1, pageSize: 20 }, episodeNumbers: [7], categoryCounts: { VIDEO_FRAME: 1 },
  } });
  const select = vi.fn();
  render(<VideoFrameReferencePicker projectId={12} onSelect={select} />);
  fireEvent.click(await screen.findByRole('button', { name: '引用 EP7 · 分镜9 · 视频版本23 · 2.5s' }));
  expect(select).toHaveBeenCalledWith({ type: 'mention', mediaType: 'IMAGE', sourceType: 'VIDEO_FRAME',
    sourceId: 501, displayName: 'EP7 · 分镜9 · 视频版本23 · 2.5s' });
  expect(mocks.query).toHaveBeenCalledWith(12, expect.objectContaining({ current: 1 }), expect.any(AbortSignal));
});

it('retries a failed query without showing an empty success state', async () => {
  mocks.query.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce({ success: true, data: {
    items: { data: [], total: 0, current: 1, pageSize: 20 }, episodeNumbers: [], categoryCounts: {},
  } });
  render(<VideoFrameReferencePicker projectId={12} onSelect={vi.fn()} />);
  expect(await screen.findByRole('alert')).toHaveTextContent('视频帧加载失败');
  fireEvent.click(screen.getByRole('button', { name: '重试' }));
  await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
  expect(await screen.findByText('暂无视频帧')).toBeInTheDocument();
});

it('shows a business failure as retryable instead of an empty library', async () => {
  mocks.query.mockResolvedValue({ success: false, data: null, errorMessage: 'Access denied' });
  render(<VideoFrameReferencePicker projectId={12} onSelect={vi.fn()} />);
  expect(await screen.findByRole('alert')).toHaveTextContent('视频帧加载失败');
  expect(screen.queryByText('暂无视频帧')).not.toBeInTheDocument();
});

it('ignores a previous project response after switching scope', async () => {
  let resolveOld!: (value: unknown) => void;
  mocks.query.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve; }))
    .mockResolvedValueOnce({ success: true, data: {
      items: { data: [], total: 0, current: 1, pageSize: 20 }, episodeNumbers: [], categoryCounts: {},
    } });
  const select = vi.fn();
  const { rerender } = render(<VideoFrameReferencePicker projectId={12} onSelect={select} />);
  const oldSignal = mocks.query.mock.calls[0][2] as AbortSignal;
  rerender(<VideoFrameReferencePicker projectId={13} onSelect={select} />);
  expect(oldSignal.aborted).toBe(true);
  expect(await screen.findByText('暂无视频帧')).toBeInTheDocument();
  await act(async () => resolveOld({ success: true, data: {
    items: { data: [{ id: 501, resourceType: 'AI_IMAGE_RESULT', category: 'VIDEO_FRAME', name: 'Old project frame' }],
      total: 1, current: 1, pageSize: 20 }, episodeNumbers: [7], categoryCounts: {},
  } }));
  expect(screen.queryByRole('button', { name: '引用 Old project frame' })).not.toBeInTheDocument();
  expect(screen.getByText('暂无视频帧')).toBeInTheDocument();
  expect(select).not.toHaveBeenCalled();
});
