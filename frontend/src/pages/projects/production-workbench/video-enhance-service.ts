import { request } from '@umijs/max';
import type { ApiResponse } from './service';
import type { SubtitleEraseTask } from './subtitle-erase-service';

export type EnhanceTask = Omit<SubtitleEraseTask, 'method' | 'quality'>;
export type EnhanceSource = { resultId: number; storyboardNo: number; videoUrl: string; coverUrl?: string };
export type EnhancePreview = { width: number; height: number; duration: number; upscale: boolean };

async function read<T>(path: string, options: Record<string, unknown>) {
  const response = await request<ApiResponse<T>>(path, { skipErrorHandler: true, ...options });
  if (!response.success || !response.data) throw new Error(response.errorMessage || '画质增强请求失败');
  return response.data;
}

const submit = (path: string, key: string) => read<EnhanceTask>(path, {
  method: 'POST', headers: { 'Idempotency-Key': key },
});
const source = (project: number, result: number) => `/api/projects/${project}/ai-video-results/${result}`;
export const previewEnhancement = (project: number, result: number, signal: AbortSignal) =>
  read<EnhancePreview>(`${source(project, result)}/enhancement-preview`, { signal });
export const createEnhancement = (project: number, result: number, key: string) =>
  submit(`${source(project, result)}/enhancement`, key);
export const queryEnhancements = (project: number, ids: number[], signal?: AbortSignal) =>
  read<EnhanceTask[]>(`/api/projects/${project}/video-enhance-tasks`, {
    params: { storyboardIds: ids.join(',') }, signal,
  });
export const retryEnhancement = (project: number, id: number, key: string) =>
  submit(`/api/projects/${project}/video-enhance-tasks/${id}/retry`, key);
