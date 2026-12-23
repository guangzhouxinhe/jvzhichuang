import { ConfigProvider } from 'antd';
import { request } from '@umijs/max';
import { useEffect, useRef, useState, useSyncExternalStore, type ComponentProps } from 'react';
import { createPortal } from 'react-dom';
import { startMediaUpload } from '@/services/mediaUpload';
import { getCurrentTenantId } from '@/services/account-team/auth';
import type { AssetLibraryResponse } from '@/pages/asset-library/service';
import type { AudioReference, EffectiveStoryboardVoice } from '@/pages/asset-library/audio-service';
import type { MediaPage } from '@/services/media/paging';
import { createCreation, getCreation, getCreationDownload } from '@/pages/free-creation/api';
import { loadCreationModels } from '@/pages/free-creation/service';
import { draftError, newDraft, requestFromDraft } from '@/pages/free-creation/draft';
import type { VideoGenerationSettings } from './useStoryboardVideoSettings';
import CanvasNodePanel from './CanvasNodePanel';
import CanvasVideoComposer, { type CanvasVideoControls } from './CanvasVideoComposer';
import CharacterVoiceModal from './CharacterVoiceModal';
import { isVideoGenerationActive } from './StoryboardVideoGenerationStatus';
import { loadCanvasFrames, loadCanvasTail, type CanvasOrigins } from './canvas-origins';
import { queryAiImageResults, queryStoryboardMedia, type AssetVisualWorkspace } from './service';
import type MaterialPromptEditor from './MaterialPromptEditor';
import { downloadAiVideoResult, queryStoryboardEditorPage, type AiVideoResult, type AiVideoTask, type ApiResponse, type EpisodeComposeItem, type EpisodeVideoVersion, type StoryboardAssetReference, type StoryboardPromptDocument, type StoryboardShot } from './service';
import { bindStoryboardImageUpload } from './storyboard-image-upload';
import { getReferenceDisplayFields, getStoryboardPrompt, getStoryboardScriptText } from './storyboard-model';
import { promptText } from './storyboard-references';
import type { StoryboardEditorController } from './useStoryboardEditorController';
import VideoFrameCaptureModal from './VideoFrameCaptureModal';
import VideoAudioExtractionModal from './VideoAudioExtractionModal';
import { canvasPromptMention, creationReference, saveCanvasMaterial, uploadCanvasMedia, type CanvasBinding, type CanvasCreation, type CanvasInput, type CanvasReference } from './toonflow-media';
import './toonflow-workbench.css';

export type ToonflowTarget = { kind: 'canvas'; id: number; legacy?: boolean } | { kind: 'scene'; id: number; shot: StoryboardShot };
type DocumentResponse = { revision: number; data: Record<string, unknown> | null };
type EditorMount = { update: (props: Record<string, unknown>) => void; unmount: () => void };
type MountEditor = (node: HTMLElement, kind: ToonflowTarget['kind'], props: Record<string, unknown>) => Promise<EditorMount>;
type PromptEditorProps = ComponentProps<typeof MaterialPromptEditor>;
const pageSize = 50;
const canvasPopup = { classNames: { root: 'canvas-node-popup' } };
const canvasTheme = {
  token: {
    colorPrimary: '#409eff', colorPrimaryText: '#85c1ff', colorTextLightSolid: '#081b31',
    colorBgContainer: '#1b1b1b', colorBgElevated: '#232323', colorBgLayout: '#171717',
    colorBorder: '#444', colorBorderSecondary: '#393939', colorText: '#e5eaf3',
    colorTextSecondary: '#b7bdc7', colorTextPlaceholder: '#929aa5', colorLink: '#79bbff',
  },
};

type AssetChoice = Pick<StoryboardAssetReference, 'assetType' | 'assetId' | 'variantId'>;
type Props = {
  visuals: Record<string, AssetVisualWorkspace>;
  videoTasks: AiVideoTask[];
  videoHistories: Record<number, MediaPage<AiVideoResult>>;
  bindVideo: (resultId: number, shotId: number) => Promise<void>;
  videoControls: CanvasVideoControls;
  generatingImages: Set<string>;
  imageOpen: boolean;
  imageSubmitting: boolean;
  openImage: (choice: AssetChoice, key: string) => Promise<void>;
  closeImage: () => void;
  imageComposer: (options: { onCount: (count: number) => void; onBusy: (busy: boolean) => void; close: () => void }) => React.ReactNode;
  target: ToonflowTarget;
  projectId: number;
  projectName?: string;
  videoModel?: string;
  voiceLimit?: number;
  settingsFor: (shot: StoryboardShot) => VideoGenerationSettings;
  episodeNo: number;
  episodeTitle?: string;
  aspectRatio?: string;
  editor: StoryboardEditorController;
  promptFor: (shot: StoryboardShot) => StoryboardPromptDocument;
  promptOptions: (shot: StoryboardShot) => Pick<PromptEditorProps, 'characters' | 'referenceThumbnails' | 'referenceOriginals' | 'renderReferencePicker'>;
  uploaded: (node: Extract<StoryboardPromptDocument['nodes'][number], { type: 'mention' }>) => void;
  onShotPatch: (id: number, patch: Partial<StoryboardShot>) => void;
  onBack: (id?: number, position?: number) => void;
  onDirector: (shot: StoryboardShot) => void;
};

const unwrap = <T,>(response: ApiResponse<T>) => {
  if (!response.success) throw new Error(response.errorMessage || '请求失败，请重试');
  return response.data;
};

export default function StoryboardToonflow(props: Props) {
  const latest = useRef(props);
  latest.current = props;
  const target = useRef<HTMLDivElement>(null);
  const mounted = useRef<EditorMount | undefined>(undefined);
  const [shots, setShots] = useState<StoryboardShot[]>([]);
  const savedShotFields = useRef(new Map<number, Pick<StoryboardShot, 'visualDescription' | 'durationSeconds' | 'editVersion'>>());
  const [loading, setLoading] = useState(true);
  const [problem, setProblem] = useState('');
  const [retry, setRetry] = useState(0);
  const [selected, setSelected] = useState<StoryboardShot>();
  const [nodeId, setNodeId] = useState('');
  const [imageLoading, setImageLoading] = useState(false);
  const [voice, setVoice] = useState<{ characterId: number; characterName: string; shotId?: number; variantId?: number }>();
  const [continuationOpen, setContinuationOpen] = useState(false);
  const [generating, setGenerating] = useState(false);
  const activeNode = useRef('');
  const selection = useRef(0);
  const imageBusy = useRef(false);
  const voiceRevision = useRef(0);
  const counts = useRef(new Map<number, number>());
  const origins = useRef<CanvasOrigins>({ frames: {}, tails: {} });
  const refreshTail = useRef<(id: number) => void>(() => undefined);
  const tasks = useRef(new Map<number, AiVideoTask>());
  const histories = useRef(new Map<number, MediaPage<AiVideoResult>>());
  const [frameCapture, setFrameCapture] = useState<{ resultId: number; storyboardNo: number; from?: string; shotId?: number }>();
  const [audioExtraction, setAudioExtraction] = useState<{ resultId: number; sourceName: string; from?: string }>();
  const [submitting, setSubmitting] = useState(false);
  const [promptError, setPromptError] = useState('');
  const [description, setDescription] = useState('');
  const [duration, setDuration] = useState('');
  const fieldsRef = useRef({ description, duration });
  fieldsRef.current = { description, duration };
  const canvasDisplay = useRef<(() => Record<string, unknown>) | undefined>(undefined);
  const dirtyPrompt = useRef<StoryboardShot | undefined>(undefined);
  const pendingPrompt = useRef<Promise<boolean> | undefined>(undefined);
  const selectedDraft = useSyncExternalStore(
    (notify) => selected ? props.editor.drafts.subscribe(selected.id, notify) : () => {},
    () => selected ? props.editor.drafts.get(selected.id) : undefined,
  );
  const saveState = useRef<{
    revision: number;
    pending?: Record<string, unknown>;
    task?: Promise<boolean>;
    timer?: ReturnType<typeof setTimeout>;
    upload: boolean;
  }>({ revision: 0, upload: false });
  const storageKind = props.target.kind === 'canvas' && props.target.legacy ? 'canvas-legacy' : props.target.kind;
  const url = `/api/projects/${props.projectId}/storyboard-documents/${storageKind}/${props.target.id}`;

  const redraw = () => { if (canvasDisplay.current) mounted.current?.update(canvasDisplay.current()); };
  const closeImage = () => {
    latest.current.closeImage(); imageBusy.current = false; setImageLoading(false);
  };
  const savePrompt = async () => {
    if (pendingPrompt.current) return pendingPrompt.current;
    const shot = dirtyPrompt.current;
    if (!shot) { setSelected(undefined); return true; }
    const { editor, promptFor } = latest.current;
    const draft = editor.drafts.get(shot.id);
    if (!draft) return false;
    const { description: text, duration: length } = fieldsRef.current;
    const seconds = length === '' ? undefined : Number(length);
    if (!text.trim() || (seconds !== undefined && (!Number.isInteger(seconds) || seconds < 1 || seconds > 600))) {
      setPromptError('请输入镜头描述，时长须为 1–600 的整数秒。');
      return false;
    }
    const fields = { visualDescription: text.trim(), durationSeconds: seconds ?? shot.durationSeconds };
    setSubmitting(true);
    setPromptError('');
    const task = editor.saveFields(shot, {
      ...fields,
      videoPrompt: draft.videoPrompt,
      promptDocument: draft.promptDocument ?? promptFor(shot),
    }, true);
    pendingPrompt.current = task;
    try {
      const saved = await task;
      if (saved) {
        savedShotFields.current.set(shot.id, { ...fields, editVersion: editor.editVersionFor(shot.id) });
        redraw();
        dirtyPrompt.current = undefined;
        setSelected(undefined);
      } else setPromptError(editor.getStatus(shot.id) === 'conflict'
        ? '分镜已在其他页面更新，当前修改仍保留。请先复制需要保留的内容，再刷新核对。'
        : '分镜保存失败，修改仍保留。');
      return saved;
    } finally {
      pendingPrompt.current = undefined;
      setSubmitting(false);
    }
  };

  const flush = async () => {
    const state = saveState.current;
    clearTimeout(state.timer);
    if (state.task) return state.task;
    if (!state.pending) return true;
    state.task = (async () => {
      try {
        while (state.pending) {
          const data = state.pending;
          setProblem('');
          mounted.current?.update({ statusMessage: '保存中…' });
          const result = unwrap(await request<ApiResponse<DocumentResponse>>(url, {
            method: 'PUT', data: { revision: state.revision, data }, skipErrorHandler: true,
          }));
          state.revision = result.revision;
          if (state.pending === data) state.pending = undefined;
        }
        mounted.current?.update({ statusMessage: '已保存', error: '' });
        return true;
      } catch (error) {
        const conflict = (error as { response?: { status?: number } }).response?.status === 409;
        setProblem(conflict ? '该存档已在其他页面更新。当前修改仍保留，请确认后再退出。' : '保存失败，当前修改仍保留。');
        mounted.current?.update({ statusMessage: '' });
        return false;
      }
    })();
    try { return await state.task; }
    finally { state.task = undefined; }
  };

  const changeDocument = (data: Record<string, unknown>) => {
    saveState.current.pending = JSON.parse(JSON.stringify(data));
    clearTimeout(saveState.current.timer);
    saveState.current.timer = setTimeout(() => { void flush(); }, 500);
  };

  const back = async (id?: number, position?: number) => {
    if (saveState.current.upload || imageBusy.current || latest.current.imageSubmitting) return;
    closeImage();
    if (await savePrompt() && await flush()) latest.current.onBack(id, position);
  };

  const capture = async (shot: StoryboardShot, blob: Blob) => {
    const state = saveState.current;
    if (state.upload) throw new Error('正在保存截图');
    state.upload = true;
    try {
      const input = latest.current;
      const file = new File([blob], `分镜${shot.storyboardNo || shot.shotNo}-3D预演.jpg`, { type: 'image/jpeg' });
      const upload = await startMediaUpload(file, { projectId: input.projectId });
      const { sessionToken } = await upload.attempt;
      const image = unwrap(await bindStoryboardImageUpload(input.projectId, shot.id, sessionToken, file.name));
      const node = { type: 'mention', mediaType: 'IMAGE', sourceType: 'IMAGE_MATERIAL', sourceId: image.materialId, displayName: image.name } as const;
      const existing = input.promptFor(shot);
      const promptDocument = { ...existing, nodes: [...existing.nodes, { type: 'text' as const, text: '\n' }, node] };
      const videoPrompt = promptText(promptDocument);
      input.editor.markSnapshotEdited(shot);
      input.editor.updateDraft(shot.id, { videoPrompt, promptDocument });
      if (!await input.editor.saveFields(shot, { videoPrompt, promptDocument }, true)) {
        throw new Error('图片已上传，参考图关联尚未保存，请在分镜页重试保存。');
      }
      input.uploaded(node);
    } finally {
      state.upload = false;
    }
  };

  useEffect(() => {
    redraw();
  }, [props.visuals, props.videoTasks, props.videoHistories, props.generatingImages, props.videoModel, props.videoControls.statuses]);

  const videoState = (shot: StoryboardShot) => {
    const page = latest.current.videoHistories[shot.id] ?? histories.current.get(shot.id);
    const task = latest.current.videoTasks.filter(t => t.storyboardId === shot.id).sort((a,b) => b.id - a.id)[0] ?? tasks.current.get(shot.id);
    const chosen = page?.data.find(result => result.isSelected) ?? task?.results?.find(result => result.isSelected);
    const currentId = shot.currentVideoResultId;
    const result = chosen ?? (currentId
      ? page?.data.find(item => item.id === currentId) ?? task?.results?.find(item => item.id === currentId)
      : task?.results?.find(item => item.videoUrl));
    const video = result
      ? { id: result.id, url: result.videoUrl, coverUrl: result.coverUrl }
      : currentId ? {
          id: currentId, url: shot.currentVideoUrl,
          coverUrl: `/api/projects/${props.projectId}/ai-video-results/${currentId}/cover`,
        } : null;
    return { video, versions: page?.total, generating: isVideoGenerationActive(task), failed: task?.status === 'FAILED' };
  };
  const refreshCounts = useRef(new Set<string>());
  useEffect(() => {
    const abort = new AbortController();
    for (const key of refreshCounts.current) {
      if (props.generatingImages.has(key)) continue;
      const targetId = Number(key.split('-').pop());
      if (targetId) void queryAiImageResults(props.projectId, { targetType: 'VISUAL_VARIANT', targetId, current: 1, pageSize: 1 }, abort.signal)
        .then(({ data }) => { if (!abort.signal.aborted) { counts.current.set(targetId, data.total); redraw(); } }).catch(() => undefined);
    }
    refreshCounts.current = props.generatingImages;
    return () => abort.abort();
  }, [props.generatingImages, props.projectId]);
  const bindings = (shot: StoryboardShot) => (shot.assetReferences ?? []).map(binding => {
    const visual = latest.current.visuals[binding.assetType + ':' + binding.assetId];
    const variant = binding.variantId ? [visual?.selectedVariant, ...(visual?.variants ?? []), visual?.primaryVariant].find(item => item?.id === binding.variantId) : visual?.primaryVariant;
    const key = 'shared-binding-' + binding.assetType + '-' + binding.assetId + '-' + (binding.variantId ?? 'default');
    const pending = latest.current.generatingImages.has(key) || variant?.generationStatus === 'GENERATING';
    const resolved = variant?.currentImageUrl && binding.variantId && binding.resolutionStatus !== 'SCENE_INCLUDED';
    return { ...binding, ...(resolved ? { imageUrl: variant.currentImageUrl, imageThumbnailUrl: variant.currentImageThumbnailUrl, resolutionStatus: 'RESOLVED' as const } : {}),
      count: counts.current.get(binding.variantId ?? variant?.id ?? 0),
      taskStatus: pending ? '图片生成中…' : variant?.generationStatus === 'FAILED' ? '生成失败，可重新生成' : undefined };
  });

  useEffect(() => {
    const abort = new AbortController();
    const { target: item, projectId, episodeNo, editor } = latest.current;
    const chain = item.kind === 'canvas';
    const api = `/api/projects/${projectId}`;
    const get = async <T,>(path: string, params?: Record<string, string | number | undefined>, signal = abort.signal) =>
      unwrap(await request<ApiResponse<T>>(`${api}/${path}`, { params, signal, skipErrorHandler: true }));
    const element = target.current;
    if (!element) return undefined;
    let live = true;
    const beforeUnload = (event: BeforeUnloadEvent) => {
      const state = saveState.current;
      if (state.pending || state.upload || dirtyPrompt.current) { event.preventDefault(); event.returnValue = ''; }
    };
    window.addEventListener('beforeunload', beforeUnload);
    const load = async () => {
      try {
        const documentRequest = request<ApiResponse<DocumentResponse>>(url, { signal: abort.signal }).then(unwrap);
        const loadShots = async () => {
          if (item.kind === 'scene') return [item.shot];
          const page = async (current: number) => unwrap(await queryStoryboardEditorPage(projectId, {
            episodeNo, current, pageSize,
          }));
          const first = await page(1);
          const result = [...first.storyboards];
          const size = first.pageSize || pageSize;
          for (let current = 2; live && current <= Math.ceil(first.total / size); current += 1) {
            result.push(...(await page(current)).storyboards);
          }
          return [...new Map(result.filter((shot) => shot.episodeNo === episodeNo && (!shot.episodeId || (!item.legacy && shot.episodeId === item.id)))
            .map((shot) => [shot.id, shot])).values()];
        };
        const entry = '/toonflow-editors/editor.js?view=20261219poster';
        const [stored, loaded, module] = await Promise.all([documentRequest, loadShots(), import(/* webpackIgnore: true */ entry) as Promise<{ mountEditor: MountEditor }>]);
        if (!live) return;
        saveState.current.revision = stored.revision;
        if (item.kind === 'canvas') editor.loadDrafts(loaded);
        setShots(loaded);
        const display = () => ({ id: item.id, number: episodeNo, projectName: latest.current.projectName,
          shots: loaded.map((original, index) => {
            const shot = { ...original, ...savedShotFields.current.get(original.id) };
            return { id: shot.id, number: chain ? index + 1 : shot.storyboardNo || shot.shotNo, description: shot.visualDescription,
            title: shot.scene || latest.current.episodeTitle, duration: shot.durationSeconds,
            prompt: editor.drafts.get(shot.id)?.videoPrompt ?? getStoryboardPrompt(shot),
            ...(chain ? { bindings: bindings(shot),
              document: latest.current.promptFor(shot),
              thumbnails: latest.current.promptOptions(shot).referenceThumbnails,
              visuals: latest.current.visuals,
              firstFrame: shot.firstFrameThumbnailUrl || shot.firstFrameUrl,
              model: latest.current.videoModel, voiceLimit: latest.current.voiceLimit,
              ratio: latest.current.aspectRatio,
              settings: latest.current.settingsFor(shot),
              ...videoState(shot),
            } : {}),
          }; }) });
        if (chain) canvasDisplay.current = () => ({ episode: display() });
        const chooseNode = async (node = '', id?: number, asset?: AssetChoice, continuation = false) => {
          if (imageBusy.current || latest.current.imageSubmitting) return false;
          if (node && activeNode.current === node && (asset ? latest.current.imageOpen : dirtyPrompt.current?.id === id)) {
            if (continuation) setContinuationOpen(true);
            return true;
          }
          const revision = ++selection.current;
          if (!await savePrompt() || revision !== selection.current || !live) return false;
          closeImage();
          activeNode.current = node;
          setNodeId(node); setContinuationOpen(continuation);
          if (asset) {
            setImageLoading(true);
            try { await latest.current.openImage(asset, node); }
            finally { if (live && revision === selection.current) setImageLoading(false); }
          } else if (id) {
            const shot = loaded.find(entry => entry.id === id);
            if (!shot) return false;
            const fields = savedShotFields.current.get(id) ?? shot;
            setDescription(fields.visualDescription);
            setDuration(fields.durationSeconds == null ? '' : String(fields.durationSeconds));
            setPromptError(''); setSelected({ ...shot, ...fields });
          }
          return true;
        };
        const host = await module.mountEditor(element, item.kind, item.kind === 'canvas' ? {
          episode: display(), layout: stored.data, onLayout: changeDocument, projectId,
          chain, chooseNode, origins: origins.current,
          editVoice: (characterId: number, characterName: string, shotId?: number, variantId?: number) => setVoice({ characterId, characterName, shotId, variantId }),
          bindVideo: (resultId: number, shotId: number) => latest.current.bindVideo(resultId, shotId),
          loadCreationModels: () => loadCreationModels(abort.signal),
          submitCreation: async (data: CanvasCreation) => {
            const model = (await loadCreationModels(abort.signal)).find(candidate => candidate.id === data.modelId && candidate.serviceType === data.mediaType);
            const draft = newDraft(model);
            draft.prompt = data.prompt;
            Object.assign(draft.parameters, data.parameters);
            for (const [index, ref] of data.references.entries()) {
              draft.references.push(await creationReference(projectId, ref, index, abort.signal));
            }
            const error = draftError(draft, model);
            if (error) throw new Error(error);
            return createCreation(requestFromDraft(draft, data.mediaType, data.requestId), abort.signal);
          },
          loadCreation: (id: number) => getCreation(id, abort.signal),
          downloadCreation: (id: number, outputId: number) => getCreationDownload(id, outputId, abort.signal),
          downloadVideo: (id: number) => downloadAiVideoResult(projectId, id),
          saveCreationImage: async (id: number, outputId: number, name: string) => {
            const attempt = await getCreation(id, abort.signal);
            if (attempt.mediaType !== 'IMAGE' || !attempt.outputs.some(output => output.id === outputId)) {
              throw new Error('找不到当前生成图片。');
            }
            if (!loaded[0]) throw new Error('本集添加分镜后才能保存图片素材。');
            const tenantId = getCurrentTenantId();
            const response = await fetch(`/api/free-creations/${id}/outputs/${outputId}/download-file`, {
              headers: tenantId ? { 'X-Tenant-Id': String(tenantId) } : undefined,
              signal: abort.signal,
            });
            if (!response.ok) throw new Error('读取生成图片失败。');
            const image = await response.blob();
            if (!['image/png', 'image/jpeg', 'image/webp'].includes(image.type)) throw new Error('当前图片格式无法入库。');
            const suffix = image.type === 'image/jpeg' ? 'jpg' : image.type.split('/')[1];
            return uploadCanvasMedia(projectId, loaded[0].id, new File([image], `${name.slice(0, 170)}.${suffix}`, { type: image.type }), 'IMAGE');
          },
          uploadAssets: (file: File, kind: CanvasReference['kind'], progress?: (percent: number) => void) =>
            uploadCanvasMedia(projectId, loaded[0]?.id, file, kind, progress),
          saveMaterial: (reference: CanvasReference) => saveCanvasMaterial(projectId, reference),
          openVideoFrame: (resultId: number, shotId?: number, from?: string) => {
            const shot = loaded.find(entry => entry.id === shotId);
            setFrameCapture({ resultId, shotId, storyboardNo: shot?.storyboardNo || shot?.shotNo || 0, from });
          },
          openVideoAudio: (resultId: number, shotId?: number, from?: string) => {
            const shot = loaded.find(entry => entry.id === shotId);
            setAudioExtraction({ resultId, sourceName: shot ? `分镜 ${shot.storyboardNo || shot.shotNo}` : `视频 ${resultId}`, from });
          },
          changeShotReference: async (id: number, reference: CanvasReference | CanvasInput | CanvasBinding, add: boolean) => {
            if (!await savePrompt()) throw new Error('请先保存当前分镜修改。');
            const shot = loaded.find(entry => entry.id === id);
            if (!shot) throw new Error('找不到当前分镜。');
            if ('bindingId' in reference && (reference.bindingId || (add && reference.binding?.assetId))) {
              const endpoint = `storyboards/${id}/asset-references`;
              const current = await get<StoryboardAssetReference[]>(endpoint);
              const incoming = reference.binding;
              if (add && !incoming?.assetId) throw new Error('请先绑定项目资产。');
              if (!add && !current.some(binding => binding.id === reference.bindingId)) {
                throw new Error('分镜引用已更新，请重新打开画布。');
              }
              const sameAsset = (binding: StoryboardAssetReference) => binding.assetId === incoming?.assetId
                && binding.assetType === incoming?.assetType && binding.variantId === incoming?.variantId;
              if (add && current.some(sameAsset)) throw new Error('当前分镜已使用该资产。');
              const next = current.filter(binding => add || binding.id !== reference.bindingId).map(({
                  assetType, assetId, variantId, referenceRole, sortOrder, sourceName,
                }) => ({ assetType, assetId, variantId, referenceRole, sortOrder, sourceName }));
              if (add && incoming) next.push({ ...incoming, sourceName: incoming.sourceName, variantId: incoming.variantId,
                assetId: incoming.assetId, sortOrder: Math.max(0, ...next.map(entry => entry.sortOrder)) + 1 });
              const assetReferences = unwrap(await editor.saveReferences(shot, next));
              const editVersion = editor.editVersionFor(id) ?? shot.editVersion;
              const patch = { ...getReferenceDisplayFields(assetReferences), assetReferences, editVersion };
              const saved = savedShotFields.current.get(id);
              if (saved) saved.editVersion = editVersion;
              Object.assign(shot, patch);
              latest.current.onShotPatch(id, patch);
              setShots([...loaded]);
              mounted.current?.update({ episode: display() });
              return add ? { binding: assetReferences.find(sameAsset) ?? incoming } : undefined;
            }
            if ('bindingId' in reference) throw new Error('分镜引用无效。');
            const current = editor.drafts.get(id)?.promptDocument ?? latest.current.promptFor(shot);
            const mention = await canvasPromptMention(projectId, reference);
            const matches = (node: StoryboardPromptDocument['nodes'][number]) => node.type === 'mention'
              && node.bindingSource !== 'FORMAL' && node.sourceType === mention.sourceType && node.sourceId === mention.sourceId;
            if (add === current.nodes.some(matches)) return add ? mention : undefined;
            const promptDocument: StoryboardPromptDocument = { ...current, nodes: add
              ? [...current.nodes, { type: 'text', text: '\n' }, mention]
              : current.nodes.filter(node => !matches(node)) };
            const videoPrompt = promptText(promptDocument);
            const snapshot = { ...shot, ...savedShotFields.current.get(id), editVersion: editor.editVersionFor(id) ?? shot.editVersion };
            const previousDraft = editor.drafts.get(id);
            editor.markSnapshotEdited(snapshot);
            if (!await editor.saveFields(snapshot, { promptDocument, videoPrompt }, true)) {
              if (previousDraft) editor.updateDraft(id, previousDraft);
              throw new Error(editor.getStatus(id) === 'conflict' ? '分镜已在其他页面更新，请刷新后再修改引用。' : '分镜引用保存失败。');
            }
            if (add) latest.current.uploaded(mention);
            mounted.current?.update({ episode: display() });
            return add ? mention : undefined;
          },
          loadVoice: (shotId: number, characterId: number, variantId: number | undefined, bound: boolean, signal: AbortSignal) => bound
            ? get<EffectiveStoryboardVoice>(`storyboards/${shotId}/characters/${characterId}/voice-reference`, { variantId }, signal)
            : get<AudioReference | null>(`characters/${characterId}/voice-reference`, undefined, signal).then(audio => ({ audio, overridden: false })),
          loadVideoVersions: (storyboardId: number, current: number, signal: AbortSignal) =>
            get<MediaPage<AiVideoResult>>('ai-video-results', { storyboardId, current, pageSize: 12 }, signal),
          loadVideoTask: (id: number, signal: AbortSignal) => get<AiVideoTask>(`ai-video-tasks/${id}`, undefined, signal),
          loadEpisodeVideo: async (signal: AbortSignal) => {
            const version = await get<EpisodeVideoVersion | null>('episode-video-versions/current', { episodeNo }, signal);
            if (!version || version.episodeNo !== episodeNo) return null;
            const page = (current: number) => get<MediaPage<EpisodeComposeItem>>(`episode-compose-tasks/${version.composeTaskId}/items`, { current, pageSize }, signal);
            const first = await page(1);
            const items = [...first.data];
            for (let current = 2; current <= Math.ceil(first.total / first.pageSize); current += 1) items.push(...(await page(current)).data);
            return { version, items: items.filter(entry => entry.episodeNo === episodeNo && entry.status === 'READY') };
          },
          loadAssets: async (mediaType: 'IMAGE' | 'VIDEO' | 'AUDIO', current: number, keyword: string, signal: AbortSignal) =>
            unwrap(await request<ApiResponse<AssetLibraryResponse>>(`/api/projects/${projectId}/asset-library`, {
              params: { mediaType, current, keyword, pageSize: 12 }, signal, skipErrorHandler: true,
            })).items,
          onBack: (id?: number) => void back(id, id === undefined ? undefined : loaded.findIndex((shot) => shot.id === id)),
          onEdit: (id: number) => chooseNode('video-' + id, id),
          onDirector: async (id: number) => {
            const shot = loaded.find((candidate) => candidate.id === id);
            if (shot && await chooseNode() && await flush()) latest.current.onDirector({ ...shot, ...savedShotFields.current.get(id) });
          },
        } : {
          document: stored.data, format: latest.current.aspectRatio,
          script: editor.drafts.get(item.shot.id)?.scriptText ?? getStoryboardScriptText(item.shot),
          onCapture: (blob: Blob) => capture(item.shot, blob),
          onDocument: changeDocument, onSave: () => void flush(), onBack: () => void back(),
        });
        if (!live) { host.unmount(); return; }
        mounted.current = host;
        setLoading(false);
        if (chain) {
          const updateOrigins = () => { if (live) host.update({ origins: { ...origins.current } }); };
          const signal = abort.signal;
          void loadCanvasFrames(projectId, episodeNo, loaded, signal).then(frames => {
            if (!live) return;
            origins.current.frames = { ...frames, ...origins.current.frames }; updateOrigins();
          }).catch(() => undefined);
          const revisions = new Map<number, number>();
          const refresh = async (id: number, attempt = 0) => {
            const version = (revisions.get(id) ?? 0) + 1;
            revisions.set(id, version);
            const current = () => live && version === revisions.get(id);
            const tail = await loadCanvasTail(projectId, id, loaded, signal).catch(() => null);
            if (!current() || tail === null) return;
            if (tail) origins.current.tails[id] = tail;
            else delete origins.current.tails[id];
            if (attempt || tail || version > 1) updateOrigins();
            if (tail && !tail.previewUrl && tail.status === '准备中…' && attempt < 60) {
              setTimeout(() => { if (current()) void refresh(id, attempt + 1); }, 3000);
            }
          };
          refreshTail.current = refresh;
          const queue = loaded.map(shot => shot.id);
          const variants = [...new Set(loaded.flatMap(shot => shot.assetReferences?.flatMap(ref => ref.variantId ? [ref.variantId] : []) ?? []))];
          const loadMetadata = async () => {
            while (live && queue.length) await refresh(queue.shift() as number);
            while (live && variants.length) {
              const targetId = variants.shift() as number;
              const result = await queryAiImageResults(projectId, { targetType: 'VISUAL_VARIANT', targetId, current: 1, pageSize: 1 }, signal).catch(() => undefined);
              if (result?.data) counts.current.set(targetId, result.data.total);
            }
          };
          void Promise.all(Array.from({ length: 4 }, loadMetadata)).then(() => { if (live) redraw(); });
          const loadMedia = async (ids: number[]) => {
            if (!ids.length || !live) return;
            const { data } = await queryStoryboardMedia(projectId, ids, signal);
            if (!live || !data) return;
            for (const page of data.videoHistory ?? []) histories.current.set(page.storyboardId, page);
            for (const task of data.videoTasks) {
              if ((tasks.current.get(task.storyboardId)?.id ?? 0) <= task.id) tasks.current.set(task.storyboardId, task);
            }
            redraw();
            const active = ids.filter(id => isVideoGenerationActive(tasks.current.get(id)) && !latest.current.videoHistories[id]);
            if (active.length) setTimeout(() => { void loadMedia(active).catch(() => undefined); }, 5000);
          };
          for (let i = 0; i < loaded.length; i += 100) void loadMedia(loaded.slice(i, i + 100).map(shot => shot.id)).catch(() => undefined);
        }
        const unsubscribe = item.kind === 'canvas'
          ? loaded.map((shot) => editor.drafts.subscribe(shot.id, () => host.update({ episode: display() })))
          : [];
        abort.signal.addEventListener('abort', () => { unsubscribe.forEach((stop) => { stop(); }); }, { once: true });
      } catch {
        if (live) { setProblem('编辑器加载失败，请重试。'); setLoading(false); }
      }
    };
    void load();
    return () => {
      live = false;
      if (chain) latest.current.closeImage();
      abort.abort();
      window.removeEventListener('beforeunload', beforeUnload);
      clearTimeout(saveState.current.timer);
      if (saveState.current.pending) void flush();
      mounted.current?.unmount();
      mounted.current = undefined;
    };
  // Each mount is keyed by project, editor type and stable target ID.
  }, [url, retry]);

  const changePrompt = (videoPrompt: string, promptDocument: StoryboardPromptDocument) => {
    if (!selected || pendingPrompt.current) return;
    if (!dirtyPrompt.current) props.editor.markSnapshotEdited(selected);
    dirtyPrompt.current = selected;
    props.editor.updateDraft(selected.id, { videoPrompt, promptDocument });
  };

  const videoShot = selected && { ...selected, assetReferences: bindings(selected) };
  const saveVideo = async (generate: boolean) => {
    if (!videoShot || submitting || generating) return;
    if (!await savePrompt()) return;
    if (!generate) return;
    setGenerating(true);
    try { await latest.current.videoControls.generate({ ...videoShot, ...savedShotFields.current.get(videoShot.id) }); }
    finally { setGenerating(false); }
  };
  return createPortal(
    <div className="toonflow-workbench dark" role="dialog" aria-modal="true" aria-label={props.target.kind === 'canvas' ? '本集画布' : '3D导演台'}>
      <link rel="stylesheet" href="/toonflow-editors/editor.css?view=20261219poster" />
      <div className="toonflow-workbench-mount" ref={target} />
      {loading && <div className="toonflow-workbench-status" role="status">正在加载… <button type="button" onClick={() => props.onBack()}>返回</button></div>}
      {problem && <div className="toonflow-workbench-status" role="alert">{problem}{' '}
        <button type="button" onClick={async () => {
          if (!await savePrompt()) return;
          if (mounted.current) void flush();
          else { setLoading(true); setProblem(''); setRetry(retry + 1); }
        }}>重试</button>{' '}
        <button type="button" onClick={() => {
          if (!saveState.current.pending || window.confirm('尚未保存的编辑器修改将被放弃，确定退出？')) {
            clearTimeout(saveState.current.timer);
            saveState.current.pending = undefined;
            props.onBack();
          }
        }}>退出</button>
      </div>}
      {!loading && !problem && props.target.kind === 'canvas' && shots.length === 0 && <div className="toonflow-workbench-status" role="status">本集暂无分镜</div>}
      <ConfigProvider theme={canvasTheme} modal={canvasPopup} popover={canvasPopup}>
      {frameCapture && <VideoFrameCaptureModal projectId={props.projectId}
        resultId={frameCapture.resultId} storyboardNo={frameCapture.storyboardNo} onClose={() => setFrameCapture(undefined)}
        onSaved={frame => {
          const name = '视频 #' + frame.sourceVideoResultId + ' · ' + frame.timeSeconds.toFixed(2) + ' 秒截帧';
          origins.current.frames[frame.id] = { name, thumbnailUrl: frame.thumbnailUrl, from: frameCapture.shotId };
          mounted.current?.update({ origins: { ...origins.current }, addedMedia: { frameId: frame.id, from: frameCapture.from,
          name,
          reference: { kind: 'IMAGE', id: frame.id, resourceType: 'AI_IMAGE_RESULT', category: 'VIDEO_FRAME' },
        } }); }} />}
      {audioExtraction && <VideoAudioExtractionModal projectId={props.projectId} projectName={props.projectName}
        resultId={audioExtraction.resultId} sourceName={audioExtraction.sourceName} onClose={() => setAudioExtraction(undefined)}
        onSaved={audio => mounted.current?.update({ addedMedia: { from: audioExtraction.from, name: audio.name,
          reference: { kind: 'AUDIO', id: audio.resourceId, resourceType: audio.resourceType },
        } })} />}
      {voice && <CharacterVoiceModal projectId={props.projectId} characterId={voice.characterId} characterName={voice.characterName}
        storyboard={voice.shotId ? { id: voice.shotId, variantId: voice.variantId } : undefined}
        disabled={!props.videoControls.canEdit} onClose={() => setVoice(undefined)} onSaved={() => setVoice(undefined)}
        onChanged={() => mounted.current?.update({ voiceRevision: ++voiceRevision.current })} />}
      {nodeId && (imageLoading || props.imageOpen) && <CanvasNodePanel id={nodeId}>
        {imageLoading ? <div className="canvas-loading">正在读取图片生成参数…</div> : props.imageComposer({
          close: closeImage, onBusy: value => { imageBusy.current = value; },
          onCount: count => {
            const id = Number(nodeId.split('-').pop());
            if (Number.isSafeInteger(id)) { counts.current.set(id, count); redraw(); }
          },
        })}
      </CanvasNodePanel>}
      {selected && videoShot && <CanvasNodePanel id={nodeId}>
        <CanvasVideoComposer key={selected.id} shot={videoShot} projectId={props.projectId}
          controls={props.videoControls} settings={props.settingsFor(videoShot)} ratio={props.aspectRatio}
          generating={generating || videoState(videoShot).generating} uploaded={props.uploaded} onSave={saveVideo}
          continuationOpen={continuationOpen} onContinuation={open => { setContinuationOpen(open); if (!open) refreshTail.current(selected.id); }}
          onDirector={async () => { if (await savePrompt() && await flush()) props.onDirector({ ...videoShot, ...savedShotFields.current.get(selected.id) }); }}
          prompt={{ ...props.promptOptions(videoShot), projectId: props.projectId, storyboardId: selected.id,
            assetReferences: videoShot.assetReferences, promptAssetReferences: videoShot.assetReferences, promptShots: selected.shotPlan?.shots,
            label: '分镜视频提示词', value: selectedDraft?.videoPrompt ?? getStoryboardPrompt(selected),
            document: selectedDraft?.promptDocument ?? props.promptFor(videoShot), readOnly: submitting,
            onChange: changePrompt, onCommit: changePrompt, onFocus: () => {}, onBlur: () => {} }}>
          <details className="canvas-shot-fields"><summary>分镜 {selected.storyboardNo || selected.shotNo} · 镜头描述及剧本时长</summary>
        <label className="toonflow-shot-field">镜头描述
          <textarea aria-label="镜头描述" value={description} maxLength={5000} rows={3} disabled={submitting} onChange={(event) => {
            if (!dirtyPrompt.current) props.editor.markSnapshotEdited(selected);
            dirtyPrompt.current = selected; setDescription(event.target.value);
          }} />
        </label>
        <label className="toonflow-shot-field">镜头时长（秒）
          <input type="number" min={1} max={600} step={1} value={duration} disabled={submitting} onChange={(event) => {
            if (!dirtyPrompt.current) props.editor.markSnapshotEdited(selected);
            dirtyPrompt.current = selected; setDuration(event.target.value);
          }} />
        </label>
          </details>
          {promptError && <p role="alert">{promptError}</p>}
        </CanvasVideoComposer>
      </CanvasNodePanel>}
      </ConfigProvider>
    </div>, document.body,
  );
}
