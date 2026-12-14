import { request } from '@umijs/max';
import { useEffect, useRef, useState, useSyncExternalStore, type ComponentProps } from 'react';
import { createPortal } from 'react-dom';
import { startMediaUpload } from '@/services/mediaUpload';
import type { AssetLibraryResponse } from '@/pages/asset-library/service';
import type { AudioReference, EffectiveStoryboardVoice } from '@/pages/asset-library/audio-service';
import type { MediaPage } from '@/services/media/paging';
import type { VideoGenerationSettings } from './useStoryboardVideoSettings';
import MaterialPromptEditor from './MaterialPromptEditor';
import { queryStoryboardEditorPage, type AiVideoResult, type AiVideoTask, type ApiResponse, type EpisodeComposeItem, type EpisodeVideoVersion, type StoryboardPromptDocument, type StoryboardShot } from './service';
import { bindStoryboardImageUpload } from './storyboard-image-upload';
import { getStoryboardPrompt, getStoryboardScriptText } from './storyboard-model';
import { promptText } from './storyboard-references';
import type { StoryboardEditorController } from './useStoryboardEditorController';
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
        const entry = '/toonflow-editors/editor.js?view=2';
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
      <link rel="stylesheet" href="/toonflow-editors/editor.css" />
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
