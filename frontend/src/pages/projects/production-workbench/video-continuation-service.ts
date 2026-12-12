import { request } from '@umijs/max';
import type { ApiResponse } from './service';

export type ContinuationSettings = {
  enabled: boolean;
  sourceResultId: number | null;
  keepAudio: boolean;
};

export type ContinuationSource = {
  resultId: number;
  storyboardId: number;
  shotNo: number;
  durationSeconds: number | null;
  selected: boolean;
};

export type TailPreparation = {
  id: number;
  sourceResultId: number;
  keepAudio: boolean;
  status: 'PENDING' | 'PROBING' | 'PREPARED' | 'FAILED';
  clipId: number | null;
  errorMessage: string | null;
};

export type TailClip = {
  id: number;
  sourceResultId: number;
  keepAudio: boolean;
  status: 'PENDING' | 'CUTTING' | 'UPLOADED' | 'COPYING' | 'READY' | 'FAILED' | 'REGISTERING' | 'REGISTRATION_REQUIRED';
  materialId: number | null;
  errorMessage: string | null;
};

export type TailProgress = { preparation: TailPreparation; clip?: TailClip; previewUrl?: string };

export function videoContinuationApi(projectId: number, storyboardId: number) {
  const base = `/api/projects/${projectId}/storyboards/${storyboardId}/video-continuation`;
  return {
    settings: () => request<ApiResponse<ContinuationSettings & { available: boolean }>>(base),
    sources: () => request<ApiResponse<ContinuationSource[]>>(`${base}/sources`),
    sourcePreview: (resultId: number) => request<ApiResponse<{ url: string }>>(`${base}/sources/${resultId}/preview`),
    find: (sourceResultId: number, keepAudio: boolean) => request<ApiResponse<TailPreparation | null>>(`${base}/preparations`, {
      params: { sourceResultId, keepAudio },
    }),
    save: (data: ContinuationSettings) => request<ApiResponse<ContinuationSettings>>(base, { method: 'PUT', data }),
    prepare: (sourceResultId: number, keepAudio: boolean) => request<ApiResponse<TailPreparation>>(`${base}/preparations`, {
      method: 'POST', data: { sourceResultId, keepAudio },
    }),
    retryPreparation: (id: number) => request<ApiResponse<TailPreparation>>(`${base}/preparations/${id}/retry`, { method: 'POST' }),
    retryClip: (id: number) => request<ApiResponse<TailClip>>(`${base}/clips/${id}/retry`, { method: 'POST' }),
    async progress(id: number): Promise<TailProgress> {
      const { data: preparation } = await request<ApiResponse<TailPreparation>>(`${base}/preparations/${id}`);
      if (preparation.status !== 'PREPARED' || preparation.clipId == null) return { preparation };
      const { data: clip } = await request<ApiResponse<TailClip>>(`${base}/clips/${preparation.clipId}`);
      if (clip.status !== 'READY') return { preparation, clip };
      const { data: preview } = await request<ApiResponse<{ url: string }>>(`${base}/clips/${clip.id}/preview`);
      return { preparation, clip, previewUrl: preview.url };
    },
  };
}
