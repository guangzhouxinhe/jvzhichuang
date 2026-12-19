import { pointEstimatedRequest as request } from '@/services/point-estimate';

export type Task = {
  taskKey: string;
  type: string;
  title: string;
  projectId?: number;
  projectName?: string;
  creatorId: number;
  creatorName: string;
  statusGroup: string;
  domainStatus: string;
  progress?: number | null;
  phase?: string;
  createdAt: string;
  completedAt?: string;
  restricted: boolean;
  destination?: string;
  resultSummary?: string;
  warningSummary?: string;
  childCounts: Record<string, number>;
  allowedActions: string[];
  scriptRecovery?: ScriptRecovery;
};
export type ScriptRecovery = {
  executionId?: number;
  analysis?: { status: string; progress: number; stage?: string; normalizationStatus: string; recognized: number; total: number };
  settlement: {
    status: string; reason?: string; frozenPoints: number; settledPoints: number;
    recordedCalls: number; confirmedCalls: number; unverifiedAttempts: number;
    canReview: boolean; version: number; exemptCalls?: number[];
    history?: { outcome: string; reason: string; actor?: number; time: string }[];
  };
  dispatch?: {
    status: string; total: number; pending: number; dispatched: number; generationFailed: number;
    protectedCount: number; dispatchFailed: number; blockedFunds: number; deferred: number; inFlight: number;
    version: number; controlRevision: number; reason?: string; operator?: string; changedAt?: string; canControl: boolean;
  };
};
export type DispatchPreview = { episodes: number; estimatedPoints: number; availablePoints?: number };
export type TaskPage = {
  items: Task[];
  total: number;
  page: number;
  pageSize: number;
  canViewTeamTasks: boolean;
};
export type Summary = { total: number; counts: Record<string, number> };
export type ContentItem = { id?: number; url?: string; thumbnailUrl?: string; width?: number; height?: number; selected?: boolean; [key: string]: unknown };
export type ContentSection = {
  key: string;
  title: string;
  kind: 'TEXT' | 'FIELDS' | 'IMAGE' | 'VIDEO' | 'AUDIO' | 'STRUCTURED' | 'BUSINESS_STAGE';
  availability: 'AVAILABLE' | 'PENDING' | 'NOT_RECORDED' | 'DELETED' | 'RESTRICTED' | 'UNSUPPORTED';
  sourceVersion?: string;
  preview?: string | null;
  fields: { label: string; value: string }[];
  items: ContentItem[];
  hasMore: boolean;
};
export type TaskContent = { schemaVersion: number; taskKey: string; contentRevision: string; sections: ContentSection[] };
export type TaskContentSection = { taskKey: string; sectionKey: string; availability: ContentSection['availability']; text: string; hasMore: boolean; nextOffset?: number };
export type TaskContentItems = { taskKey: string; sectionKey: string; availability: ContentSection['availability']; items: ContentItem[]; page: number; pageSize: number; hasMore: boolean; nextPage?: number };
export type Query = {
  scope: string;
  page: number;
  pageSize: number;
  type?: string;
  statusGroup?: string;
  projectId?: string;
  creatorId?: string;
  createdFrom?: string;
  createdTo?: string;
};
const base = (tenant: number) => `/api/tenants/${tenant}/production-tasks`;
async function read<T>(
  url: string,
  options: Record<string, unknown> = {},
): Promise<T> {
  const response = await request<{
    success: boolean;
    data: T;
    errorMessage?: string;
  }>(url, { skipErrorHandler: true, ...options });
  if (!response.success)
    throw new Error(response.errorMessage || '任务加载失败');
  return response.data;
}
export const listTasks = (tenant: number, query: Query, signal?: AbortSignal) =>
  read<TaskPage>(base(tenant), { params: query, signal });
export const taskSummary = (
  tenant: number,
  query: Query,
  signal?: AbortSignal,
) => read<Summary>(`${base(tenant)}/summary`, { params: query, signal });
export const taskDetail = (tenant: number, key: string, signal?: AbortSignal) =>
  read<Task>(`${base(tenant)}/${encodeURIComponent(key)}`, { signal });
const recoveryUrl = (tenant: number, key: string, segment: string) =>
  `${base(tenant)}/${encodeURIComponent(key)}/recovery/${segment}`;
export const previewScriptDispatch = (tenant: number, key: string, signal?: AbortSignal) =>
  read<DispatchPreview>(recoveryUrl(tenant, key, 'dispatch'), { signal });
export const controlScriptDispatch = (tenant: number, key: string,
  data: { version: number; revision: number; paused: boolean; reason: string }) =>
  read<Task>(recoveryUrl(tenant, key, 'dispatch'), { method: 'POST', data });
export const reviewScriptSettlement = (tenant: number, key: string,
  data: { executionId: number; note: string; action: string; version: number }) =>
  read<Task>(recoveryUrl(tenant, key, 'settlement'), { method: 'POST', data });
export const taskContent = (tenant: number, key: string, signal?: AbortSignal) =>
  read<TaskContent>(`${base(tenant)}/${encodeURIComponent(key)}/content`, { signal });
export const taskContentSection = (tenant: number, key: string, sectionKey: string, offset: number, signal?: AbortSignal) =>
  read<TaskContentSection>(`${base(tenant)}/${encodeURIComponent(key)}/content/${encodeURIComponent(sectionKey)}`, { params: { offset }, signal });
export const taskContentItems = (tenant: number, key: string, sectionKey: string, page: number, pageSize = 20, signal?: AbortSignal) =>
  read<TaskContentItems>(`${base(tenant)}/${encodeURIComponent(key)}/content/${encodeURIComponent(sectionKey)}`, { params: { page, pageSize }, signal });
export const taskChildren = (
  tenant: number,
  key: string,
  query: Query,
  signal?: AbortSignal,
) =>
  read<TaskPage>(`${base(tenant)}/${encodeURIComponent(key)}/children`, {
    params: query,
    signal,
  });
export const controlTask = (
  tenant: number,
  key: string,
  action: string,
  idempotencyKey: string,
  signal?: AbortSignal,
) =>
  read<Task>(
    `${base(tenant)}/${encodeURIComponent(key)}/${action.toLowerCase()}`,
    { method: 'POST', headers: { 'Idempotency-Key': idempotencyKey }, signal },
  );
