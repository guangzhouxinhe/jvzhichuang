import { request } from '@umijs/max';
import type { ApiResponse, CreateAiVideoTaskValues } from './service';

export type ContinuationChoice = {
  storyboardId: number;
  regenerate: boolean;
  breakBefore: boolean;
  keepAudio: boolean;
  sourceResultId: number | null;
};

export type ContinuationRun = {
  id: number;
  episodeNo: number;
  status:
    | 'PENDING'
    | 'RUNNING'
    | 'PAUSED'
    | 'CANCELING'
    | 'CANCELED'
    | 'SUCCEEDED';
  budgetLimit: number;
  reservedPoints: number;
  createdBy: number;
  available: boolean;
  canEdit: boolean;
  canGenerate: boolean;
  steps: {
    position: number;
    storyboardId: number;
    predecessorStoryboardId: number | null;
    sourceResultId: number | null;
    resultId: number | null;
    currentSelectedResultId: number | null;
    taskId: number | null;
    preparationFailed?: boolean;
    preparationUnavailable?: boolean;
    status:
      | 'WAITING'
      | 'PREPARING'
      | 'SUBMITTED'
      | 'SUBMIT_UNKNOWN'
      | 'RESULT_CONFLICT'
      | 'REUSED'
      | 'SUCCEEDED'
      | 'FAILED'
      | 'CANCELED'
      | 'SKIPPED';
    breakBefore: boolean;
    keepAudio: boolean;
    reservedPoints: number | null;
    attempts?: {
      taskId: number;
      status: string;
      reservedPoints: number;
      archivedAt: string;
    }[];
  }[];
};

export type ContinuationRunInput = {
  episodeNo: number;
  budget: number;
  choices: ContinuationChoice[];
  requests: CreateAiVideoTaskValues[];
};

export type ContinuationPreview = {
  totalPoints: number;
  paidBalance: number;
  sufficient: boolean;
  steps: {
    storyboardId: number;
    predecessorStoryboardId: number | null;
    reusedResultId: number | null;
    sourceResultId: number | null;
    breakBefore: boolean;
    keepAudio: boolean;
    pendingTail: boolean;
    points: number;
  }[];
};

export function videoContinuationRunApi(projectId: number) {
  const base = `/api/projects/${projectId}/video-continuation/runs`;
  return {
    availability: () =>
      request<ApiResponse<{ available: boolean; canStart: boolean }>>(
        `${base}/availability`,
      ),
    preview: (data: Omit<ContinuationRunInput, 'budget'>) =>
      request<ApiResponse<ContinuationPreview>>(`${base}/preview`, {
        method: 'POST',
        data,
      }),
    latest: (episodeNo: number) =>
      request<ApiResponse<ContinuationRun | null>>(`${base}/latest`, {
        params: { episodeNo },
      }),
    status: (runId: number) =>
      request<ApiResponse<ContinuationRun>>(`${base}/${runId}`),
    retryPreparation: (runId: number, storyboardId: number) =>
      request<ApiResponse<ContinuationRun>>(
        `${base}/${runId}/steps/${storyboardId}/retry-preparation`,
        { method: 'POST' },
      ),
    retry: (runId: number, storyboardId: number, confirmedTaskId: number) =>
      request<ApiResponse<ContinuationRun>>(
        `${base}/${runId}/steps/${storyboardId}/retry`,
        {
          method: 'POST',
          data: { confirmedTaskId },
        },
      ),
    conflictPreview: (runId: number, storyboardId: number, resultId: number) =>
      request<ApiResponse<{ url: string }>>(
        `${base}/${runId}/conflicts/${storyboardId}/results/${resultId}/preview`,
      ),
    start: (data: ContinuationRunInput) =>
      request<ApiResponse<ContinuationRun>>(base, { method: 'POST', data }),
    control: (runId: number, action: 'PAUSE' | 'RESUME' | 'CANCEL') =>
      request<ApiResponse<ContinuationRun>>(`${base}/${runId}/control`, {
        method: 'POST',
        data: { action },
      }),
    resolveConflict: (
      runId: number,
      storyboardId: number,
      confirmedSelection: number | null,
      acceptCandidate: boolean,
    ) =>
      request<ApiResponse<ContinuationRun>>(
        `${base}/${runId}/conflicts/${storyboardId}`,
        {
          method: 'POST',
          data: { confirmedSelection, acceptCandidate },
        },
      ),
  };
}
