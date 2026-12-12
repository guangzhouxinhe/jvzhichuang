import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { StoryboardShot } from './service';
import {
  getShotState,
  loadVideoEpisode,
  normalizeVideoHistory,
  reconcileSelectedStoryboardId,
  readStoryboardTarget,
  readVideoWorkbenchSelection,
  storyboardEditPath,
} from './video-workbench-state';

const mocks = vi.hoisted(() => ({ query: vi.fn() }));
vi.mock('./service', () => ({ queryStoryboardWorkspace: mocks.query }));
const shot = {
  id: 31,
  episodeNo: 2,
  shotNo: 23,
  durationSeconds: 8,
} as StoryboardShot;

describe('video workbench state', () => {
  it('previews an active generated result and its cover before it is selected', () => {
    const result = { id: 9, storyboardId: shot.id, status: 'ACTIVE', videoUrl: '/generated.mp4', coverUrl: '/cover.jpg' };
    const state = getShotState(shot, [], [result as any]);
    expect(state.kind).toBe('ready');
    expect(state.src).toBe('/generated.mp4');
    expect(state.cover).toBe('/cover.jpg');
    expect(state.mediaKey).toBe('result:9');
    expect(getShotState(shot, [], [{ ...result, status: 'DELETED' } as any]).kind).toBe('pending');
  });
  it('restores storyboard identity from the history page before resolving a result', () => {
    const history = normalizeVideoHistory([
      {
        storyboardId: shot.id,
        current: 1,
        pageSize: 8,
        total: 1,
        data: [{ id: 700, storyboardId: shot.id, taskId: 701, status: 'ACTIVE', videoUrl: '/generated-700.mp4', storagePath: '', isSelected: false }],
      },
    ]);
    expect(getShotState(shot, [], history).src).toBe('/generated-700.mp4');
  });
  it('keeps the selected composed media identity separate from historical results', () => {
    const state = getShotState(
      { ...shot, currentShotVideoUrl: '/composed.mp4', currentShotResultId: 7, currentVideoUrl: '/raw.mp4' },
      [],
      [{ id: 9, storyboardId: shot.id, status: 'ACTIVE', videoUrl: '/old.mp4', coverUrl: '/old.jpg' } as any],
    );
    expect(state.src).toBe('/composed.mp4');
    expect(state.mediaKey).toBe('shot-compose:31:7');
    expect(state.cover).toBeUndefined();
  });
  it('uses the bound video cover even without a storyboard first frame', () => {
    const bound = { ...shot, currentVideoUrl: '/bound.mp4', currentVideoResultId: 9 };
    const history = [
      { id: 10, storyboardId: shot.id, status: 'ACTIVE', videoUrl: '/new.mp4', coverUrl: '/new.jpg' },
      { id: 9, storyboardId: shot.id, status: 'ACTIVE', videoUrl: '/playback/9', coverUrl: '/bound.jpg' },
    ] as any;
    expect(getShotState(bound, [], history).cover).toBe('/bound.jpg');
    expect(getShotState(bound, [], history.slice(0, 1)).cover).toBeUndefined();
  });
  it('keeps a bound result identity stable when its signed URL refreshes', () => {
    const first = getShotState({ ...shot, currentVideoUrl: '/signed-a.mp4', currentVideoResultId: 12 }, [], []);
    const refreshed = getShotState({ ...shot, currentVideoUrl: '/signed-b.mp4', currentVideoResultId: 12 }, [], []);
    expect(first.mediaKey).toBe('storyboard:31:12');
    expect(refreshed.mediaKey).toBe(first.mediaKey);
  });
  beforeEach(() => vi.clearAllMocks());
  it('loads every page using the actual server page size', async () => {
    mocks.query
      .mockResolvedValueOnce({
        data: {
          episodes: [{ episodeNo: 2 }],
          episodeNo: 2,
          current: 1,
          pageSize: 1,
          total: 2,
          storyboards: [shot],
        },
      })
      .mockResolvedValueOnce({
        data: {
          episodeNo: 2,
          current: 2,
          pageSize: 1,
          total: 2,
          storyboards: [{ ...shot, id: 32 }],
        },
      });
    const result = await loadVideoEpisode(44, 2);
    expect(result.storyboards.map((item) => item.id)).toEqual([31, 32]);
    expect(mocks.query).toHaveBeenLastCalledWith(44, {
      episodeNo: 2,
      current: 2,
      pageSize: 1,
    });
  });
  it('does not treat an incomplete page as a complete episode', async () => {
    mocks.query.mockResolvedValue({
      data: {
        episodes: [],
        episodeNo: 2,
        current: 1,
        pageSize: 1,
        total: 2,
        storyboards: [],
      },
    });
    await expect(loadVideoEpisode(44, 2)).rejects.toThrow();
  });
  it('prefers the composed video and does not hide it when a later generation failed', () => {
    const state = getShotState(
      {
        ...shot,
        currentShotVideoUrl: '/composed.mp4',
        currentVideoUrl: '/raw.mp4',
      },
      [],
    );
    expect(state.src).toBe('/composed.mp4');
    expect(state.kind).toBe('ready');
    expect(state.sourceLabel).toBe('单镜头合成结果');
  });
  it('does not mistake a first frame for a playable video', () => {
    expect(
      getShotState({ ...shot, firstFrameUrl: '/frame.jpg' }, []).kind,
    ).toBe('pending');
    expect(
      getShotState(shot, [{ id: 5, storyboardId: 31, status: 'FAILED' } as any])
        .kind,
    ).toBe('failed');
  });
  it('links by real shot id and its list position instead of shot number', () => {
    expect(storyboardEditPath(44, shot, 21)).toBe(
      '/projects/44/production-workbench/storyboard?episodeNo=2&current=2&storyboardId=31',
    );
  });
  it('preserves an inserted active ID and selects the first remaining shot after deletion', () => {
    expect(reconcileSelectedStoryboardId(31, [{ ...shot, id: 99 }, shot])).toBe(31);
    expect(reconcileSelectedStoryboardId(31, [{ ...shot, id: 99 }])).toBe(99);
    expect(reconcileSelectedStoryboardId(31, [])).toBeUndefined();
  });
  it('validates route parameters and ignores unsafe targets', () => {
    expect(
      readStoryboardTarget('?episodeNo=2&current=3&storyboardId=31'),
    ).toEqual({ episodeNo: 2, current: 3, storyboardId: 31 });
    expect(
      readStoryboardTarget('?episodeNo=-1&current=NaN&storyboardId=oops'),
    ).toEqual({});
  });
  it('restores only scoped navigation fields and rejects malformed values', () => {
    expect(readVideoWorkbenchSelection(JSON.stringify({
      episodeNo: 2, storyboardId: 31, localTime: 4.5, mediaKey: 'result:9', zoom: 2, videoUrl: '/signed.mp4',
    }))).toEqual({ episodeNo: 2, storyboardId: 31, localTime: 4.5, mediaKey: 'result:9', zoom: 2 });
    expect(readVideoWorkbenchSelection(JSON.stringify({ episodeNo: 2, localTime: -1 }))).toEqual({ episodeNo: 2 });
    expect(readVideoWorkbenchSelection('{bad json')).toBeUndefined();
  });
});
