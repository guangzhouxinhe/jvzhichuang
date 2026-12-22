import { request } from '@umijs/max';
import type { ApiResponse } from '@/pages/ai-service-management/platform-service';

export type ProjectModelOption = {
  id: number;
  name: string;
  description?: string;
  constraints?: {
    duration?: { min: number; max: number; intelligent?: boolean };
    resolutions?: string[];
    image?: { minCount?: number; maxCount?: number };
    video?: { maxCount?: number; maxTotalDurationSeconds?: number };
    audio?: { maxCount?: number; minDurationSeconds?: number; maxDurationSeconds?: number; maxTotalDurationSeconds?: number };
  } | null;
};

export type ProjectAiModels = {
  textModels: ProjectModelOption[];
  imageModels: ProjectModelOption[];
  videoModels: ProjectModelOption[];
  audioModels: ProjectModelOption[];
};

export type ProjectAiConfig = {
  projectId: number;
  textModelId?: number | null;
  imageModelId?: number | null;
  videoModelId?: number | null;
  audioModelId?: number | null;
};

export type ProjectAiConfigFormValues = Omit<ProjectAiConfig, 'projectId'>;

export const querySharedModels = async (projectId: number) =>
  request<ApiResponse<ProjectAiModels>>(`/api/projects/${projectId}/ai/models`);

export const querySharedConfig = async (projectId: number) =>
  request<ApiResponse<ProjectAiConfig>>(`/api/projects/${projectId}/ai/config`);

export type Choice = ProjectAiConfigFormValues & { skill?: string | null };
export type Personal = {
  overrides: Choice;
  effective: Choice;
  models: ProjectAiModels;
  skills: { code: string; name: string; description?: string }[];
};
export const personalAi = (projectId: number, values?: Choice) =>
  request<ApiResponse<Personal>>(`/api/projects/${projectId}/ai/me`,
    values ? { method: 'PUT', data: values } : {});

// Coalesce the workbench's simultaneous model and default reads, never cache across visits.
const inflight = new Map<number, ReturnType<typeof personalAi>>();
function readPersonal(id: number) {
  const pending = inflight.get(id);
  if (pending) return pending;
  const result = personalAi(id).finally(() => inflight.delete(id));
  inflight.set(id, result);
  return result;
}
export const queryProjectAiModels = async (id: number) => ({data:(await readPersonal(id)).data.models});
export const queryProjectAiConfig = async (id: number) => ({data:(await readPersonal(id)).data.effective});

export const saveProjectAiConfig = async (
  projectId: number,
  values: ProjectAiConfigFormValues,
) =>
  request<ApiResponse<ProjectAiConfig>>(`/api/projects/${projectId}/ai/config`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    data: values,
  });
