import { beforeEach, expect, it, vi } from 'vitest';
import { request } from '@umijs/max';
import { videoContinuationApi } from './video-continuation-service';

vi.mock('@umijs/max', () => ({ request: vi.fn() }));
beforeEach(() => vi.resetAllMocks());

it('keeps preparation and copy retries on their own scoped endpoints', async () => {
  vi.mocked(request).mockResolvedValue({ data: {} });
  const api = videoContinuationApi(2, 3);
  await api.retryPreparation(7);
  await api.retryClip(8);
  expect(request).toHaveBeenNthCalledWith(1,
    '/api/projects/2/storyboards/3/video-continuation/preparations/7/retry', { method: 'POST' });
  expect(request).toHaveBeenNthCalledWith(2,
    '/api/projects/2/storyboards/3/video-continuation/clips/8/retry', { method: 'POST' });
});

it('loads a ready clip and its private preview without submitting generation', async () => {
  vi.mocked(request)
    .mockResolvedValueOnce({ data: { id: 7, sourceResultId: 9, keepAudio: false, status: 'PREPARED', clipId: 8 } })
    .mockResolvedValueOnce({ data: { id: 8, sourceResultId: 9, keepAudio: false, status: 'READY', materialId: 10 } })
    .mockResolvedValueOnce({ data: { url: '/materials/1/2/video-clips/8/original.mp4' } });
  const result = await videoContinuationApi(2, 3).progress(7);
  expect(result.previewUrl).toBe('/materials/1/2/video-clips/8/original.mp4');
  expect(result.clip?.status).toBe('READY');
  expect(vi.mocked(request).mock.calls.map(([url]) => url)).toEqual([
    '/api/projects/2/storyboards/3/video-continuation/preparations/7',
    '/api/projects/2/storyboards/3/video-continuation/clips/8',
    '/api/projects/2/storyboards/3/video-continuation/clips/8/preview',
  ]);
});

it('leaves failed preparations visible without automatic retry or preview', async () => {
  vi.mocked(request).mockResolvedValueOnce({ data: { id: 7, status: 'FAILED', errorMessage: 'Probe failed' } });
  const result = await videoContinuationApi(2, 3).progress(7);
  expect(result.preparation.errorMessage).toBe('Probe failed');
  expect(result.clip).toBeUndefined();
  expect(result.previewUrl).toBeUndefined();
  expect(request).toHaveBeenCalledTimes(1);
});

it('does not request a preview while a clip is still copying', async () => {
  vi.mocked(request)
    .mockResolvedValueOnce({ data: { id: 7, status: 'PREPARED', clipId: 8 } })
    .mockResolvedValueOnce({ data: { id: 8, status: 'COPYING' } });
  expect((await videoContinuationApi(2, 3).progress(7)).clip?.status).toBe('COPYING');
  expect(request).toHaveBeenCalledTimes(2);
});

it('saves frozen source and audio settings and prepares only the chosen source', async () => {
  vi.mocked(request).mockResolvedValue({ data: {} });
  const api = videoContinuationApi(2, 3);
  await api.save({ enabled: true, sourceResultId: 9, keepAudio: false });
  await api.prepare(9, false);
  expect(request).toHaveBeenNthCalledWith(1, '/api/projects/2/storyboards/3/video-continuation', {
    method: 'PUT', data: { enabled: true, sourceResultId: 9, keepAudio: false },
  });
  expect(request).toHaveBeenNthCalledWith(2, '/api/projects/2/storyboards/3/video-continuation/preparations', {
    method: 'POST', data: { sourceResultId: 9, keepAudio: false },
  });
});
