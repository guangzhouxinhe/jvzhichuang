import { queryStoryboardVideoFrames, type StoryboardShot } from './service';
import { videoContinuationApi, type TailProgress } from './video-continuation-service';

export type CanvasFrame = { name: string; thumbnailUrl: string; from?: number };
export type TailNode = {
  from?: number; sourceResultId: number; keepAudio: boolean; status: string; previewUrl?: string;
};
export type CanvasOrigins = { frames: Record<number, CanvasFrame>; tails: Record<number, TailNode> };

// Only resolve a source in this episode. An old result must never be rebound to the current version.
export async function loadCanvasFrames(projectId: number, episodeNo: number, shots: StoryboardShot[], signal: AbortSignal) {
  const frames: Record<number, CanvasFrame> = {};
  for (let current = 1; !signal.aborted; current++) {
    const { data: { items } } = await queryStoryboardVideoFrames(projectId, { episodeNo, current, pageSize: 50 }, signal);
    for (const item of items.data) {
      if (item.resourceType !== 'AI_IMAGE_RESULT') continue;
      const matches = shots.filter(shot => shot.shotNo === item.shotNo);
      frames[item.id] = { name: item.name, thumbnailUrl: item.thumbnailUrl,
        from: matches.length === 1 && item.episodeNo === episodeNo ? matches[0].id : undefined };
    }
    if (!items.data.length || current * items.pageSize >= items.total) break;
  }
  return frames;
}

export async function loadCanvasTail(projectId: number, shotId: number, shots: StoryboardShot[], signal: AbortSignal) {
  const api = videoContinuationApi(projectId, shotId);
  const { data: { enabled, sourceResultId, keepAudio } } = await api.settings();
  if (!enabled || !sourceResultId || signal.aborted) return;
  let from = shots.find(shot => shot.currentVideoResultId === sourceResultId)?.id;
  if (!from) {
    const source = (await api.sources()).data.find(item => item.resultId === sourceResultId);
    from = shots.find(shot => shot.id === source?.storyboardId)?.id;
  }
  const node: TailNode = { from, sourceResultId, keepAudio, status: '尚未准备' };
  try {
    const { data } = await api.find(sourceResultId, keepAudio);
    if (!data || signal.aborted) return node;
    const progress: TailProgress = await api.progress(data.id);
    const status = progress.clip?.status ?? progress.preparation.status;
    node.previewUrl = progress.previewUrl;
    node.status = status === 'FAILED' ? '准备失败' : status === 'REGISTRATION_REQUIRED' ? '片段不可用' : '准备中…';
  } catch { node.status = '预览暂不可用'; }
  return node;
}
