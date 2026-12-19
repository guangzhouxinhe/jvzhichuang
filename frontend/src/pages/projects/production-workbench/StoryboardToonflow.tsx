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
import MaterialPromptEditor from './MaterialPromptEditor';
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

type Props = {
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
  promptOptions: (shot: StoryboardShot) => Pick<PromptEditorProps, 'characters' | 'referenceThumbnails' | 'renderReferencePicker'>;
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
  const [frameCapture, setFrameCapture] = useState<{ resultId: number; storyboardNo: number; from?: string }>();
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
        if (canvasDisplay.current) mounted.current?.update(canvasDisplay.current());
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
    if (saveState.current.upload) return;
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
        const entry = '/toonflow-editors/editor.js?view=20261219';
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
            ...(chain ? { bindings: shot.assetReferences ?? [],
              document: latest.current.promptFor(shot),
              thumbnails: latest.current.promptOptions(shot).referenceThumbnails,
              firstFrame: shot.firstFrameThumbnailUrl || shot.firstFrameUrl,
              model: latest.current.videoModel, voiceLimit: latest.current.voiceLimit,
              ratio: latest.current.aspectRatio,
              settings: latest.current.settingsFor(shot),
              video: shot.currentVideoResultId ? { id: shot.currentVideoResultId, url: shot.currentVideoUrl } : null,
            } : {}),
          }; }) });
        if (chain) canvasDisplay.current = () => ({ episode: display() });
        const host = await module.mountEditor(element, item.kind, item.kind === 'canvas' ? {
          episode: display(), layout: stored.data, onLayout: changeDocument, projectId,
          chain,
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
            setFrameCapture({ resultId, storyboardNo: shot?.storyboardNo || shot?.shotNo || 0, from });
          },
          openVideoAudio: (resultId: number, shotId?: number, from?: string) => {
            const shot = loaded.find(entry => entry.id === shotId);
            setAudioExtraction({ resultId, sourceName: shot ? `分镜 ${shot.storyboardNo || shot.shotNo}` : `视频 ${resultId}`, from });
          },
          changeShotReference: async (id: number, reference: CanvasReference | CanvasInput | CanvasBinding, add: boolean) => {
            if (!await savePrompt()) throw new Error('请先保存当前分镜修改。');
            const shot = loaded.find(entry => entry.id === id);
            if (!shot) throw new Error('找不到当前分镜。');
            if ('bindingId' in reference && reference.bindingId) {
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
          onEdit: async (id: number) => {
            if (dirtyPrompt.current?.id === id || !await savePrompt()) return;
            const shot = loaded.find((entry) => entry.id === id);
            if (!shot) return;
            const fields = savedShotFields.current.get(id) ?? shot;
            setDescription(fields.visualDescription);
            setDuration(fields.durationSeconds === undefined || fields.durationSeconds === null ? '' : String(fields.durationSeconds));
            setPromptError(''); setSelected({ ...shot, ...fields });
          },
          onDirector: async (id: number) => {
            const shot = loaded.find((candidate) => candidate.id === id);
            if (shot && await savePrompt() && await flush()) latest.current.onDirector({ ...shot, ...savedShotFields.current.get(id) });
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

  return createPortal(
    <div className="toonflow-workbench dark" role="dialog" aria-modal="true" aria-label={props.target.kind === 'canvas' ? '本集画布' : '3D导演台'}>
      <link rel="stylesheet" href="/toonflow-editors/editor.css?view=20261219" />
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
      {frameCapture && <VideoFrameCaptureModal projectId={props.projectId}
        resultId={frameCapture.resultId} storyboardNo={frameCapture.storyboardNo} onClose={() => setFrameCapture(undefined)}
        onSaved={frame => mounted.current?.update({ addedMedia: { from: frameCapture.from,
          name: `视频 #${frameCapture.resultId} · ${frame.timeSeconds.toFixed(2)} 秒截帧`,
          reference: { kind: 'IMAGE', id: frame.id, resourceType: 'AI_IMAGE_RESULT', category: 'VIDEO_FRAME' },
        } })} />}
      {audioExtraction && <VideoAudioExtractionModal projectId={props.projectId} projectName={props.projectName}
        resultId={audioExtraction.resultId} sourceName={audioExtraction.sourceName} onClose={() => setAudioExtraction(undefined)}
        onSaved={audio => mounted.current?.update({ addedMedia: { from: audioExtraction.from, name: audio.name,
          reference: { kind: 'AUDIO', id: audio.resourceId, resourceType: audio.resourceType },
        } })} />}
      {selected && <section className="toonflow-workbench-prompt" aria-label="编辑分镜">
        <header>分镜 {selected.storyboardNo || selected.shotNo}</header>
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
        <MaterialPromptEditor key={selected.id} {...props.promptOptions(selected)}
          projectId={props.projectId} storyboardId={selected.id} assetReferences={selected.assetReferences}
          promptAssetReferences={selected.assetReferences ?? []} promptShots={selected.shotPlan?.shots}
          label="分镜视频提示词" value={selectedDraft?.videoPrompt ?? getStoryboardPrompt(selected)}
          document={selectedDraft?.promptDocument ?? props.promptFor(selected)} readOnly={submitting}
          onChange={changePrompt} onCommit={changePrompt}
          onFocus={() => {}} onBlur={() => {}} />
        {promptError && <p role="alert">{promptError}</p>}
        <footer>
          <button type="button" disabled={submitting} onClick={() => void savePrompt()}>{submitting ? '保存中…' : '保存分镜'}</button></footer>
      </section>}
    </div>, document.body,
  );
}
