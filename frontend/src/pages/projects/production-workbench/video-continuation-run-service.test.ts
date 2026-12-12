import { request } from '@umijs/max';
import { beforeEach, expect, it, vi } from 'vitest';
import { videoContinuationRunApi } from './video-continuation-run-service';

vi.mock('@umijs/max', () => ({ request: vi.fn() }));
beforeEach(() => vi.resetAllMocks());

it('submits the explicitly confirmed budget and choices without changing them', async () => {
  vi.mocked(request).mockResolvedValue({ data: { id: 7 } });
  const input = {
    episodeNo: 3, budget: 42,
    choices: [{ storyboardId: 9, regenerate: false, breakBefore: false, keepAudio: false, sourceResultId: null }],
    requests: [],
  };
  const result = await videoContinuationRunApi(2).start(input);
  expect(result.data.id).toBe(7);
  expect(request).toHaveBeenCalledExactlyOnceWith('/api/projects/2/video-continuation/runs', {
    method: 'POST', data: input,
  });
});

it('scopes recovery and conflict confirmation to the project and frozen run', async () => {
  vi.mocked(request).mockResolvedValue({ data: null });
  const api = videoContinuationRunApi(2);
  await api.preview({ episodeNo: 3, choices: [], requests: [] });
  await api.latest(3);
  await api.status(7);
  await api.control(7, 'PAUSE');
  await api.resolveConflict(7, 9, 8, false);
  expect(vi.mocked(request).mock.calls).toEqual([
    ['/api/projects/2/video-continuation/runs/preview', {
      method: 'POST', data: { episodeNo: 3, choices: [], requests: [] },
    }],
    ['/api/projects/2/video-continuation/runs/latest', { params: { episodeNo: 3 } }],
    ['/api/projects/2/video-continuation/runs/7'],
    ['/api/projects/2/video-continuation/runs/7/control', { method: 'POST', data: { action: 'PAUSE' } }],
    ['/api/projects/2/video-continuation/runs/7/conflicts/9', {
      method: 'POST', data: { confirmedSelection: 8, acceptCandidate: false },
    }],
  ]);
});
