import {
  type AiVideoTask,
  type AiVideoResult,
  queryStoryboardWorkspace,
  type StoryboardShot,
  type StoryboardWorkspacePage,
  type StoryboardMediaSummary,
} from './service';

export const STORYBOARD_PAGE_SIZE = 20;
const positiveInteger = (value: string | null) => {
  const parsed = Number(value);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : undefined;
};

export function readStoryboardTarget(search: string) {
  const params = new URLSearchParams(search);
  const episodeNo = positiveInteger(params.get('episodeNo'));
  if (!episodeNo) return {};
  return {
    episodeNo,
    current: positiveInteger(params.get('current')) || 1,
    storyboardId: positiveInteger(params.get('storyboardId')),
  };
}

export type VideoWorkbenchSelection = {
  episodeNo: number;
  storyboardId?: number;
  localTime?: number;
  mediaKey?: string;
  zoom?: number;
};

export function readVideoWorkbenchSelection(value: string | null): VideoWorkbenchSelection | undefined {
  try {
    const parsed = JSON.parse(value || 'null');
    if (!parsed || !Number.isSafeInteger(parsed.episodeNo) || parsed.episodeNo <= 0) return undefined;
    return {
      episodeNo: parsed.episodeNo,
      storyboardId: Number.isSafeInteger(parsed.storyboardId) && parsed.storyboardId > 0 ? parsed.storyboardId : undefined,
      localTime: Number.isFinite(parsed.localTime) && parsed.localTime >= 0 ? parsed.localTime : undefined,
      mediaKey: typeof parsed.mediaKey === 'string' ? parsed.mediaKey : undefined,
      zoom: Number.isFinite(parsed.zoom) && parsed.zoom >= 1 && parsed.zoom <= 8 ? parsed.zoom : undefined,
    };
  } catch {
    return undefined;
  }
}

export const storyboardEditPath = (
  projectId: number,
  shot: StoryboardShot,
  index: number,
) =>
  `/projects/${projectId}/production-workbench/storyboard?episodeNo=${shot.episodeNo}&current=${Math.floor(index / STORYBOARD_PAGE_SIZE) + 1}&storyboardId=${shot.id}`;

export async function loadVideoEpisode(
  projectId: number,
  episodeNo?: number,
  obsolete: () => boolean = () => false,
): Promise<StoryboardWorkspacePage> {
  const first = await queryStoryboardWorkspace(projectId, {
    episodeNo,
    current: 1,
    pageSize: 100,
  });
  if (obsolete())
    throw new DOMException('Obsolete episode request', 'AbortError');
  if (!first.data) throw new Error('分镜加载失败');
  const data = first.data;
  const shots = [...data.storyboards];
  let current = 1;
  while (shots.length < data.total) {
    if (!shots.length) throw new Error('分镜分页不完整，请重新加载');
    const next = await queryStoryboardWorkspace(projectId, {
      episodeNo: data.episodeNo,
      current: ++current,
      pageSize: data.pageSize || 100,
    });
    if (obsolete())
      throw new DOMException('Obsolete episode request', 'AbortError');
    const ids = new Set(shots.map((shot) => shot.id));
    const additional =
      next.data?.storyboards?.filter((shot) => !ids.has(shot.id)) || [];
    if (!additional.length) throw new Error('分镜分页不完整，请重新加载');
    shots.push(...additional);
  }
  return { ...data, storyboards: shots };
}

export function normalizeVideoHistory(
  pages: StoryboardMediaSummary['videoHistory'] = [],
): AiVideoResult[] {
  return pages.flatMap((page) => page.data.map((result) => ({
    ...result,
    storyboardId: result.storyboardId || page.storyboardId,
  })));
}

export function getShotState(shot: StoryboardShot, tasks: AiVideoTask[], history: AiVideoResult[] = []) {
  const results = [...history, ...tasks.filter((task) => task.storyboardId === shot.id).flatMap((task) => task.results || [])]
    .filter((result) => result.storyboardId === shot.id && result.status === 'ACTIVE' && result.videoUrl)
    .sort((a, b) => b.id - a.id);
  const boundResult = results.find((item) => item.id === shot.currentVideoResultId);
  const result = boundResult
    || results.find((item) => item.isSelected) || results[0];
  const videoCover = shot.currentShotVideoUrl ? undefined
    : (shot.currentVideoUrl ? boundResult : result)?.coverUrl;
  const coverSources = [...new Set(
    [videoCover, shot.firstFrameThumbnailUrl, shot.firstFrameUrl]
      .filter((url): url is string => Boolean(url?.trim())),
  )];
  const src = shot.currentShotVideoUrl || shot.currentVideoUrl || result?.videoUrl || undefined;
  const mediaKey = shot.currentShotVideoUrl
    ? `shot-compose:${shot.id}:${shot.currentShotResultId || 'bound'}`
    : shot.currentVideoUrl
      ? `storyboard:${shot.id}:${shot.currentVideoResultId || 'bound'}`
      : result
        ? `result:${result.id}`
        : undefined;
  const task = tasks
    .filter((item) => item.storyboardId === shot.id)
    .sort((a, b) => b.id - a.id)[0];
  const kind = src
    ? 'ready'
    : task && ['PENDING', 'SUBMITTING', 'GENERATING'].includes(task.status)
      ? 'generating'
      : task?.status === 'FAILED'
        ? 'failed'
        : 'pending';
  const labels = {
    ready: '已就绪',
    generating: '生成中',
    failed: '生成失败',
    pending: '待生成',
  };
  return {
    src,
    cover: coverSources[0],
    coverSources,
    kind,
    label: kind === 'generating' && task?.executionPhase === 'AVATAR_PREPARING' ? '智能虚拟化中' : labels[kind],
    error: task?.errorMessage,
    sourceLabel: shot.currentShotVideoUrl ? '单镜头合成结果' : '分镜原始视频',
    mediaKey,
  };
}

export function reconcileSelectedStoryboardId(
  previousId: number | undefined,
  storyboards: StoryboardShot[],
) {
  return storyboards.some((shot) => shot.id === previousId)
    ? previousId
    : storyboards[0]?.id;
}

export const formatVideoTime = (seconds: number) => {
  const safe = Number.isFinite(seconds) ? Math.max(0, Math.floor(seconds)) : 0;
  return `${String(Math.floor(safe / 60)).padStart(2, '0')}:${String(safe % 60).padStart(2, '0')}`;
};
