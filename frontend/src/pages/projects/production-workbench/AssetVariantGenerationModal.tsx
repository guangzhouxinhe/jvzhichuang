import { CloseOutlined, UploadOutlined } from '@ant-design/icons';
import { App, Button, Input, Modal, Pagination } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { queryProjectAssetLibrary, type AssetLibraryItem } from '@/pages/asset-library/service';
import { getCurrentTenantId } from '@/services/account-team/auth';
import LazyMediaImage from '@/components/LazyMediaImage';
import PointEstimateButton from '@/components/PointEstimateButton';
import { type MediaUploadHandle, startMediaUpload } from '@/services/mediaUpload';
import type { ProjectModelOption } from './ai-config/service';
import {
  type AiImageResult,
  queryAiImageResults,
  selectAiImageResult,
  uploadVisualVariantReference,
  type VisualVariant,
} from './service';
import styles from './AssetVariantGenerationModal.module.css';

export type AssetVariantGenerationValues = {
  gptOptions?: import('./AssetGptSettings').GptOptions;
  prompt: string;
  negativePrompt?: string;
  modelId?: number;
  aspectRatio: string;
  imageCount: number;
};

export type AssetVariantGenerationReferences = {
  usePrimaryReference?: boolean;
  uploadedReferenceIds?: number[];
};

const MAX_REFERENCES = 4;
const REFERENCE_IMAGE_TYPES = ['image/jpeg', 'image/png', 'image/webp'];

type Props = {
  open: boolean;
  canvas?: { referenceIds: number[]; usePrimary: boolean; onCount: (count: number) => void; onBusy: (busy: boolean) => void };
  projectId: number;
  variant?: VisualVariant;
  assetType?: VisualVariant['assetType'];
  primaryVariant?: VisualVariant | null;
  imageModels: ProjectModelOption[];
  values: AssetVariantGenerationValues;
  submitting: boolean;
  disabled?: boolean;
  onChange: (values: Partial<AssetVariantGenerationValues>) => void;
  onCancel: () => void;
  onSubmit: (references: AssetVariantGenerationReferences) => void;
  onImageSelected: () => Promise<void>;
};

type PreviewImage = { id?: number | null; thumbnailUrl?: string | null };

export default function AssetVariantGenerationModal(props: Props) {
  return props.open && props.variant ? (
    <GenerationDialog key={`${props.projectId}-${props.variant.id}`} {...props} variant={props.variant} />
  ) : null;
}

function GenerationDialog({
  projectId, variant, assetType, primaryVariant, imageModels, values, submitting,
  canvas, disabled, onChange, onCancel, onSubmit, onImageSelected,
}: Props & { variant: VisualVariant }) {
  const { message } = App.useApp();
  const label = { CHARACTER: '角色', SCENE: '场景', PROP: '道具' }[assetType || variant.assetType];
  const [initialTaskId] = useState(variant.generationStatus === 'GENERATING' ? undefined : variant.generationTaskId);
  const [preview, setPreview] = useState<PreviewImage>();
  const [results, setResults] = useState<AiImageResult[]>([]);
  const [page, setPage] = useState(1);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const [reload, setReload] = useState(0);
  const [selecting, setSelecting] = useState(false);
  const [includePrimary, setIncludePrimary] = useState(canvas?.usePrimary ?? !variant.primary);
  const [references, setReferences] = useState<{ id: number; name: string; thumbnailUrl: string }[]>([]);
  const [library, setLibrary] = useState<AssetLibraryItem[]>();
  const [libraryPage, setLibraryPage] = useState(1);
  const [more, setMore] = useState(false);
  const [libraryBusy, setLibraryBusy] = useState(false);
  const [showHistory, setShowHistory] = useState(false);
  const [expanded, setExpanded] = useState(false);
  const browse = async (current: number) => {
    setLibraryBusy(true);
    try {
      const { data: { items } } = await queryProjectAssetLibrary(projectId, { mediaType: 'IMAGE', current, pageSize: 18 });
      setLibrary(items.data.filter(item => item.resourceType === 'AI_IMAGE_RESULT'));
      setLibraryPage(current); setMore(current * items.pageSize < items.total);
    } catch { message.error('素材库读取失败'); }
    finally { setLibraryBusy(false); }
  };
  const pick = async (item: Pick<AssetLibraryItem, 'id' | 'name'>) => {
    setLibraryBusy(true);
    try {
      const tenant = getCurrentTenantId();
      const response = await fetch('/api/projects/' + projectId + '/ai-image-results/' + item.id + '/download-file', {
        headers: tenant ? { 'X-Tenant-Id': String(tenant) } : undefined,
      });
      if (!response.ok) throw new Error();
      const blob = await response.blob();
      if (!mounted.current) return;
      setLibrary(undefined);
      await uploadReferences([new File([blob], item.name + '.' + blob.type.split('/')[1], { type: blob.type })]);
    } catch { message.error('素材原图读取失败'); }
    finally { setLibraryBusy(false); }
  };
  const [uploading, setUploading] = useState(false);
  const [dragOver, setDragOver] = useState(false);
  const fileInput = useRef<HTMLInputElement>(null);
  const uploadHandle = useRef<MediaUploadHandle | undefined>(undefined);
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      uploadHandle.current?.cancel();
    };
  }, []);
  const generating = variant.generationStatus === 'GENERATING';
  useEffect(() => { canvas?.onBusy(uploading || selecting || libraryBusy); }, [uploading, selecting, libraryBusy, canvas]);
  const busy = submitting || selecting || generating || disabled || uploading;
  const referenceVariant = variant.primary ? variant : primaryVariant;
  const hasPrimary = variant.primary
    ? Boolean(variant.currentImageResultId || variant.currentImageUrl)
    : Boolean(primaryVariant?.usable);
  const primaryThumbnail = referenceVariant?.currentImageThumbnailUrl || referenceVariant?.currentImageUrl;
  const usePrimaryReference = hasPrimary && includePrimary;
  const referenceCount = references.length + Number(usePrimaryReference);
  const referenceOptions: AssetVariantGenerationReferences = {
    usePrimaryReference,
    uploadedReferenceIds: references.map(({ id }) => id),
  };
  const current = { id: variant.currentImageResultId, thumbnailUrl: variant.currentImageThumbnailUrl };
  const selected = preview || current;
  const latestTaskId = variant.generationTaskId !== initialTaskId ? variant.generationTaskId : undefined;
  const latest = latestTaskId ? results.filter((image) => image.taskId === latestTaskId) : [];
  const history = results.filter((image) => !latestTaskId || image.taskId !== latestTaskId);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setLoadFailed(false);
    setResults([]);
    void queryAiImageResults(projectId, {
      targetType: 'VISUAL_VARIANT', targetId: variant.id, current: page, pageSize: 20,
    }, controller.signal).then((response) => {
      if (controller.signal.aborted) return;
      if (!response.success) throw new Error(response.errorMessage);
      setResults(response.data.data);
      setTotal(response.data.total);
      canvas?.onCount(response.data.total);
    }).catch(() => {
      if (!controller.signal.aborted) setLoadFailed(true);
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [projectId, variant.id, variant.currentImageResultId, variant.generationTaskId, variant.generationStatus, page, reload]);

  // New results always enter the first page; keep a deliberately selected historical preview intact.
  useEffect(() => { setPage(1); }, [variant.currentImageResultId, variant.generationTaskId]);

  const uploadReferences = async (files: File[]) => {
    if (busy || files.length === 0) return;
    if (files.length > MAX_REFERENCES - referenceCount) {
      message.error('参考图最多 4 张（含主图）');
      return;
    }
    const valid = files.every((file) => REFERENCE_IMAGE_TYPES.includes(file.type)
      && file.size > 0 && file.size <= 20 * 1024 * 1024);
    if (!valid) {
      message.error('请选择不超过20MB的 JPG、PNG 或 WebP 图片');
      return;
    }
    setUploading(true);
    try {
      for (const file of files) {
        const handle = await startMediaUpload(file, { projectId });
        if (!mounted.current) {
          handle.cancel();
          return;
        }
        uploadHandle.current = handle;
        const { sessionToken } = await handle.attempt;
        if (!mounted.current) return;
        const response = await uploadVisualVariantReference(projectId, variant.id, sessionToken);
        if (!response.success) throw new Error(response.errorMessage || '参考图保存失败');
        if (!mounted.current) return;
        setReferences((previous) => [...previous, { ...response.data, name: file.name }]);
      }
    } catch (error) {
      if (mounted.current) message.error(error instanceof Error ? error.message : '参考图上传失败，请重试');
    } finally {
      uploadHandle.current = undefined;
      if (mounted.current) setUploading(false);
    }
  };

  const confirm = async () => {
    if (busy) return;
    if (!selected.id || selected.id === current.id) { onCancel(); return; }
    setSelecting(true);
    try {
      const response = await selectAiImageResult(projectId, selected.id);
      if (!response.success) throw new Error(response.errorMessage || '配图选用失败');
      if (!mounted.current) return;
      await onImageSelected();
      if (mounted.current) onCancel();
    } catch (error) {
      if (mounted.current) message.error(error instanceof Error ? error.message : '配图选用失败，请重试');
    } finally {
      if (mounted.current) setSelecting(false);
    }
  };

  const thumbnail = (image: PreviewImage, name: string) => (
    <button
      type="button"
      key={image.id ?? name}
      className={styles.thumbnail}
      aria-label={name}
      aria-pressed={Boolean(image.thumbnailUrl && selected.id === image.id)}
      disabled={!image.thumbnailUrl || selecting}
      onClick={() => setPreview(image)}
    >
      {image.thumbnailUrl ? (
        <LazyMediaImage native src={image.thumbnailUrl} alt={name} height="100%" imageStyle={{ objectFit: 'contain' }} />
      ) : <span className={styles.empty}>暂无</span>}
    </button>
  );

  const composer = (
    <section className={styles.composer} aria-label={`${variant.name}视觉生成任务`}>
          <div className={styles.composerHeading}>
            {canvas ? <div className="canvas-gen-tools canvas-panel-grip">
              <span className="canvas-panel-grip canvas-grip-dots" title="拖动面板，双击恢复跟随节点" />
              <button type="button" disabled={Boolean(busy || libraryBusy || referenceCount >= MAX_REFERENCES)} onClick={() => library ? setLibrary(undefined) : void browse(1)}>选择参考</button>
              <button type="button" onClick={() => setShowHistory(!showHistory)}>历史版本 · {total}</button>
              <span>{label} · {variant.name}</span>
              <button type="button" onClick={() => setExpanded(!expanded)}>{expanded ? '收起' : '放大'}</button>
              <button type="button" onClick={onCancel} aria-label="关闭生成面板">×</button>
            </div> : <span>{variant.name} · 视觉生成任务</span>}
          </div>
          {canvas && canvas.referenceIds.length > 0 && <div className="canvas-gen-strip">上次参考 · 点击复用
            {canvas.referenceIds.map(id => <button type="button" key={id} disabled={libraryBusy || Boolean(busy) || referenceCount >= MAX_REFERENCES}
              onClick={() => void pick({ id, name: '历史参考' })}><img src={'/api/projects/' + projectId + '/ai-image-results/' + id + '/thumbnail'} alt="历史参考" /></button>)}
          </div>}
          {canvas && library && <div className="canvas-gen-strip">
            <button type="button" disabled={libraryBusy || libraryPage < 2} onClick={() => void browse(libraryPage - 1)}>上一页</button>
            {library.map(item => <button key={item.id} type="button" disabled={libraryBusy || Boolean(busy)} onClick={() => void pick(item)}><img src={item.thumbnailUrl} alt={item.name} /></button>)}
            {!library.length && '暂无图片'}
            <button type="button" disabled={libraryBusy || !more} onClick={() => void browse(libraryPage + 1)}>下一页</button>
          </div>}
          {canvas && showHistory && <div className="canvas-gen-strip">
            {loading && '正在读取…'}{loadFailed && <button type="button" onClick={() => setReload(reload + 1)}>重试</button>}
            {page > 1 && <button type="button" onClick={() => setPage(page - 1)}>上一页</button>}
            {results.map(image => thumbnail(image, '预览配图' + image.id))}
            {page * 20 < total && <button type="button" onClick={() => setPage(page + 1)}>下一页</button>}
            {preview && <button type="button" disabled={Boolean(busy) || preview.id === current.id} onClick={() => void confirm()}>选为当前图</button>}
          </div>}
          {canvas && showHistory && preview?.thumbnailUrl && <img className="canvas-history-preview" src={preview.thumbnailUrl} alt="配图预览" />}
          <fieldset className={styles.references} aria-label="参考图">
            {hasPrimary && (
              <label className={styles.reference}>
                {primaryThumbnail && <LazyMediaImage native src={primaryThumbnail} alt={`${variant.name}引用图`} height={44} width={52} imageStyle={{ objectFit: 'contain' }} />}
                <span><input type="checkbox" checked={usePrimaryReference}
                  disabled={Boolean(busy) || (!usePrimaryReference && referenceCount >= MAX_REFERENCES)}
                  onChange={(event) => setIncludePrimary(event.target.checked)} />{variant.primary ? '参考当前主图' : '参考主图'}</span>
              </label>
            )}
            {references.map((image) => (
              <div key={image.id} className={styles.reference}>
                <LazyMediaImage native src={image.thumbnailUrl} alt={image.name} height={44} width={52} imageStyle={{ objectFit: 'contain' }} />
                <Button type="text" icon={<CloseOutlined />} className={styles.removeReference}
                  aria-label={`移除参考图 ${image.name}`} title={`移除 ${image.name}`} disabled={Boolean(busy)}
                  onClick={() => setReferences((previous) => previous.filter(({ id }) => id !== image.id))} />
              </div>
            ))}
            <input ref={fileInput} type="file" hidden multiple accept={REFERENCE_IMAGE_TYPES.join(',')}
              aria-label="选择参考图" disabled={Boolean(busy) || referenceCount >= MAX_REFERENCES}
              onChange={(event) => {
                const files = Array.from(event.currentTarget.files ?? []);
                event.currentTarget.value = '';
                void uploadReferences(files);
              }} />
            <Button icon={<UploadOutlined />} className={styles.uploadReference} loading={uploading}
              aria-label="上传参考图" title="上传参考图（JPG、PNG、WebP，单张最大20MB）"
              disabled={Boolean(busy) || referenceCount >= MAX_REFERENCES} onClick={() => fileInput.current?.click()} />
            <span className={styles.referenceCount} aria-live="polite">{referenceCount}/{MAX_REFERENCES} 张</span>
          </fieldset>
          <Input.TextArea
            aria-label={`${variant.name}生成提示词`}
            className={styles.prompt} rows={canvas ? expanded ? 14 : 5 : undefined}
            value={values.prompt}
            disabled={Boolean(busy)}
            onChange={(event) => onChange({ prompt: event.target.value })}
          />
          <Input.TextArea
            aria-label={`${variant.name}负向提示词`}
            placeholder="负向提示词"
            value={values.negativePrompt ?? variant.generationSpec?.negativePrompt ?? ''}
            disabled={Boolean(busy)}
            onChange={(event) => onChange({ negativePrompt: event.target.value })}
          />
          {variant.errorMessage ? <div role="alert" className={styles.error}>{variant.errorMessage}</div> : null}
          <div className={styles.controls}>
            <div className={styles.selects}>
              <select aria-label="图片模型" disabled={Boolean(busy)} value={values.modelId ?? ''} onChange={(event) => onChange({ modelId: event.target.value ? Number(event.target.value) : undefined })}>
                <option value="">使用项目默认模型</option>
                {imageModels.map((model) => <option key={model.id} value={model.id}>{model.name}</option>)}
              </select>
              <select aria-label="生成数量" disabled={Boolean(busy)} value={values.imageCount} onChange={(event) => onChange({ imageCount: Number(event.target.value) })}>
                {[1, 2, 4].map((count) => <option key={count} value={count}>{count} 张</option>)}
              </select>
              <select aria-label="画面比例" disabled={Boolean(busy)} value={values.aspectRatio} onChange={(event) => onChange({ aspectRatio: event.target.value })}>
                {['ASSET', '3:4', '4:3', '1:1', '16:9', '9:16'].map((ratio) => <option key={ratio} value={ratio}>{ratio === 'ASSET' ? '按资产方案' : ratio}</option>)}
              </select>
              <span className={styles.priceNote}>积分按所选模型实时结算</span>
            </div>
            <PointEstimateButton operations={values.prompt.trim() ? [{ url: `/api/projects/${projectId}/ai-image-tasks`, data: {
              taskType: assetType || variant.assetType, targetType: 'VISUAL_VARIANT', targetId: variant.id,
              ...values, ...referenceOptions,
            } }] : undefined} type="primary" aria-label={`提交${variant.name}生成`} loading={submitting || generating} disabled={Boolean(busy)} onClick={() => onSubmit(referenceOptions)}>
              {generating ? '正在生成' : '生成图片'}
            </PointEstimateButton>
          </div>
        </section>
  );
  if (canvas) return composer;
  return (
    <Modal
      title={(
        <div className={styles.header}>
          <span>{label}生成</span>
          <Button type="primary" aria-label={`确认${label}`} disabled={Boolean(busy) || !selected.thumbnailUrl} loading={selecting} onClick={() => void confirm()}>
            确认{label}
          </Button>
        </div>
      )}
      open
      width="min(1680px, calc(100vw - 32px))"
      style={{ top: 16, paddingBottom: 0 }}
      styles={{ body: { height: 'calc(100dvh - 132px)', minHeight: 0 }, header: { marginBottom: 16 } }}
      footer={null}
      mask={{ closable: false }}
      onCancel={selecting ? undefined : onCancel}
      modalRender={(node) => (
        <div
          className={`${styles.dropZone}${dragOver && !busy && referenceCount < MAX_REFERENCES ? ` ${styles.dragOver}` : ''}`}
          onDragOver={(event) => {
            if (!event.dataTransfer.types.includes('Files')) return;
            event.preventDefault();
            event.dataTransfer.dropEffect = busy || referenceCount >= MAX_REFERENCES ? 'none' : 'copy';
            setDragOver(true);
          }}
          onDragLeave={(event) => {
            if (!(event.relatedTarget instanceof Node) || !event.currentTarget.contains(event.relatedTarget)) {
              setDragOver(false);
            }
          }}
          onDrop={(event) => {
            const files = Array.from(event.dataTransfer.files);
            if (files.length === 0) return;
            event.preventDefault();
            setDragOver(false);
            void uploadReferences(files);
          }}
        >
          {node}
        </div>
      )}
    >
      <div className={styles.workspace}>
        <div className={styles.previewLayout}>
          <section className={styles.preview} aria-label="资产配图预览">
            <div className={styles.previewLabel}>{!preview || preview.id === current.id ? '当前主图' : '配图预览'}</div>
            <div className={styles.stage}>
              {selected.thumbnailUrl ? (
                <LazyMediaImage
                  native src={selected.thumbnailUrl}
                  alt={preview && preview.id !== current.id ? `${variant.name}历史配图预览` : `${variant.name}当前图`}
                  height="100%" imageStyle={{ objectFit: 'contain' }}
                />
              ) : <span className={styles.empty}>暂无当前图</span>}
            </div>
          </section>
          <aside className={styles.historyRail} aria-label="资产配图记录">
            <section className={styles.imageGroup} aria-label="当前配图">
              <div className={styles.groupLabel}>当前</div>
              {thumbnail(current, '预览当前配图')}
            </section>
            <section className={styles.imageGroup} aria-label="最新配图">
              <div className={styles.groupLabel}>最新</div>
              {generating || submitting ? <div role="status" className={styles.generating}>正在生成<span>···</span></div> : null}
              {latest.map((image) => thumbnail(image, `预览最新配图${image.id}`))}
              {!latest.length && !generating && !submitting ? <div className={styles.empty}>暂无</div> : null}
            </section>
            <section className={styles.imageGroup} aria-label="历史配图">
              <div className={styles.groupLabel}>历史</div>
              {loading ? <div role="status" className={styles.empty}>加载中</div> : null}
              {loadFailed ? <button type="button" className={styles.retry} onClick={() => setReload((value) => value + 1)}>加载失败，重试</button> : null}
              {history.map((image) => thumbnail(image, `预览历史配图${image.id}`))}
              {!loading && !loadFailed && !history.length ? <div className={styles.empty}>暂无历史配图</div> : null}
              {total > 20 ? <Pagination simple size="small" current={page} pageSize={20} total={total} showSizeChanger={false} onChange={setPage} /> : null}
            </section>
          </aside>
        </div>
        {composer}
      </div>
    </Modal>
  );
}
