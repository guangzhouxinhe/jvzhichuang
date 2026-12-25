import { request } from '@umijs/max';
import type { AudioReference } from '@/pages/asset-library/audio-service';
import { startMediaUpload } from '@/services/mediaUpload';
import { readReferenceMetadata } from '@/pages/free-creation/reference-metadata';
import { shortAudioError } from '@/utils/reference-audio';
import { createCreation, getCreation, getCreationDownload, type CreationRequest } from '@/pages/free-creation/api';
import { loadCreationModels } from '@/pages/free-creation/service';
import { draftError, newDraft, requestFromDraft } from '@/pages/free-creation/draft';
import type { ReferenceDraft } from '@/pages/free-creation/ReferenceFiles';
import {
  type ApiResponse,
  type StoryboardAssetReferenceInput,
  saveAiImageResultAsMaterial,
  saveAiVideoResultAsMaterial,
  saveAiVoiceResultAsMaterial,
  saveEpisodeVideoMaterial,
  saveShotComposeResultAsMaterial,
} from './service';
import { bindStoryboardImageUpload } from './storyboard-image-upload';

type MediaKind = 'IMAGE' | 'VIDEO' | 'AUDIO';
export type CanvasReference = { kind: MediaKind; resourceType: string; id: number; name?: string; category?: string };
export type CanvasInput = { kind: MediaKind; sourceType: string; sourceId: number; title: string };
export type CanvasBinding = { bindingId: number; binding?: StoryboardAssetReferenceInput };
type CanvasCreationReference = CreationRequest['references'][number] & { file?: string; name?: string };
export type CanvasCreation = Omit<CreationRequest, 'references'> & { references: CanvasCreationReference[] };

export function canvasCreation(signal: AbortSignal, projectId?: number) {
  const unconfirmed = new Map<string, string>();
  return {
    loadCreationModels: () => loadCreationModels(signal),
    submitCreation: async (data: CanvasCreation) => {
      const model = (await loadCreationModels(signal)).find(candidate => candidate.id === data.modelId && candidate.serviceType === data.mediaType);
      const draft = newDraft(model);
      draft.prompt = data.prompt;
      Object.assign(draft.parameters, data.parameters);
      for (const [index, ref] of data.references.entries()) {
        draft.references.push(await creationReference(projectId, ref, index, signal));
      }
      const error = draftError(draft, model);
      if (error) throw new Error(error);
      const body = requestFromDraft(draft, data.mediaType, data.requestId);
      if (projectId || !data.canvas) return createCreation(body, signal);
      body.canvas = data.canvas;
      // The server may have reserved points even if the response never reached this tab.
      const key = JSON.stringify({ ...body, requestId: undefined });
      body.requestId = unconfirmed.get(key) ?? body.requestId;
      unconfirmed.set(key, body.requestId);
      const record = await createCreation(body, signal);
      unconfirmed.delete(key);
      return record;
    },
    loadCreation: (id: number) => getCreation(id, signal),
    downloadCreation: (id: number, outputId: number) => getCreationDownload(id, outputId, signal),
  };
}

export async function creationReference(projectId: number | undefined, ref: CanvasCreationReference, index: number, signal: AbortSignal): Promise<ReferenceDraft> {
  const kind = ref.kind.toLowerCase() as ReferenceDraft['kind'];
  const name = ref.name || `参考素材 ${index + 1}`;
  const entry = { id: String(index), kind, name, status: 'complete' as const, percent: 100 };
  if (!projectId && ref.canvasAssetId) return { ...entry, canvasAssetId: ref.canvasAssetId };
  if (!projectId && ref.referenceId) return { ...entry, referenceId: ref.referenceId };
  if (projectId && ref.projectImage) return { ...entry, projectImage: ref.projectImage };
  const url = new URL(ref.file || '', location.origin);
  const projectPath = `/api/projects/${projectId}/`;
  if (url.origin !== location.origin || !(projectId && url.pathname.startsWith(projectPath)
    || /^\/api\/free-creations\/\d+\/outputs\/\d+\/download-file$/.test(url.pathname))) {
    throw new Error(`无法读取「${name}」原文件，请重新选择素材。`);
  }
  const match = url.pathname.slice(projectPath.length).match(/^ai-image-results\/(\d+)\/(?:display|download|thumbnail)$/);
  if (projectId && kind === 'image' && match) return { ...entry, projectImage: { projectId, resultId: Number(match[1]) } };
  const response = await fetch(url, { signal });
  if (!response.ok) throw new Error(`读取「${name}」原文件失败。`);
  const blob = await response.blob();
  if (!blob.size || !blob.type.startsWith(`${kind}/`)) throw new Error(`「${name}」文件格式无效。`);
  const ext = blob.type.split('/')[1].replace('mpeg', kind === 'audio' ? 'mp3' : 'mpeg');
  const file = new File([blob], `canvas-${index}.${ext}`, { type: blob.type });
  if (kind === 'audio') await readReferenceMetadata(file, kind, undefined, signal);
  const upload = await startMediaUpload(file, {});
  const cancel = () => upload.cancel();
  signal.addEventListener('abort', cancel, { once: true });
  if (signal.aborted) cancel();
  try {
    return { ...entry, uploadSessionToken: (await upload.attempt).sessionToken };
  } finally { signal.removeEventListener('abort', cancel); }
}

function data<T>(response: ApiResponse<T>) {
  if (!response.success) throw new Error(response.errorMessage || '素材保存失败');
  return response.data;
}

export async function uploadCanvasMedia(projectId: number, storyboardId: number | undefined, file: File, kind: MediaKind,
  progress?: (percent: number) => void) {
  if (!file.size) throw new Error('不能上传空文件。');
  if (kind === 'VIDEO' && !['video/mp4', 'video/quicktime', 'video/webm'].includes(file.type))
    throw new Error('请选择 MP4、MOV 或 WebM 视频。');
  if (kind === 'AUDIO' && (file.size > 10 * 1024 * 1024 || !['audio/mpeg', 'audio/mp3', 'audio/wav', 'audio/x-wav', 'audio/wave'].includes(file.type)))
    throw new Error('请选择不超过 10 MB 的 MP3 或 WAV 音频。');
  if (kind === 'IMAGE' && (file.size > 20 * 1024 * 1024 || !['image/jpeg', 'image/png', 'image/webp'].includes(file.type)))
    throw new Error('请选择不超过 20 MB 的 JPG、PNG 或 WebP 图片。');
  if (kind === 'IMAGE' && !storyboardId) throw new Error('本集添加分镜后才能上传图片。');
  if (kind === 'AUDIO') await readReferenceMetadata(file, 'audio', undefined, new AbortController().signal);
  const upload = await startMediaUpload(file, { projectId, onProgress: ({ percent }) => progress?.(Math.round(percent * 100)) });
  const { sessionToken } = await upload.attempt;
  progress?.(100);
  const name = file.name.slice(0, 200);
  if (kind === 'VIDEO') {
    const saved = data(await request<ApiResponse<{ materialId: number; name: string }>>(`/api/projects/${projectId}/video-materials`, {
      method: 'POST', data: { sessionToken, name },
    }));
    return { name: saved.name, reference: { kind, id: saved.materialId, resourceType: 'VIDEO_MATERIAL' } };
  }
  if (kind === 'IMAGE' && storyboardId) {
    const saved = data(await bindStoryboardImageUpload(projectId, storyboardId, sessionToken, name));
    if (saved.resultId) return { name: saved.name, reference: { kind, id: saved.resultId, resourceType: 'AI_IMAGE_RESULT' } };
    return { name: saved.name, reference: { kind, id: saved.materialId, resourceType: 'IMAGE_MATERIAL' } };
  }
  const saved = data(await request<ApiResponse<AudioReference>>(`/api/projects/${projectId}/audio-assets`, {
    method: 'POST', data: { sessionToken, name },
  }));
  const invalid = shortAudioError(saved.durationSeconds);
  if (invalid) throw new Error(invalid);
  return { name: saved.name, reference: { kind, id: saved.resourceId, resourceType: saved.resourceType } };
}

export async function saveCanvasMaterial(projectId: number, reference: CanvasReference) {
  const { resourceType, id, kind } = reference;
  if (resourceType === `${kind}_MATERIAL`) return id;
  const save = ({
    AI_IMAGE_RESULT: saveAiImageResultAsMaterial,
    AI_VIDEO_RESULT: saveAiVideoResultAsMaterial,
    AI_VOICE_RESULT: saveAiVoiceResultAsMaterial,
    SHOT_COMPOSE_RESULT: saveShotComposeResultAsMaterial,
    EPISODE_VIDEO_VERSION: saveEpisodeVideoMaterial,
  } as const)[resourceType as 'AI_IMAGE_RESULT' | 'AI_VIDEO_RESULT' | 'AI_VOICE_RESULT' | 'SHOT_COMPOSE_RESULT' | 'EPISODE_VIDEO_VERSION'];
  if (resourceType === 'PROJECT_AUDIO_ASSET') return id;
  if (!save) throw new Error('这种素材暂不能另存到项目素材库。');
  const saved = data<{ materialId?: number | null }>(await save(projectId, id));
  if (!saved?.materialId) throw new Error('没有取得素材编号。');
  return saved.materialId;
}

export async function canvasPromptMention(projectId: number, input: CanvasReference | CanvasInput) {
  const sourceType = 'sourceType' in input ? input.sourceType
    : input.resourceType === 'PROJECT_AUDIO_ASSET' ? input.resourceType
    : input.category === 'VIDEO_FRAME' ? 'VIDEO_FRAME' : `${input.kind}_MATERIAL`;
  const sourceId = 'sourceId' in input ? input.sourceId
    : sourceType === 'VIDEO_FRAME' || sourceType === 'PROJECT_AUDIO_ASSET' ? input.id : await saveCanvasMaterial(projectId, input);
  return {
    type: 'mention' as const, mediaType: input.kind, sourceType, sourceId,
    displayName: ('title' in input ? input.title : input.name) || '参考素材',
  };
}
