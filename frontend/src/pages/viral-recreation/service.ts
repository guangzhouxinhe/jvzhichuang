import { startMediaUpload } from '@/services/mediaUpload';
import { pointEstimatedRequest } from '@/services/point-estimate';

export type Shot = {
  storyboardId?: number;
  shotNo: number;
  startMs: number;
  endMs: number;
  observation: string;
  prompt: string;
  dialogue: string;
  productId?: number;
  skuId?: number;
  skuVersion?: number;
  videoTaskId?: number;
  videoUrl?: string;
  videoStatus?: string;
  videoError?: string;
};
export type Task = {
  imageModelId: number;
  textModelId: number;
  id: number;
  projectId: number;
  name: string;
  status: string;
  version: number;
  sourceUrl: string;
  retryable: boolean;
  errorMessage?: string;
  episodeNo?: number;
  shots: Shot[];
  videoModelId: number;
  durationSeconds: number;
  createdAt: string;
  exportStatus?: string;
  downloadUrl?: string;
  exportError?: string;
};
export async function api<T>(
  project: number,
  path = '',
  data?: unknown,
  method = 'POST',
) {
  const res = await pointEstimatedRequest<{
    data: T;
    success: boolean;
    errorMessage?: string;
  }>(
    `/api/projects/${project}/recreations${path}`,
    data === undefined ? {} : { method, data },
  );
  if (!res.success) throw new Error(res.errorMessage || '请求失败');
  return res.data;
}
export async function upload(
  file: File,
  projectId: number,
  progress: (n: number) => void,
) {
  const video = document.createElement('video');
  const url = URL.createObjectURL(file);
  let durationSeconds: number;
  try {
    durationSeconds = await new Promise<number>((resolve, reject) => {
      video.preload = 'metadata';
      video.onloadedmetadata = () => resolve(Number(video.duration.toFixed(2)));
      video.onerror = () =>
        reject(new Error('无法读取原片，请上传可播放的 MP4 或 MOV 文件'));
      video.src = url;
    });
  } finally {
    URL.revokeObjectURL(url);
  }
  if (
    !Number.isFinite(durationSeconds) ||
    durationSeconds < 0.1 ||
    durationSeconds > 1800
  )
    throw new Error('视频时长需在 0.1 秒到 30 分钟之间');
  const handle = await startMediaUpload(file, {
    projectId,
    onProgress: (p) => progress(Math.round(p.percent * 100)),
  });
  const media = await handle.attempt;
  return {
    durationSeconds,
    fileName: file.name,
    storagePath: media.objectKey,
    uploadSessionToken: media.sessionToken,
    mimeType: media.contentType,
    fileSize: media.size,
  };
}
