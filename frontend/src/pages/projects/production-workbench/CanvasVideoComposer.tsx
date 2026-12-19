import { useRef, useState, type ComponentProps, type ReactNode } from 'react';
import PointEstimateButton from '@/components/PointEstimateButton';
import type { PointEstimateOperation } from '@/services/point-estimate';
import type { ProjectModelOption } from './ai-config/service';
import MaterialPromptEditor, { type MaterialPromptEditorHandle } from './MaterialPromptEditor';
import { usePromptVoices } from './usePromptVoiceLabels';
import { referenceAudioPlan } from './reference-audio-plan';
import StoryboardImageUpload from './StoryboardImageUpload';
import VideoContinuationControl from './VideoContinuationControl';
import type { StoryboardShot, StoryboardPromptNode } from './service';
import type { VideoGenerationSettings, VideoSettingsSaveStatus } from './useStoryboardVideoSettings';

type Mention = Extract<StoryboardPromptNode, { type: 'mention' }>;
export type CanvasVideoControls = {
  canEdit: boolean;
  models: ProjectModelOption[];
  modelId?: number;
  changeModel: (id: number) => void;
  save: (id: number, settings: VideoGenerationSettings) => void;
  statuses: Record<number, VideoSettingsSaveStatus>;
  audio: Mention[];
  preview: (shots: StoryboardShot[]) => PointEstimateOperation[] | undefined;
  generate: (shot: StoryboardShot) => Promise<void>;
};

type Props = {
  shot: StoryboardShot;
  projectId: number;
  controls: CanvasVideoControls;
  settings: VideoGenerationSettings;
  ratio?: string;
  prompt: ComponentProps<typeof MaterialPromptEditor>;
  generating: boolean;
  continuationOpen: boolean;
  onContinuation: (open: boolean) => void;
  uploaded: (node: Mention) => void;
  onSave: (generate: boolean) => void;
  onDirector: () => void;
  children: ReactNode;
};

export default function CanvasVideoComposer({ shot, projectId, controls, settings, ratio, prompt, generating,
  continuationOpen, onContinuation, uploaded, onSave, onDirector, children }: Props) {
  const editor = useRef<MaterialPromptEditorHandle>(null);
  const [expanded, setExpanded] = useState(false);
  const model = controls.models.find(entry => entry.id === controls.modelId);
  const limits = model?.constraints;
  const duration = limits?.duration;
  const min = duration?.min ?? 4;
  const max = duration?.max ?? 15;
  const nodes = prompt.document?.nodes ?? [];
  const voices = usePromptVoices(projectId, shot.id, nodes, shot.assetReferences);
  const audio = referenceAudioPlan(nodes, voices, settings.generateAudio, controls.audio, limits);
  const disabled = prompt.readOnly || !controls.canEdit;
  const save = (patch: Partial<VideoGenerationSettings>) => controls.save(shot.id, { ...settings, ...patch });
  const references = new Map<string, { name: string; url?: string | null }>();
  for (const ref of shot.assetReferences ?? []) {
    references.set(ref.variantId ? 'ASSET_VISUAL_VARIANT:' + ref.variantId : 'binding:' + ref.id,
      { name: ref.variantName || ref.assetName || ref.sourceName || '资产', url: ref.imageThumbnailUrl || ref.imageUrl });
  }
  for (const node of nodes) {
    if (node.type !== 'mention') continue;
    const id = node.sourceType + ':' + node.sourceId;
    if (references.has(id)) continue;
    const url = node.sourceType === 'VIDEO_FRAME' ? `/api/projects/${projectId}/ai-image-results/${node.sourceId}/thumbnail`
      : node.sourceType === 'STORYBOARD_FIRST_FRAME' ? shot.firstFrameThumbnailUrl : prompt.referenceThumbnails.get(id);
    references.set(id, { name: node.displayName, url: node.mediaType === 'AUDIO' ? undefined : url });
  }
  return <div className={'canvas-video-composer' + (expanded ? ' expanded' : '')}>
    <div className="canvas-gen-tools canvas-panel-grip">
      <span className="canvas-panel-grip canvas-grip-dots" title="拖动面板，双击恢复跟随节点" />
      <button type="button" disabled={disabled} onClick={() => editor.current?.openReferences()}>选择参考</button>
      <VideoContinuationControl projectId={projectId} storyboardId={shot.id} open={continuationOpen}
        onOpenChange={onContinuation} disabled={disabled} modelSupported={(limits?.video?.maxCount ?? 0) > 0} />
      <button type="button" onClick={onDirector}>3D导演台</button>
      <button type="button" onClick={() => setExpanded(!expanded)}>{expanded ? '收起' : '放大'}</button>
      <button type="button" aria-label="保存并关闭" disabled={prompt.readOnly} onClick={() => onSave(false)}>×</button>
    </div>
    <div className="canvas-gen-strip">
      {[...references].map(([id, ref]) => <span key={id} title={ref.name}>{ref.url ? <img src={ref.url} alt={ref.name} /> : ref.name}</span>)}
      <StoryboardImageUpload projectId={projectId} storyboardId={shot.id} storyboardNo={shot.storyboardNo || shot.shotNo}
        disabled={disabled} onUploaded={image => {
          const ref: Mention = { type: 'mention', mediaType: 'IMAGE', sourceType: 'IMAGE_MATERIAL', sourceId: image.materialId, displayName: image.name };
          uploaded(ref); editor.current?.appendReference(ref);
        }} />
      <button type="button" disabled={disabled} aria-label="添加提示词引用" onClick={() => editor.current?.openReferences()}>＋</button>
    </div>
    <MaterialPromptEditor {...prompt} readOnly={disabled} ref={editor} onContinue={() => onContinuation(true)}
      resolvedVoiceLabels={new Map([...voices].map(([id, entry]) => [id, entry.label]))} />
    {audio.problem && <div role="alert">{audio.problem}</div>}
    {children}
    <div className="canvas-gen-tools">
      <select aria-label="视频模型" disabled={disabled} value={controls.modelId ?? ''} onChange={event => {
        const id = Number(event.target.value);
        const next = controls.models.find(item => item.id === id)?.constraints;
        const resolutions = next?.resolutions ?? ['720p'];
        const seconds = settings.durationSeconds === -1 && next?.duration?.intelligent ? -1
          : Math.max(next?.duration?.min ?? 4, Math.min(next?.duration?.max ?? 15, settings.durationSeconds));
        controls.changeModel(id);
        if (!resolutions.includes(settings.resolution) || seconds !== settings.durationSeconds)
          save({ resolution: resolutions.includes(settings.resolution) ? settings.resolution : resolutions[0], durationSeconds: seconds });
      }}>
        <option disabled value="">选择模型</option>
        {controls.models.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
      </select>
      <select aria-label="生成时长" disabled={disabled} value={settings.durationSeconds} onChange={event => save({ durationSeconds: Number(event.target.value) })}>
        {(duration?.intelligent || settings.durationSeconds === -1) && <option value={-1}>智能时长</option>}
        {Array.from({ length: max - min + 1 }, (_, i) => min + i).map(seconds => <option key={seconds} value={seconds}>{seconds} 秒</option>)}
      </select>
      <select aria-label="分辨率" disabled={disabled} value={settings.resolution} onChange={event => save({ resolution: event.target.value })}>
        {(limits?.resolutions ?? ['720p']).map(value => <option key={value}>{value}</option>)}
      </select>
      <span>{ratio || '9:16'}</span>
      <label><input type="checkbox" disabled={disabled} checked={settings.generateAudio} onChange={event => save({ generateAudio: event.target.checked })} />声音</label>
      <label><input type="checkbox" disabled={disabled} checked={settings.watermark} onChange={event => save({ watermark: event.target.checked })} />水印</label>
      {controls.statuses[shot.id] === 'error' && <button type="button" onClick={() => save({})}>重试保存参数</button>}
      <button type="button" disabled={disabled} onClick={() => onSave(false)}>保存</button>
      <PointEstimateButton compact operations={controls.preview([shot])} type="primary" disabled={disabled || generating || Boolean(audio.problem) || !model || controls.statuses[shot.id] === 'error'} onClick={() => onSave(true)}>
        {generating ? '生成中…' : '生成视频 ↑'}
      </PointEstimateButton>
    </div>
  </div>;
}
