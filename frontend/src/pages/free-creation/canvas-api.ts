import { request } from '@umijs/max';
import {
  startMediaUpload,
  type MediaUploadHandle,
} from '@/services/mediaUpload';

export type BoardFields = {
  name: string;
  description?: string;
  startDate?: string;
  endDate?: string;
};
export type CanvasBoard = BoardFields & {
  id: number;
  revision: number;
  nodeCount: number;
  coverId?: number;
  coverUrl?: string;
  createdAt: string;
  updatedAt: string;
  deletedAt?: string;
};
export type AssetKind = 'IMAGE' | 'VIDEO' | 'AUDIO';
export type CanvasAsset = {
  favorite?: boolean;
  outputId?: number;
  id: number;
  canvasId: number;
  kind: AssetKind;
  name: string;
};
export type BoardLayout = {
  drafts?: { id: string; data: { runs?: number[] } }[];
  assets?: { data: { reference: { id: number } } }[];
};
export type CanvasDocument = {
  name: string;
  data: BoardLayout;
  revision: number;
  runs: { nodeId: string; creationId: number }[];
};
export type CanvasVersion = { id: number; name?: string; createdAt: string };

export async function canvasApi<T>(
  path: string,
  method = 'GET',
  data?: unknown,
  signal?: AbortSignal,
): Promise<T> {
  const result = await request<{
    success: boolean;
    data: T;
    errorMessage?: string;
  }>(`/api/free-canvases${path}`, {
    method,
    data,
    signal,
    skipErrorHandler: true,
  });
  if (!result.success) throw new Error(result.errorMessage || '画布请求失败');
  return result.data;
}

const pendingUploads = new WeakMap<
  File,
  {
    board: number;
    task: MediaUploadHandle;
    progress?: (percent: number) => void;
  }
>();

export async function uploadAsset(
  id: number,
  file: File,
  kind: AssetKind,
  progress?: (percent: number) => void,
  signal?: AbortSignal,
) {
  const limit = kind === 'VIDEO' ? 500 : 50;
  if (!file.size || file.size > limit * 1024 * 1024)
    throw new Error(`文件为空或超过 ${limit} MB`);
  if (
    !file.type.toUpperCase().startsWith(`${kind}/`) ||
    !/^(image\/(jpeg|png|webp|gif)|video\/(mp4|quicktime|webm)|audio\/(mpeg|mp3|wav|x-wav|mp4|x-m4a))$/i.test(
      file.type,
    )
  )
    throw new Error('不支持该文件格式');
  signal?.throwIfAborted();
  const previous = pendingUploads.get(file);
  const retry =
    previous?.board === id &&
    Date.parse(previous.task.session.expiresAt) > Date.now();
  const task = retry
    ? previous.task
    : await startMediaUpload(file, {
        onProgress: ({ percent }) =>
          (pendingUploads.get(file)?.progress ?? progress)?.(
            Math.round(percent * 100),
          ),
      });
  pendingUploads.set(file, { board: id, task, progress });
  const cancel = () => task.cancel();
  signal?.addEventListener('abort', cancel, { once: true });
  if (signal?.aborted) cancel();
  try {
    const { sessionToken } = await (retry ? task.retry() : task.attempt);
    const asset = await canvasApi<number>(
      `/${id}/assets`,
      'POST',
      { token: sessionToken, name: file.name, kind },
      signal,
    );
    pendingUploads.delete(file);
    return asset;
  } finally {
    if (signal?.aborted) pendingUploads.delete(file);
    signal?.removeEventListener('abort', cancel);
  }
}
