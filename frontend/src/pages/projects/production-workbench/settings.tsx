import PointEstimateButton from '@/components/PointEstimateButton';
import PointEstimateModal from '@/components/PointEstimateButton/Modal';
import {
  AudioOutlined,
  CloseOutlined,
  DeleteOutlined,
  DownOutlined,
  EditOutlined,
  PlusOutlined,
  RobotOutlined,
  SearchOutlined,
} from '@ant-design/icons';
import { useOutletContext, useParams } from '@umijs/max';
import {
  App,
  Button,
  Checkbox,
  Dropdown,
  Empty,
  Flex,
  Input,
  InputNumber,
  type InputRef,
  Modal,
  Pagination,
  Popover,
  Radio,
  Skeleton,
  Spin,
  Tag,
  Typography,
} from 'antd';
import {
  type WheelEvent as ReactWheelEvent,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { createPortal } from 'react-dom';
import AssetSettingsIcon, { AssetSettingsPlaceholder } from './AssetSettingsIcon';
import AiExecutionStatus from '@/components/AiExecutionStatus';
import { isPointEstimateCancelled } from '@/services/point-estimate';
import AssetNameEditor from './AssetNameEditor';
import ManualAssetCreate from './ManualAssetCreate';
import AssetLocalImageUpload from './AssetLocalImageUpload';
import AssetNormalizationPanel from './AssetNormalizationPanel';
import AssetVisualPromptEditor from './AssetVisualPromptEditor';
import type { ProductionWorkbenchOutletContext } from './index';
import { useAssetGptSettings } from './AssetGptSettings';
import AssetVariantGenerationModal, {
  type AssetVariantGenerationReferences,
} from './AssetVariantGenerationModal';
import CharacterVoiceModal from './CharacterVoiceModal';
import PropSimplificationControl from './PropSimplificationControl';
import { propProductionView, type PropSimplificationStatus } from './prop-simplification-service';
import CharacterPromptSimilarity from './CharacterPromptSimilarity';
import {
  type ProjectModelOption,
  queryProjectAiConfig,
  queryProjectAiModels,
} from './ai-config/service';
import StableImage from './StableImage';
import VirtualAvatarPanel from './VirtualAvatarPanel';
import styles from './settings.module.css';
import { assetAppearanceSummary, assetMatchesGeneration, type AssetGenerationFilter } from './asset-presentation';
import {
  type AssetImageBatch,
  type AssetDeletionImpact,
  type AssetImageBatchPreflight,
  type AssetImageBatchValues,
  type AssetPromptPolicy,
  type AssetReextractionPreflight,
  type AssetSettingsWorkspace,
  type AssetVisualWorkspace,
  type CharacterAsset,
  createAiImageTask,
  createAssetImageBatch,
  createVisualVariant,
  deleteScriptElement,
  deleteVisualVariant,
  type PropAsset,
  queryAssetImageBatch,
  queryAssetDeletionImpact,
  queryAssetImageBatchPreflight,
  queryAssetReextractionPreflight,
  queryAssetSettingsSummary,
  queryAssetVisualWorkspace,
  retryAssetImageBatch,
  renameScriptElement,
  renameVisualVariant,
  type SceneAsset,
  type ScriptElementType,
  selectPrimaryVisualVariant,
  submitAssetReextraction,
  updateScriptElement,
  updateVisualVariant,
  type VisualVariant,
} from './service';
import {
  conflictingExecutionId,
  useAssetExtractionTracking,
} from './useAssetExtractionTracking';

type ElementType = Exclude<ScriptElementType, 'ALL'>;
type AssetRecord = CharacterAsset | SceneAsset | PropAsset;
const assetDisplayName = (item: AssetRecord) => ('production' in item ? item.production?.name : undefined) || item.name;

const emptyWorkspace = (projectId: number): AssetSettingsWorkspace => ({
  projectId,
  characters: [],
  scenes: [],
  props: [],
});

const elementLabels: Record<ElementType, string> = {
  CHARACTER: '角色',
  SCENE: '场景',
  PROP: '道具',
};

const scopeLabels: Record<ScriptElementType, string> = {
  ALL: '全部资产',
  ...elementLabels,
};

const generationStatusLabel = (status: string) =>
  ({
    NOT_STARTED: '待生成',
    GENERATING: '生成中',
    FAILED: '生成失败',
  })[status] ?? status;

const hasGeneratingVisualImages = (visual?: AssetVisualWorkspace) =>
  (visual?.generationSummary.GENERATING ?? 0) > 0 ||
  Boolean(visual?.variants.some((variant) => variant.generationStatus === 'GENERATING'));

function AssetEpisodeFilter({ episodes, value, onChange }: {
  episodes: number[];
  value: number[];
  onChange: (numbers: number[]) => void;
}) {
  const [open, setOpen] = useState(false);
  const [draft, setDraft] = useState<number[]>([]);
  const [start, setStart] = useState<number | null>(null);
  const [end, setEnd] = useState<number | null>(null);
  const range = episodes.filter(no => start !== null && end !== null && no >= start && no <= end);
  return <Popover trigger="click" placement="bottomRight" open={open} onOpenChange={next => {
    if (next) { setDraft(value); setStart(null); setEnd(null); }
    setOpen(next);
  }} content={<Flex vertical gap={12} style={{ width: 312 }}>
    <Flex align="center" gap={8}>
      <InputNumber aria-label="起始集" placeholder="起始集" min={1} precision={0} value={start} onChange={setStart} />
      至
      <InputNumber aria-label="结束集" placeholder="结束集" min={1} precision={0} value={end} onChange={setEnd} />
      <Button disabled={!range.length} onClick={() => setDraft([...new Set([...draft, ...range])])}>选中区间</Button>
    </Flex>
    <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: 8, maxHeight: 260, overflowY: 'auto' }}>
      {episodes.map(no => <Checkbox key={no} checked={draft.includes(no)}
        onChange={e => setDraft(e.target.checked ? [...draft, no] : draft.filter(n => n !== no))}>第{no}集</Checkbox>)}
    </div>
    <Flex justify="space-between" align="center">
      <Button type="link" onClick={() => { onChange([]); setOpen(false); }}>清空</Button>
      已选 {draft.length} 集
      <Button aria-label="确定分集" type="primary" onClick={() => { onChange(draft); setOpen(false); }}>确定</Button>
    </Flex>
  </Flex>}>
    <Button disabled={!episodes.length} type={value.length ? 'primary' : 'default'}>
      {!value.length ? '全部分集' : value.length === 1 ? `第${value[0]}集` : `已选 ${value.length} 集`}<DownOutlined />
    </Button>
  </Popover>;
}

const hasGeneratingAssetImages = (workspace: AssetSettingsWorkspace) =>
  [...workspace.characters, ...workspace.scenes, ...workspace.props].some(
    (asset) => asset.imagePreview?.generationStatus === 'GENERATING' || hasGeneratingVisualImages(asset.visual),
  );

const GenerationStatusOverlay = ({
  status,
  label,
  count,
  compact = false,
  badge = false,
}: {
  status: string;
  label: string;
  count?: number;
  compact?: boolean;
  badge?: boolean;
}) => {
  if (status === 'COMPLETED') return null;
  const generating = status === 'GENERATING';
  const failed = status === 'FAILED';
  return (
    <span
      role="status"
      aria-label={label}
      className={`${styles.generationOverlay} ${compact ? styles.generationCompact : ''} ${badge ? styles.generationBadge : ''}`}
      data-state={failed ? 'failed' : generating ? 'generating' : 'waiting'}
    >
      {generating ? <Spin size={compact ? 'small' : 'medium'} /> : badge ? <AssetSettingsIcon name="clock" /> : null}
      <span>
        {generationStatusLabel(status)}
        {count ? ` ${count}` : ''}
      </span>
    </span>
  );
};

const getSummary = (type: ElementType, item: AssetRecord) => {
  if (type === 'CHARACTER') {
    const character = item as CharacterAsset;
    return [
      ({ LEAD: '主角', MAIN: '主角', SUPPORTING: '配角', EXTRA: '群演' } as Record<string, string>)[character.roleType] || character.roleType,
      character.gender,
      character.ageRange,
      character.identity,
    ]
      .filter(Boolean)
      .join(' / ');
  }
  if (type === 'SCENE') {
    const scene = item as SceneAsset;
    return [scene.sceneType, scene.atmosphere, scene.visualStyle]
      .filter(Boolean)
      .join(' / ');
  }
  const prop = item as PropAsset;
  return [prop.propType, prop.plotFunction].filter(Boolean).join(' / ');
};

const getDescription = (type: ElementType, item: AssetRecord) => {
  if (type === 'CHARACTER') {
    const character = item as CharacterAsset;
    return character.appearance || character.identity || character.prompt;
  }
  if (type === 'SCENE') {
    const scene = item as SceneAsset;
    return scene.description || scene.visualStyle || scene.prompt;
  }
  const prop = item as PropAsset;
  return prop.appearance || prop.plotFunction || prop.prompt;
};

const isVirtualAvatarVariant = (variant?: VisualVariant | null) => Boolean(
  variant?.virtualAvatar || variant?.virtualAvatarAssetId?.trim(),
);

const assetSections = [
  { type: 'CHARACTER' as const, title: '角色设定' },
  { type: 'SCENE' as const, title: '场景设定' },
  { type: 'PROP' as const, title: '道具设定' },
];

const AssetCard = ({
  item,
  type,
  index,
  onDelete,
  onSave,
  onRename,
  onManageVisual,
  onConfigureVoice,
  selected,
  visualActive,
  readOnly,
  renameDisabled,
  onSelectedChange,
}: {
  item: AssetRecord;
  type: ElementType;
  index: number;
  onDelete: (type: ElementType, id: number) => void;
  onSave: (type: ElementType, item: AssetRecord) => void;
  onRename: (type: ElementType, assetId: number, name: string) => Promise<void>;
  onManageVisual: (type: ElementType, item: AssetRecord) => void;
  onConfigureVoice: (item: CharacterAsset) => void;
  selected: boolean;
  visualActive: boolean;
  readOnly: boolean;
  renameDisabled: boolean;
  onSelectedChange: (selected: boolean) => void;
}) => {
  const [actionMenuOpen, setActionMenuOpen] = useState(false);
  const pendingThumbnailUrl = item.imagePreview?.pendingImageThumbnailUrl;
  const thumbnailUrl = item.mainImageThumbnailUrl || pendingThumbnailUrl;
  const showingPendingImage = !item.mainImageThumbnailUrl && Boolean(pendingThumbnailUrl);
  const bindings = item.visual?.episodeBindings ?? [];
  const variantEpisodes = (item.visual?.variants ?? []).flatMap((variant) => {
    const episodeNos = [
      ...new Set(
        bindings
          .filter(
            (binding) =>
              binding.variantId === variant.id && binding.status === 'ACTIVE',
          )
          .map((binding) => binding.episodeNo),
      ),
    ];
    return episodeNos.length
      ? [
          {
            id: variant.id,
            label: `${variant.name}：第${episodeNos.join('、')}集`,
          },
        ]
      : [];
  });
  const episodeCount = item.visualSummary?.episodeCount ?? new Set(
    bindings
      .filter((binding) => binding.status === 'ACTIVE')
      .map((binding) => binding.episodeId),
  ).size;
  const assetGenerationStatus = item.imagePreview?.generationStatus
    ? { status: item.imagePreview.generationStatus, count: undefined }
    : ['GENERATING', 'FAILED', 'NOT_STARTED']
        .map((status) => ({
          status,
          count: item.visual?.generationSummary?.[status] ?? 0,
        }))
        .find(({ count }) => count > 0);
  const visualLabel = type === 'CHARACTER' ? '变装' : '视觉形象';

  return (
    <article
      className={`${styles.assetCard} ${visualActive ? styles.assetCardActive : ''} ${selected ? styles.assetCardSelected : ''}`}
      onClick={(event) => {
        if (event.target instanceof Element && event.target.closest('button, input, label, a, [role="dialog"]')) return;
        onManageVisual(type, item);
      }}
    >
      <div style={{ display: 'flex', flexDirection: 'column' }}>
        <div
          data-testid={`asset-image-${type}-${item.id}`}
          className={styles.cardVisual}
        >
          <button
            type="button"
            className={styles.imageTrigger}
            aria-label={`查看${item.name}视觉形象`}
            aria-expanded={visualActive}
            onClick={() => onManageVisual(type, item)}
          />
          <StableImage
            src={thumbnailUrl}
            alt={`${item.name}当前视觉形象`}
            fallback={<AssetSettingsPlaceholder type={type} />}
            style={{ background: 'transparent' }}
            imageStyle={{ objectFit: 'contain' }}
          />
          <span className={styles.visualNumber}>{type.slice(0, 3)} / {String(index + 1).padStart(3, '0')}</span>
          <span className={styles.visualType}>{type}</span>
          <div className={styles.cardCheck}>
            <Checkbox aria-label={`选择${assetDisplayName(item)}`} checked={selected}
              disabled={readOnly} onChange={(event) => onSelectedChange(event.target.checked)} />
          </div>
            <div style={{ position: 'absolute', top: 8, right: 8, zIndex: 2 }}>
              <Dropdown
                trigger={['click']}
                placement="bottomRight"
                disabled={readOnly}
                open={actionMenuOpen}
                onOpenChange={setActionMenuOpen}
                popupRender={() => (
                  <Flex vertical gap={4} style={{
                    minWidth: 104,
                    padding: 4,
                    background: 'var(--app-color-bg-elevated)',
                    border: '1px solid var(--app-color-border)',
                    borderRadius: 6,
                    boxShadow: '0 4px 14px rgb(41 43 61 / 12%)',
                  }}>
                    <Button type="text" size="small" icon={<EditOutlined />}
                      aria-label={`保存${item.name}`} disabled={readOnly}
                      onClick={() => { setActionMenuOpen(false); onSave(type, item); }}>
                      保存修改
                    </Button>
                    <Button type="text" size="small" danger icon={<DeleteOutlined />}
                      aria-label={`删除${item.name}`} disabled={readOnly}
                      onClick={() => { setActionMenuOpen(false); onDelete(type, item.id); }}>
                      删除资产
                    </Button>
                  </Flex>
                )}
              >
              <Button
                size="small"
                aria-label={`${item.name}资产操作`}
                disabled={readOnly}
                className={styles.cardMenu}
                icon={<AssetSettingsIcon name="more" />}
              />
              </Dropdown>
            </div>
          {!thumbnailUrl ? (
            <GenerationStatusOverlay badge status={assetGenerationStatus?.status ?? 'NOT_STARTED'}
              count={assetGenerationStatus?.count} label={`${item.name}视觉形象生成状态`} />
          ) : null}
        </div>
        <div className={styles.cardBody}>
          <div className={styles.cardNameRow}>
            <span className={styles.cardName}>
              <AssetNameEditor name={item.name} label={elementLabels[type]} maxLength={100}
                disabled={readOnly || renameDisabled} onSave={(name) => onRename(type, item.id, name)} />
            </span>
            <span className={styles.confirmationBadge} data-confirmed={!showingPendingImage && item.status === 'CONFIRMED'}>
              <AssetSettingsIcon name="check" />{!showingPendingImage && item.status === 'CONFIRMED' ? '已确认' : '待确认'}
            </span>
          </div>
          <div className={styles.cardTags}>
            <span>{visualLabel} {item.visualSummary?.variantCount ?? item.visual?.variantCount ?? 0} 个</span>
            {type === 'CHARACTER' ? [
              (item as CharacterAsset).gender,
              (item as CharacterAsset).ageRange,
            ].filter(Boolean).map((tag) => <span key={tag}>{tag}</span>) : null}
          </div>
          <p className={styles.cardDescription}>
            {assetAppearanceSummary(getDescription(type, item)) || assetAppearanceSummary(getSummary(type, item)) || '暂无设定描述，点击配置视觉形象'}
          </p>
          <div className={styles.cardFooter}>
            {'production' in item && item.production ? <span className={styles.productionSource}>共用来源：{item.production.sourceNames.length} 项原道具</span> : null}
            <span
              title={
                item.visualSummary
                  ? episodeCount > 0 ? `共关联 ${episodeCount} 集` : '尚未关联剧集'
                  : variantEpisodes.length
                  ? variantEpisodes.map((variant) => variant.label).join('\n')
                  : '尚未关联剧集'
              }
              style={{
                color: 'var(--app-color-text-tertiary)',
                fontSize: 11,
                cursor: variantEpisodes.length ? 'help' : 'default',
              }}
            >
              <AssetSettingsIcon name="video" />关联 {episodeCount} 集
            </span>
            {type === 'CHARACTER' ? <Button
              size="small"
              icon={<AudioOutlined />}
              disabled={readOnly}
              onClick={() => onConfigureVoice(item as CharacterAsset)}
              aria-label={`配置${item.name}音色`}
            >配置音色</Button> : <Button
              type="text"
              size="small"
              onClick={() => onManageVisual(type, item)}
              aria-label={`管理${item.name}视觉形象`}
              aria-expanded={visualActive}
              style={{ padding: 0, color: 'var(--app-color-primary)' }}
            >
              视觉形象
            </Button>}
          </div>
        </div>
      </div>
    </article>
  );
};

const ProductionWorkbenchSettings = () => {
  const params = useParams<{ id: string }>();
  const projectId = Number(params.id);
  const { options: gptOptions, control: gptControl, preferredModel, preferredRatio, ready: preferencesReady } = useAssetGptSettings();
  const { footerActionHost, setSettingsActionHost, project } = useOutletContext<ProductionWorkbenchOutletContext>() ?? {};
  const [noticeVisible, setNoticeVisible] = useState(true);
  const [noticeDetailsOpen, setNoticeDetailsOpen] = useState(false);
  const [generationFilter, setGenerationFilter] = useState<AssetGenerationFilter>('ALL');
  const [compactCards, setCompactCards] = useState(false);
  const [assetMoreOpen, setAssetMoreOpen] = useState(false);
  const moreRef = useRef<HTMLDivElement>(null);
  const searchRef = useRef<InputRef>(null);
  useEffect(() => {
    const focusSearch = (event: KeyboardEvent) => {
      if (event.key !== '/' || event.ctrlKey || event.metaKey || event.altKey ||
        (event.target instanceof HTMLElement && event.target.closest('input, textarea, [contenteditable="true"], [role="dialog"]'))) return;
      event.preventDefault();
      searchRef.current?.focus();
    };
    document.addEventListener('keydown', focusSearch);
    return () => document.removeEventListener('keydown', focusSearch);
  }, []);
  useEffect(() => {
    if (!assetMoreOpen) return;
    const dismiss = (event: MouseEvent) => {
      if (!moreRef.current?.contains(event.target as Node)) setAssetMoreOpen(false);
    };
    const dismissWithEscape = (event: KeyboardEvent) => { if (event.key === 'Escape') setAssetMoreOpen(false); };
    document.addEventListener('mousedown', dismiss);
    document.addEventListener('keydown', dismissWithEscape);
    return () => { document.removeEventListener('mousedown', dismiss); document.removeEventListener('keydown', dismissWithEscape); };
  }, [assetMoreOpen]);
  const [detailTab, setDetailTab] = useState<'overview' | 'prompt'>('overview');
  useEffect(() => { setNoticeVisible(true); }, [projectId]);
  const [voiceCharacter, setVoiceCharacter] = useState<CharacterAsset>();
  const [propSimplification, setPropSimplification] = useState<PropSimplificationStatus>();
  const [showSceneProps, setShowSceneProps] = useState(false);
  useEffect(() => { setPropSimplification(undefined); setShowSceneProps(false); }, [projectId]);
  useEffect(() => { setVoiceCharacter(undefined); }, [projectId]);
  const currentProjectId = useRef(projectId);
  currentProjectId.current = projectId;
  const canRename = project?.capabilities?.canEdit === true;
  const { message } = App.useApp();
  const messageRef = useRef(message);
  messageRef.current = message;
  const [workspace, setWorkspace] = useState<AssetSettingsWorkspace>(() =>
    emptyWorkspace(projectId || 0),
  );
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const [loadVersion, setLoadVersion] = useState(0);
  const [activeType, setActiveType] = useState<ElementType>('CHARACTER');
  const [assetKeyword, setAssetKeyword] = useState('');
  const [selectedAssetIds, setSelectedAssetIds] = useState<number[]>([]);
  const [episodeFilter, setEpisodeFilter] = useState<number[]>([]);
  useEffect(() => { setEpisodeFilter([]); }, [projectId]);
  const [batchMode, setBatchMode] = useState<'PRIMARY' | 'ALL'>('PRIMARY');
  const [batchPreflight, setBatchPreflight] =
    useState<AssetImageBatchPreflight>();
  const [batchModelId, setBatchModelId] = useState<number>();
  const [batchAspectRatio, setBatchAspectRatio] = useState('ASSET');
  const [batchImageCount, setBatchImageCount] = useState(1);
  const [batchLoading, setBatchLoading] = useState(false);
  const [batchSubmitting, setBatchSubmitting] = useState(false);
  const [activeImageBatch, setActiveImageBatch] = useState<AssetImageBatch>();
  const batchIdempotencyKeyRef = useRef<string | undefined>(undefined);
  const batchRequestIdRef = useRef(0);
  const batchProjectIdRef = useRef(projectId);
  batchProjectIdRef.current = projectId;
  const [processingAction, setProcessingAction] = useState<string>();
  const [deletionTarget, setDeletionTarget] = useState<{
    projectId: number; type: ElementType; id: number; impact: AssetDeletionImpact;
  }>();
  const deletionBusy = useRef(false);
  useEffect(() => { setDeletionTarget(undefined); }, [projectId]);
  const [normalizationBlocked, setNormalizationBlocked] = useState(false);
  const [normalizationBlockReason, setNormalizationBlockReason] = useState<string>();
  const visualEditBlockReason = normalizationBlocked
    ? normalizationBlockReason || '正在提取或归一资产，可继续浏览；完成后可编辑和生成。'
    : undefined;
  const submittingExtraction = useRef(false);
  const [extractionNotice, setExtractionNotice] = useState('');
  const {
    task: activeExecution,
    busy: extractionBusy,
    follow,
  } = useAssetExtractionTracking(
    projectId,
    async (terminal) => {
      if (terminal.status === 'SUCCEEDED') {
        await reload();
        messageRef.current.success('资产处理任务已完成');
      } else {
        messageRef.current.error(
          terminal.errorMessage || '资产提取任务已结束，未完成生成',
        );
      }
    },
    (error) =>
      messageRef.current.error(
        error instanceof Error
          ? error.message
          : '任务状态读取失败，刷新页面可恢复跟踪',
      ),
  );
  const [reextractionPreflight, setReextractionPreflight] =
    useState<AssetReextractionPreflight>();
  const [reextractionPolicy, setReextractionPolicy] =
    useState<AssetPromptPolicy>('FILL_EMPTY');
  const [visualAsset, setVisualAsset] = useState<{
    type: ElementType;
    item: AssetRecord;
  }>();
  const [visualLoading, setVisualLoading] = useState(false);
  const [visualError, setVisualError] = useState(false);
  const visualRequestIdRef = useRef(0);
  const [selectedVisualVariantId, setSelectedVisualVariantId] =
    useState<number>();
  const [variantDeletion, setVariantDeletion] = useState<{
    variant: VisualVariant;
    type: ElementType;
    assetId: number;
    requestId: number;
  }>();
  const [deletingVariant, setDeletingVariant] = useState(false);
  const deletingVariantRef = useRef(false);
  const [newVariantName, setNewVariantName] = useState('');
  const [addingVariant, setAddingVariant] = useState(false);
  const [hoveredThumbnailId, setHoveredThumbnailId] = useState<number>();
  const thumbnailViewportRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const viewport = thumbnailViewportRef.current;
    const selected = viewport?.querySelector<HTMLButtonElement>('button[aria-pressed="true"]');
    if (!viewport || !selected) return;
    const viewportBounds = viewport.getBoundingClientRect();
    const selectedBounds = selected.getBoundingClientRect();
    if (selectedBounds.left < viewportBounds.left) {
      viewport.scrollLeft += selectedBounds.left - viewportBounds.left;
    } else if (selectedBounds.right > viewportBounds.right) {
      viewport.scrollLeft += selectedBounds.right - viewportBounds.right;
    }
  }, [selectedVisualVariantId, visualAsset?.type, visualAsset?.item.id, visualAsset?.item.visual?.current]);
  const [generationVariantId, setGenerationVariantId] = useState<number>();
  const [generationPrompt, setGenerationPrompt] = useState('');
  const [generationSubmitting, setGenerationSubmitting] = useState(false);
  const [imageModels, setImageModels] = useState<ProjectModelOption[]>([]);
  const [generationModelId, setGenerationModelId] = useState<number>();
  const [generationAspectRatio, setGenerationAspectRatio] = useState('ASSET');
  const [generationNegativePrompt, setGenerationNegativePrompt] = useState<string>();
  const [generationImageCount, setGenerationImageCount] = useState(1);
  const [imageGenerationVersion, setImageGenerationVersion] = useState(0);
  const workspaceRequestId = useRef(0);
  const visualRefreshContext = useRef({ visualAsset, selectedVisualVariantId });
  visualRefreshContext.current = { visualAsset, selectedVisualVariantId };
  const hasGeneratingImages = hasGeneratingAssetImages(workspace) ||
    hasGeneratingVisualImages(visualAsset?.item.visual);

  useEffect(() => {
    if (!projectId || (!hasGeneratingImages && imageGenerationVersion === 0)) return;
    let active = true;
    let timer: number | undefined;
    const poll = async () => {
      const summaryRequestId = workspaceRequestId.current;
      const detailRequestId = visualRequestIdRef.current;
      const { visualAsset: currentVisual, selectedVisualVariantId: selectedId } =
        visualRefreshContext.current;
      try {
        const [summaryResponse, detailResponse] = await Promise.all([
          queryAssetSettingsSummary(projectId),
          currentVisual
            ? queryAssetVisualWorkspace(projectId, currentVisual.type, currentVisual.item.id, {
                current: currentVisual.item.visual?.current || 1,
                pageSize: currentVisual.item.visual?.pageSize || 20,
                selectedVariantId: selectedId,
              })
            : Promise.resolve(undefined),
        ]);
        if (!active) return;
        const nextWorkspace = { ...emptyWorkspace(projectId), ...summaryResponse.data };
        if (summaryRequestId === workspaceRequestId.current) {
          setWorkspace(nextWorkspace);
        }
        const detailIsCurrent = detailRequestId === visualRequestIdRef.current &&
          selectedId === visualRefreshContext.current.selectedVisualVariantId;
        if (currentVisual && detailResponse && detailIsCurrent) {
          setVisualAsset((previous) =>
            previous?.type === currentVisual.type && previous.item.id === currentVisual.item.id
              ? { ...previous, item: { ...previous.item, visual: detailResponse.data } }
              : previous,
          );
        }
        const nextVisual = detailIsCurrent
          ? detailResponse?.data
          : visualRefreshContext.current.visualAsset?.item.visual;
        if (summaryRequestId === workspaceRequestId.current &&
            !hasGeneratingAssetImages(nextWorkspace) && !hasGeneratingVisualImages(nextVisual)) {
          setImageGenerationVersion((version) => version === imageGenerationVersion ? 0 : version);
          return;
        }
      } catch {
        // Keep the current images and retry transient status-read failures.
      }
      if (active) timer = window.setTimeout(poll, 2000);
    };
    timer = window.setTimeout(poll, 2000);
    return () => {
      active = false;
      if (timer !== undefined) window.clearTimeout(timer);
    };
  }, [hasGeneratingImages, imageGenerationVersion, projectId]);

  const reload = async () => {
    const requestId = ++workspaceRequestId.current;
    const workspaceResponse = await queryAssetSettingsSummary(projectId);
    if (requestId === workspaceRequestId.current) {
      setWorkspace({ ...emptyWorkspace(projectId), ...workspaceResponse.data });
    }
    return workspaceResponse.data;
  };

  useEffect(() => {
    if (!projectId) {
      return;
    }
    let active = true;
    const requestId = ++workspaceRequestId.current;
    setLoading(true);
    setLoadFailed(false);
    queryAssetSettingsSummary(projectId)
      .then((response) => {
        if (active && requestId === workspaceRequestId.current) {
          setWorkspace({ ...emptyWorkspace(projectId), ...response.data });
        }
      })
      .catch(() => {
        if (active) {
          setLoadFailed(true);
          messageRef.current.error('设定页加载失败');
        }
      })
      .finally(() => {
        if (active) {
          setLoading(false);
        }
      });
    return () => {
      active = false;
    };
  }, [loadVersion, projectId]);

  useEffect(() => {
    batchRequestIdRef.current += 1;
    visualRequestIdRef.current += 1;
    setVariantDeletion(undefined);
    setImageGenerationVersion(0);
    setVisualAsset(undefined);
    setSelectedVisualVariantId(undefined);
    setSelectedAssetIds([]);
    setAssetKeyword('');
    setGenerationFilter('ALL');
    setBatchPreflight(undefined);
    setActiveImageBatch(undefined);
    setBatchLoading(false);
    setBatchSubmitting(false);
    setBatchModelId(undefined);
    setImageModels([]);
  }, [projectId]);

  useEffect(() => {
    const batchId = activeImageBatch?.id;
    if (
      !batchId ||
      ['SUCCEEDED', 'COMPLETED_WITH_FAILURES', 'FAILED'].includes(
        activeImageBatch.status,
      )
    ) {
      return;
    }
    let active = true;
    let timer: number | undefined;
    const poll = async () => {
      try {
        const response = await queryAssetImageBatch(projectId, batchId);
        if (!active) return;
        const batch = response.data;
        const terminal = [
          'SUCCEEDED',
          'COMPLETED_WITH_FAILURES',
          'FAILED',
        ].includes(batch.status);
        setActiveImageBatch(batch);
        const summaryRequestId = workspaceRequestId.current;
        void queryAssetSettingsSummary(projectId)
          .then((summary) => {
            if (
              summaryRequestId === workspaceRequestId.current &&
              batchProjectIdRef.current === projectId &&
              (active || terminal)
            ) {
              setWorkspace({ ...emptyWorkspace(projectId), ...summary.data });
            }
          })
          .catch(() => {
            // Batch completion remains authoritative when a card refresh fails.
          });
        if (terminal) {
          if (batch.status === 'SUCCEEDED') {
            messageRef.current.success('资产图批次已完成');
          } else if (batch.status === 'COMPLETED_WITH_FAILURES') {
            messageRef.current.warning('资产图批次部分完成');
          } else {
            messageRef.current.error('资产图批次生成失败');
          }
          return;
        }
        timer = window.setTimeout(poll, 2000);
      } catch {
        if (active) timer = window.setTimeout(poll, 2000);
      }
    };
    void poll();
    return () => {
      active = false;
      if (timer !== undefined) window.clearTimeout(timer);
    };
  }, [activeImageBatch?.id, activeImageBatch?.status, projectId]);

  const productionProps = useMemo(() => propProductionView(workspace.props, propSimplification?.production.policies ?? []), [workspace.props, propSimplification?.production.policies]);
  const assetsByType = useMemo(() => {
    const selected = new Set(episodeFilter);
    const filter = <T extends CharacterAsset | SceneAsset | PropAsset>(assets: T[]) =>
      assets.filter(item => !selected.size || item.visualSummary?.episodeNos?.some(no => selected.has(no)))
        .sort((a, b) => (b.visualSummary?.episodeCount ?? 0) - (a.visualSummary?.episodeCount ?? 0));
    return {
      CHARACTER: filter(workspace.characters),
      SCENE: filter(workspace.scenes),
      PROP: filter(productionProps.items),
      scenePropIds: new Set(filter(workspace.props).map(item => item.id)),
    };
  }, [workspace, productionProps.items, episodeFilter]);

  const activeAssets = assetsByType[activeType];
  const assetSearch = assetKeyword.trim().toLocaleLowerCase();
  const matchesAssetName = (name: string) => name.toLocaleLowerCase().includes(assetSearch);
  const visibleAssets = activeAssets.filter((item) =>
    [item.name, assetDisplayName(item),
      ...('aliases' in item ? item.aliases ?? [] : []),
      ...('production' in item ? item.production?.sourceNames ?? [] : [])]
      .some(matchesAssetName) && assetMatchesGeneration(item, generationFilter));
  const visibleSceneProps = productionProps.sceneItems.filter((item) =>
    assetsByType.scenePropIds.has(item.sourceId) && matchesAssetName(item.sourceName));
  const generationFilters: { value: AssetGenerationFilter; label: string }[] = [
    { value: 'ALL', label: '全部' },
    { value: 'NOT_STARTED', label: '待生成' },
    { value: 'COMPLETED', label: '已完成' },
    { value: 'GENERATING', label: '生成中' },
    { value: 'FAILED', label: '失败' },
  ];

  const submitReextraction = async (
    targetType: ScriptElementType,
    promptPolicy: AssetPromptPolicy,
  ) => {
    if (submittingExtraction.current || extractionBusy) return;
    submittingExtraction.current = true;
    setProcessingAction(`extract-${targetType}`);
    try {
      const response = await submitAssetReextraction(projectId, {
        targetType,
        promptPolicy,
      });
      if (!response.data?.id) {
        throw new Error('AI execution identity is missing');
      }
      follow(response.data.id);
      setExtractionNotice('已提交或复用同条件资产提取任务');
    } catch (error) {
      if (isPointEstimateCancelled(error)) return;
      const conflictId = conflictingExecutionId(error);
      if (conflictId) {
        setExtractionNotice(
          '当前剧本已有其他资产提取任务，已转为跟踪该任务；本次未创建新任务',
        );
        follow(conflictId);
      } else
        message.error(
          error instanceof Error ? error.message : '资产重提取失败',
        );
    } finally {
      submittingExtraction.current = false;
      setProcessingAction(undefined);
    }
  };

  const extractAssets = async (targetType: ScriptElementType) => {
    if (submittingExtraction.current || extractionBusy || processingAction)
      return;
    setProcessingAction(`extract-${targetType}`);
    try {
      const response = await queryAssetReextractionPreflight(
        projectId,
        targetType,
      );
      const preflight = response.data;
      if (!preflight) {
        throw new Error('资产影响预检失败');
      }
      setReextractionPolicy('FILL_EMPTY');
      setReextractionPreflight(preflight);
      setProcessingAction(undefined);
    } catch (error) {
      message.error(
        error instanceof Error ? error.message : '资产影响预检失败',
      );
      setProcessingAction(undefined);
    }
  };

  const assetImageBatchValues = (
    mode: 'PRIMARY' | 'ALL',
    modelId = batchModelId,
  ): AssetImageBatchValues => ({
    assetType: activeType,
    assetIds: selectedAssetIds,
    mode,
    modelId,
    aspectRatio: batchAspectRatio,
    gptOptions,
    imageCount: batchImageCount,
  });

  const openAssetImageBatch = async (mode: 'PRIMARY' | 'ALL') => {
    if (!preferencesReady) {
      message.warning('个人生图参数尚未加载，请稍后重试');
      return;
    }
    if (normalizationBlocked || !selectedAssetIds.length) return;
    const requestId = ++batchRequestIdRef.current;
    const requestProjectId = projectId;
    setBatchLoading(true);
    setBatchMode(mode);
    setBatchAspectRatio(preferredRatio);
    setBatchImageCount(1);
    try {
      const [modelsResponse, configResponse] = await Promise.all([
        queryProjectAiModels(projectId),
        queryProjectAiConfig(projectId),
      ]);
      const modelId = preferredModel ?? (configResponse.data.imageModelId || undefined);
      if (preferredModel && !modelsResponse.data.imageModels.some((item) => item.id === preferredModel)) {
        throw new Error('生图模型不可用，请在生图参数中重新选择');
      }
      const response = await queryAssetImageBatchPreflight(projectId, {
        assetType: activeType,
        assetIds: selectedAssetIds,
        mode,
        modelId,
        aspectRatio: preferredRatio,
        gptOptions,
        imageCount: 1,
      });
      if (
        batchRequestIdRef.current !== requestId ||
        batchProjectIdRef.current !== requestProjectId
      ) {
        return;
      }
      setImageModels(modelsResponse.data.imageModels || []);
      setBatchModelId(modelId);
      setBatchPreflight(response.data);
      batchIdempotencyKeyRef.current = crypto.randomUUID();
    } catch (error) {
      if (
        batchRequestIdRef.current === requestId &&
        batchProjectIdRef.current === requestProjectId
      ) {
        message.error(
          error instanceof Error ? error.message : '资产图批量预检失败',
        );
      }
    } finally {
      if (
        batchRequestIdRef.current === requestId &&
        batchProjectIdRef.current === requestProjectId
      ) {
        setBatchLoading(false);
      }
    }
  };

  const submitAssetImageBatch = async () => {
    if (!batchPreflight || !selectedAssetIds.length) return;
    const requestId = batchRequestIdRef.current;
    const requestProjectId = projectId;
    setBatchSubmitting(true);
    try {
      const response = await createAssetImageBatch(
        projectId,
        assetImageBatchValues(batchMode),
        batchIdempotencyKeyRef.current || crypto.randomUUID(),
      );
      if (
        batchRequestIdRef.current !== requestId ||
        batchProjectIdRef.current !== requestProjectId
      ) {
        return;
      }
      setActiveImageBatch(response.data);
      setBatchPreflight(undefined);
      setSelectedAssetIds([]);
      message.success('资产图批次已提交');
    } catch (error) {
      if (isPointEstimateCancelled(error)) return;
      if (
        batchRequestIdRef.current === requestId &&
        batchProjectIdRef.current === requestProjectId
      ) {
        message.error(
          error instanceof Error ? error.message : '资产图批次提交失败',
        );
      }
    } finally {
      if (
        batchRequestIdRef.current === requestId &&
        batchProjectIdRef.current === requestProjectId
      ) {
        setBatchSubmitting(false);
      }
    }
  };

  const retryFailedAssetImages = async () => {
    if (!activeImageBatch?.failed) return;
    setBatchSubmitting(true);
    try {
      const response = await retryAssetImageBatch(projectId, activeImageBatch.id);
      setActiveImageBatch(response.data);
      message.success('失败资产图已重新提交');
    } catch (error) {
      if (!isPointEstimateCancelled(error))
        message.error(error instanceof Error ? error.message : '失败资产图重试失败');
    } finally {
      setBatchSubmitting(false);
    }
  };

  const addVariant = async () => {
    if (normalizationBlocked || !visualAsset || !newVariantName.trim()) return;
    const requestId = visualRequestIdRef.current;
    try {
      await createVisualVariant(
        projectId,
        visualAsset.type,
        visualAsset.item.id,
        {
          name: newVariantName.trim(),
          sourceType: 'MANUAL',
          generationStatus: 'NOT_STARTED',
        },
      );
      if (visualRequestIdRef.current === requestId) {
        setNewVariantName('');
        setAddingVariant(false);
      }
      await mutateVariant(async () => undefined, '视觉形象已新增', requestId);
    } catch {
      message.error('新增视觉形象失败');
    }
  };

  const scrollVisualThumbnails = (event: ReactWheelEvent<HTMLDivElement>) => {
    const viewport = thumbnailViewportRef.current;
    if (!viewport || !event.deltaY) return;
    const maxScrollLeft = viewport.scrollWidth - viewport.clientWidth;
    const nextScrollLeft = Math.max(
      0,
      Math.min(maxScrollLeft, viewport.scrollLeft + event.deltaY),
    );
    if (nextScrollLeft === viewport.scrollLeft) return;
    event.preventDefault();
    viewport.scrollLeft = nextScrollLeft;
  };

  const mutateVariant = async (
    action: () => Promise<unknown>,
    successText: string,
    requestId = visualRequestIdRef.current,
  ) => {
    if (normalizationBlocked) return;
    try {
      await action();
      const [summaryResponse, detailResponse] = await Promise.all([
        queryAssetSettingsSummary(projectId),
        visualAsset
          ? queryAssetVisualWorkspace(
              projectId,
              visualAsset.type,
              visualAsset.item.id,
              {
                current: visualAsset.item.visual?.current || 1,
                pageSize: visualAsset.item.visual?.pageSize || 20,
                selectedVariantId: selectedVisualVariantId,
              },
            )
          : Promise.resolve(undefined),
      ]);
      const next = summaryResponse.data;
      setWorkspace({ ...emptyWorkspace(projectId), ...next });
      if (visualAsset) {
        const list =
          visualAsset.type === 'CHARACTER'
            ? next.characters
            : visualAsset.type === 'SCENE'
              ? next.scenes
              : next.props;
        const item = list.find((asset) => asset.id === visualAsset.item.id);
        if (item && visualRequestIdRef.current === requestId) {
          setVisualAsset({
            type: visualAsset.type,
            item: { ...item, visual: detailResponse?.data },
          });
        }
      }
      message.success(successText);
    } catch {
      message.error('视觉形象操作失败');
    }
  };

  const renameAsset = async (type: ElementType, assetId: number, name: string) => {
    if (!canRename || normalizationBlocked) throw new Error('当前不可修改名称');
    await renameScriptElement(projectId, type, assetId, name);
    if (batchProjectIdRef.current !== projectId) return;
    workspaceRequestId.current += 1;
    const key = type === 'CHARACTER' ? 'characters' : type === 'SCENE' ? 'scenes' : 'props';
    setWorkspace((previous) => ({ ...previous,
      [key]: previous[key].map((item) => item.id === assetId ? { ...item, name } : item),
    }));
    setVisualAsset((previous) => previous?.type === type && previous.item.id === assetId
      ? { ...previous, item: { ...previous.item, name } } : previous);
    message.success('名称已更新');
  };

  const renameVariant = async (type: ElementType, assetId: number, variantId: number, name: string) => {
    if (!canRename || normalizationBlocked) throw new Error('当前不可修改名称');
    await renameVisualVariant(projectId, variantId, name);
    if (batchProjectIdRef.current !== projectId) return;
    workspaceRequestId.current += 1;
    const current = visualRefreshContext.current.visualAsset;
    if (current?.type === type && current.item.id === assetId) {
      visualRequestIdRef.current += 1;
      setVisualLoading(false);
    }
    const updateVisual = (visual?: AssetVisualWorkspace): AssetVisualWorkspace | undefined => visual && ({
      ...visual,
      variants: visual.variants.map((variant) => variant.id === variantId ? { ...variant, name } : variant),
      selectedVariant: visual.selectedVariant?.id === variantId ? { ...visual.selectedVariant, name } : visual.selectedVariant,
      primaryVariant: visual.primaryVariant?.id === variantId ? { ...visual.primaryVariant, name } : visual.primaryVariant,
    });
    const key = type === 'CHARACTER' ? 'characters' : type === 'SCENE' ? 'scenes' : 'props';
    setWorkspace((previous) => ({ ...previous,
      [key]: previous[key].map((item) => item.id === assetId ? { ...item, visual: updateVisual(item.visual) } : item),
    }));
    setVisualAsset((previous) => previous?.type === type && previous.item.id === assetId
      ? { ...previous, item: { ...previous.item, visual: updateVisual(previous.item.visual) } } : previous);
    message.success('名称已更新');
  };

  const confirmVariantDeletion = async () => {
    if (!variantDeletion || deletingVariantRef.current) return;
    deletingVariantRef.current = true;
    setDeletingVariant(true);
    const target = variantDeletion;
    try {
      await deleteVisualVariant(projectId, target.variant.id);
    } catch (error) {
      const failure = error as { info?: { errorMessage?: string }; response?: { data?: { errorMessage?: string } } };
      message.error(failure.info?.errorMessage || failure.response?.data?.errorMessage || '删除视觉形象失败，请重试。');
      deletingVariantRef.current = false;
      setDeletingVariant(false);
      return;
    }
    if (batchProjectIdRef.current !== projectId) {
      deletingVariantRef.current = false;
      setDeletingVariant(false);
      return;
    }
    setVariantDeletion(undefined);
    const requestId = target.requestId === visualRequestIdRef.current
      ? ++visualRequestIdRef.current : undefined;
    if (requestId !== undefined) {
      setSelectedVisualVariantId(undefined);
      visualRefreshContext.current = { ...visualRefreshContext.current, selectedVisualVariantId: undefined };
      setGenerationVariantId(undefined);
      setVisualAsset((previous) => {
        if (!previous || previous.type !== target.type || previous.item.id !== target.assetId || !previous.item.visual) return previous;
        const visual = previous.item.visual;
        return { ...previous, item: { ...previous.item, visual: {
          ...visual,
          variants: visual.variants.filter((variant) => variant.id !== target.variant.id),
          selectedVariant: visual.selectedVariant?.id === target.variant.id ? undefined : visual.selectedVariant,
          primaryVariant: visual.primaryVariant?.id === target.variant.id ? undefined : visual.primaryVariant,
        } } };
      });
    }
    try {
      const [summary, detail] = await Promise.all([
        queryAssetSettingsSummary(projectId),
        requestId !== undefined
          ? queryAssetVisualWorkspace(projectId, target.type, target.assetId, { current: 1, pageSize: 20, selectedVariantId: undefined })
          : Promise.resolve(undefined),
      ]);
      if (batchProjectIdRef.current !== projectId) return;
      setWorkspace({ ...emptyWorkspace(projectId), ...summary.data });
      if (requestId !== undefined && visualRequestIdRef.current === requestId && detail) {
        setVisualAsset((previous) => previous?.type === target.type && previous.item.id === target.assetId
          ? { ...previous, item: { ...previous.item, visual: detail.data } } : previous);
        setSelectedVisualVariantId(detail.data.selectedVariant?.id ?? detail.data.primaryVariant?.id ?? detail.data.variants[0]?.id);
      }
      message.success('视觉形象已删除');
    } catch {
      message.error('形态已删除，页面刷新失败，请刷新页面。');
    } finally {
      deletingVariantRef.current = false;
      setDeletingVariant(false);
    }
  };

  const openVariantGenerator = async (variant: VisualVariant) => {
    if (!preferencesReady) {
      message.warning('个人生图参数尚未加载，请稍后重试');
      return;
    }
    if (normalizationBlocked || !visualAsset || variant.generationStatus === 'GENERATING') return;
    setGenerationVariantId(variant.id);
    setGenerationPrompt(variant.prompt || '');
    setGenerationAspectRatio(preferredRatio);
    setGenerationModelId(preferredModel);
    setGenerationNegativePrompt(variant.generationSpec?.negativePrompt || undefined);
    setGenerationImageCount(1);
    try {
      const [modelsResponse, configResponse] = await Promise.all([
        queryProjectAiModels(projectId),
        queryProjectAiConfig(projectId),
      ]);
      setImageModels(modelsResponse.data.imageModels || []);
      if (preferredModel && !modelsResponse.data.imageModels.some((item) => item.id === preferredModel)) {
        setGenerationVariantId(undefined);
        message.error('生图模型不可用，请在生图参数中重新选择');
        return;
      }
      setGenerationModelId(preferredModel ?? (configResponse.data.imageModelId || undefined));
    } catch {
      setImageModels([]);
      setGenerationModelId(preferredModel);
    }
  };

  const applySavedCharacterPrompt = (saved: VisualVariant) => {
    // Asset IDs overlap across categories; only patch the saved variant's category.
    const patchCharacter = <T extends AssetRecord>(item: T): T => {
      if (item.id !== saved.assetId) return item;
      const patchVariant = (variant: VisualVariant | null | undefined) =>
        variant?.id === saved.id ? { ...variant, prompt: saved.prompt } : variant;
      return {
        ...item,
        ...(saved.primary ? { prompt: saved.prompt || '' } : {}),
        visual: item.visual ? {
          ...item.visual,
          primaryVariant: patchVariant(item.visual.primaryVariant),
          selectedVariant: patchVariant(item.visual.selectedVariant),
          variants: item.visual.variants.map((variant) => patchVariant(variant) as VisualVariant),
        } : item.visual,
      };
    };
    setWorkspace((current) => current.projectId === projectId ? {
      ...current,
      characters: saved.assetType === 'CHARACTER' ? current.characters.map(patchCharacter) : current.characters,
      scenes: saved.assetType === 'SCENE' ? current.scenes.map(patchCharacter) : current.scenes,
      props: saved.assetType === 'PROP' ? current.props.map(patchCharacter) : current.props,
    } : current);
    setVisualAsset((current) => current?.type === saved.assetType ? {
      ...current, item: patchCharacter(current.item),
    } : current);
  };

  const closeVisualGallery = () => {
    visualRequestIdRef.current += 1;
    setVisualLoading(false);
    setGenerationVariantId(undefined);
    setVisualAsset(undefined);
  };

  const openVisualGallery = async (type: ElementType, item: AssetRecord, selectedVariantId?: number) => {
    const requestId = visualRequestIdRef.current + 1;
    visualRequestIdRef.current = requestId;
    setVisualAsset({ type, item });
    setDetailTab('overview');
    setGenerationVariantId(undefined);
    setAddingVariant(false);
    setNewVariantName('');
    setHoveredThumbnailId(undefined);
    if (thumbnailViewportRef.current) thumbnailViewportRef.current.scrollLeft = 0;
    setSelectedVisualVariantId(undefined);
    setVisualLoading(true);
    setVisualError(false);
    try {
      const response = await queryAssetVisualWorkspace(
        projectId,
        type,
        item.id,
        { current: 1, pageSize: 20, selectedVariantId },
      );
      if (visualRequestIdRef.current !== requestId) return;
      setVisualAsset((current) =>
        current?.type === type && current.item.id === item.id
          ? { ...current, item: { ...current.item, visual: response.data } }
          : current,
      );
      setSelectedVisualVariantId(
        response.data.selectedVariant?.id
          ?? response.data.primaryVariant?.id
          ?? response.data.variants[0]?.id,
      );
    } catch {
      if (visualRequestIdRef.current === requestId) {
        setVisualError(true);
        messageRef.current.error('视觉形象加载失败');
      }
    } finally {
      if (visualRequestIdRef.current === requestId) {
        setVisualLoading(false);
      }
    }
  };

  const loadVisualPage = async (current: number, pageSize: number) => {
    if (!visualAsset) return;
    const requestId = ++visualRequestIdRef.current;
    setVisualLoading(true);
    try {
      const response = await queryAssetVisualWorkspace(
        projectId,
        visualAsset.type,
        visualAsset.item.id,
        { current, pageSize, selectedVariantId: selectedVisualVariantId },
      );
      if (visualRequestIdRef.current !== requestId) return;
      setVisualAsset((previous) => previous ? {
        ...previous,
        item: { ...previous.item, visual: response.data },
      } : previous);
    } catch {
      if (visualRequestIdRef.current === requestId) messageRef.current.error('视觉形象分页加载失败');
    } finally {
      if (visualRequestIdRef.current === requestId) setVisualLoading(false);
    }
  };

  const submitVariantGeneration = async (references: AssetVariantGenerationReferences) => {
    if (normalizationBlocked || generationSubmitting || !visualAsset || !generationVariantId) return;
    const visual = visualAsset.item.visual;
    const variant = [...(visual?.variants || []), visual?.selectedVariant, visual?.primaryVariant].find(
      (item) => item?.id === generationVariantId,
    );
    if (!variant || variant.generationStatus === 'GENERATING') return;
    const prompt = generationPrompt;
    if (!prompt.trim()) {
      message.error(
        variant.primary
          ? '请先完成资产主体提示词后再生成图片。'
          : '请先完成视觉形象提示词后再生成图片。',
      );
      return;
    }
    const requestId = visualRequestIdRef.current;
    setGenerationSubmitting(true);
    try {
      if (prompt !== (variant.prompt || '')) {
        await updateVisualVariant(projectId, variant.id, {
          ...variant,
          prompt,
        });
      }
      await createAiImageTask(projectId, {
        taskType: visualAsset.type,
        targetType: 'VISUAL_VARIANT',
        targetId: variant.id,
        modelId: generationModelId,
        prompt,
        ...references,
        negativePrompt: generationNegativePrompt,
        aspectRatio: generationAspectRatio,
        gptOptions,
        imageCount: generationImageCount,
      });
      setImageGenerationVersion((version) => version + 1);
      await mutateVariant(async () => undefined, '已提交生成', requestId);
    } catch (error) {
      if (isPointEstimateCancelled(error)) return;
      message.error(error instanceof Error ? error.message : '提交生成失败');
    } finally {
      setGenerationSubmitting(false);
    }
  };

  const previewAssetDeletion = async (type: ElementType, id: number) => {
    if (deletionBusy.current || normalizationBlocked) return;
    deletionBusy.current = true;
    setProcessingAction(`delete-preview-${type}-${id}`);
    try {
      const response = await queryAssetDeletionImpact(projectId, type, id);
      if (batchProjectIdRef.current !== projectId) return;
      if (!response.data) throw new Error('无法获取删除影响，请重试');
      setDeletionTarget({ projectId, type, id, impact: response.data });
    } catch (error) {
      message.error(error instanceof Error ? error.message : '无法获取删除影响，请重试');
    } finally {
      deletionBusy.current = false;
      setProcessingAction(undefined);
    }
  };

  const deleteAsset = async () => {
    if (!deletionTarget || deletionBusy.current || normalizationBlocked || deletionTarget.projectId !== projectId) return;
    const { type, id } = deletionTarget;
    deletionBusy.current = true;
    setProcessingAction(`delete-${type}-${id}`);
    try {
      await deleteScriptElement(projectId, type, id);
      setDeletionTarget(undefined);
      if (batchProjectIdRef.current !== projectId) return;
      if (activeType === type) setSelectedAssetIds((ids) => ids.filter((value) => value !== id));
      const currentVisual = visualRefreshContext.current.visualAsset;
      if (currentVisual?.type === type && currentVisual.item.id === id) closeVisualGallery();
      message.success('资产已删除，分镜文字已保留');
      try {
        await reload();
      } catch {
        setLoadFailed(true);
        message.error('删除已完成，但设定刷新失败，请重试加载');
      }
    } catch (error) {
      message.error(error instanceof Error ? error.message : '删除未完成，请重试');
    } finally {
      deletionBusy.current = false;
      setProcessingAction(undefined);
    }
  };

  const saveAsset = async (type: ElementType, item: AssetRecord) => {
    setProcessingAction(`save-${type}-${item.id}`);
    try {
      await updateScriptElement(projectId, type, item.id, {
        ...item,
        status: 'DRAFT',
      });
      try {
        await reload();
      } catch {
        setLoadFailed(true);
        message.error('操作已完成，但设定刷新失败，请重试加载');
        return;
      }
      message.success('设定已保存');
    } catch {
      message.error('保存设定失败');
    } finally {
      setProcessingAction(undefined);
    }
  };

  if (!projectId) {
    return null;
  }

  const batchGenerationAction = (
    <span className={styles.floatingGenerate}>
      <Dropdown
        trigger={['click']}
        disabled={normalizationBlocked || !selectedAssetIds.length || batchLoading}
        menu={{
          items: [
            { key: 'PRIMARY', label: `生成所选${elementLabels[activeType]}主图` },
            { key: 'ALL', label: `生成所选${elementLabels[activeType]}全部形态图` },
          ],
          onClick: ({ key }) => void openAssetImageBatch(key === 'ALL' ? 'ALL' : 'PRIMARY'),
        }}
      >
        <Button type="primary" aria-label={`${elementLabels[activeType]}图生成`}
          disabled={normalizationBlocked || !selectedAssetIds.length || batchLoading} loading={batchLoading}>
          <AssetSettingsIcon name="spark" />
          生成{elementLabels[activeType]}图{selectedAssetIds.length ? ` (${selectedAssetIds.length})` : ''}
        </Button>
      </Dropdown>
    </span>
  );

  const notice = noticeVisible ? (
    <section
      aria-label="资产设定提示"
      className={styles.notice}
    >
      <span className={styles.noticeDot} aria-hidden="true">i</span>
      <span>请先完成独立制作资产的参考图。<span className={styles.noticeExtra}>点击卡片管理视觉形象，关键状态可分别保留参考图。</span></span>
      <Button type="link" size="small" onClick={() => setNoticeDetailsOpen(true)}>查看说明</Button>
      <Button
        type="text"
        aria-label="关闭资产设定提示"
        icon={<CloseOutlined />}
        onClick={() => setNoticeVisible(false)}
        style={{ position: 'absolute', right: 8, top: '50%', transform: 'translateY(-50%)', width: 32, height: 32, padding: 0, color: 'inherit' }}
      />
    </section>
  ) : null;

  if (loading) {
    return (
      <div className={styles.settings}>
        <div className={styles.settingsContent}>
          {notice}
          <section aria-label="资产设定加载中" style={{ paddingTop: 20 }}>
            <Skeleton active paragraph={{ rows: 2 }} />
            <Skeleton
              active
              paragraph={{ rows: 3 }}
              style={{ marginTop: 24 }}
            />
          </section>
        </div>
      </div>
    );
  }

  if (loadFailed) {
    return (
      <div className={styles.settings}>
        <div className={styles.settingsContent}>
          {notice}
          <Empty description="设定页加载失败">
            <Button onClick={() => setLoadVersion((version) => version + 1)}>
              重试
            </Button>
          </Empty>
        </div>
      </div>
    );
  }

  return (
    <div
      className={`${styles.settings} ${visualAsset ? styles.settingsOpen : ''}`}
    >
      <div className={styles.settingsContent}>
        <Modal
          open={Boolean(deletionTarget)}
          title={`删除${deletionTarget?.impact.assetName || '资产'}`}
          okText="删除并保留文字"
          cancelText="取消"
          okButtonProps={{ danger: true, disabled: normalizationBlocked }}
          confirmLoading={processingAction?.startsWith('delete-') && !processingAction.startsWith('delete-preview-')}
          cancelButtonProps={{ disabled: Boolean(processingAction) }}
          closable={!processingAction}
          mask={{ closable: false }}
          onCancel={() => { if (!deletionBusy.current) setDeletionTarget(undefined); }}
          onOk={() => { void deleteAsset(); }}
        >
          <p>{deletionTarget?.impact.affectedStoryboardCount
            ? `该资产被 ${deletionTarget.impact.affectedStoryboardCount} 个分镜引用。删除后，相关素材关联将解除，提示词引用转为普通文字，不再使用其参考图。`
            : '该资产目前没有分镜引用，确定删除吗？'}</p>
          <p>分镜文字描述和已有图片、视频将保留。</p>
        </Modal>
        <Modal open={noticeDetailsOpen} title="资产设定说明" footer={null} onCancel={() => setNoticeDetailsOpen(false)}>
          <p>请确保需要独立制作的角色、场景及道具已生成。点击图片可配置视觉形象，关键状态请分别保留参考图；随场景呈现的物品需确认或更新对应场景图。</p>
          <p>“已确认”表示资产设定已确认，图片生成进度请查看独立的生成状态。</p>
        </Modal>
        {notice}
        {activeExecution ? (
          <div
            style={{
              background: 'var(--app-color-primary-bg)',
              border: '1px solid var(--app-color-border-secondary)',
              borderRadius: 8,
              padding: '12px 16px',
              marginBottom: 16,
            }}
          >
            <AiExecutionStatus task={activeExecution} />
            <div>{extractionNotice}</div>
            <button
              type="button"
              disabled={extractionBusy}
              onClick={() => activeExecution.id && follow(activeExecution.id)}
            >
              查看任务 #{activeExecution.id}
            </button>
          </div>
        ) : null}
        <AssetNormalizationPanel projectId={projectId} actionHost={footerActionHost} onTrack={follow} onBlocked={(blocked, reason) => {
          setNormalizationBlocked(blocked);
          setNormalizationBlockReason(reason);
        }} onRefresh={reload} />
        <fieldset disabled={normalizationBlocked} style={{ border: 0, padding: 0, margin: 0, minWidth: 0 }}>


        <Modal
          title="确认删除此形态？"
          open={Boolean(variantDeletion)}
          okText="确认删除"
          cancelText="取消"
          okButtonProps={{ danger: true }}
          cancelButtonProps={{ disabled: deletingVariant }}
          confirmLoading={deletingVariant}
          closable={!deletingVariant}
          keyboard={!deletingVariant}
          mask={{ closable: !deletingVariant }}
          onCancel={() => { if (!deletingVariantRef.current) setVariantDeletion(undefined); }}
          onOk={() => void confirmVariantDeletion()}
        >
          <p>即将删除「{variantDeletion?.variant.name}」。</p>
          <p>{variantDeletion?.type === 'CHARACTER' && !variantDeletion.variant.primary
            ? '删除后，引用此形态的分镜将自动改用该人物的默认形象。'
            : '删除后无法恢复，请确认关联分镜的形象引用。'}</p>
        </Modal>
        <PointEstimateModal operations={reextractionPreflight ? [{ url: `/api/projects/${projectId}/asset-reextraction`, data: { targetType: reextractionPreflight.targetType, promptPolicy: reextractionPolicy } }] : undefined}
          title={`确认重新提取${reextractionPreflight ? scopeLabels[reextractionPreflight.targetType] : ''}`}
          open={Boolean(reextractionPreflight)}
          okText="确认提交"
          cancelText="取消"
          confirmLoading={Boolean(
            reextractionPreflight &&
              processingAction ===
                `extract-${reextractionPreflight.targetType}`,
          )}
          onCancel={() => setReextractionPreflight(undefined)}
          onOk={() => {
            if (!reextractionPreflight) return;
            const targetType = reextractionPreflight.targetType;
            setReextractionPreflight(undefined);
            void submitReextraction(targetType, reextractionPolicy);
          }}
        >
          {reextractionPreflight ? (
            <Flex vertical gap={16}>
              <Typography.Text>
                当前范围已有 {reextractionPreflight.existingAssets} 个资产、
                {reextractionPreflight.existingVariants} 个视觉形态，
                {reextractionPreflight.existingPrompts} 条非空提示词。
              </Typography.Text>
              <Radio.Group
                value={reextractionPolicy}
                onChange={(event) => setReextractionPolicy(event.target.value)}
                options={[
                  { value: 'FILL_EMPTY', label: '仅补全空提示词' },
                  { value: 'REGENERATE_ALL', label: '重新生成当前范围提示词' },
                ]}
              />
              {reextractionPolicy === 'REGENERATE_ALL' ? (
                <Typography.Text type="warning">
                  将替换当前范围内 {reextractionPreflight.existingPrompts}{' '}
                  条已有提示词。
                </Typography.Text>
              ) : null}
            </Flex>
          ) : null}
        </PointEstimateModal>

        <PointEstimateModal operations={batchPreflight && selectedAssetIds.length ? [{ url: `/api/projects/${projectId}/asset-image-batches`, data: assetImageBatchValues(batchMode) }] : undefined}
          title={`批量生成${batchPreflight ? elementLabels[batchPreflight.assetType] : elementLabels[activeType]}图`}
          open={Boolean(batchPreflight)}
          okText="确认提交"
          cancelText="取消"
          confirmLoading={batchSubmitting}
          okButtonProps={{
            disabled: !batchPreflight || batchPreflight.plannedTasks === 0,
          }}
          onCancel={() => setBatchPreflight(undefined)}
          onOk={() => void submitAssetImageBatch()}
        >
          {batchPreflight ? (
            <Flex vertical gap={14}>
              <Typography.Text>
                已选择 {batchPreflight.selectedAssets} 个{elementLabels[batchPreflight.assetType]}，计划生成{' '}
                {batchPreflight.plannedTasks} 个形态，共{' '}
                {batchPreflight.plannedTasks * batchImageCount} 张图片
              </Typography.Text>
              <Typography.Text type="secondary">
                依赖主图 {batchPreflight.waitingDependencies} 个，跳过已完成{' '}
                {batchPreflight.skippedCompleted} 个、生成中{' '}
                {batchPreflight.skippedGenerating} 个、缺少提示词{' '}
                {batchPreflight.skippedMissingPrompt} 个、其它不可生成{' '}
                {batchPreflight.skippedOther} 个
              </Typography.Text>
              <Flex gap={12} wrap>
                <label>
                  图片模型
                  <select
                    aria-label="批量图片模型"
                    value={batchModelId ?? ''}
                    onChange={(event) =>
                      setBatchModelId(
                        event.target.value
                          ? Number(event.target.value)
                          : undefined,
                      )
                    }
                  >
                    <option value="">项目默认模型</option>
                    {imageModels.map((model) => (
                      <option key={model.id} value={model.id}>
                        {model.name}
                      </option>
                    ))}
                  </select>
                </label>
                <label>
                  图片比例
                  <select
                    aria-label="批量图片比例"
                    value={batchAspectRatio}
                    onChange={(event) =>
                      setBatchAspectRatio(event.target.value)
                    }
                  >
                    <option value="1:1">1:1</option>
                    <option value="3:4">3:4</option>
                    <option value="4:3">4:3</option>
                    <option value="9:16">9:16</option>
                    <option value="ASSET">按资产方案</option>
                    <option value="16:9">16:9</option>
                  </select>
                </label>
                <label>
                  每个形态
                  <select
                    aria-label="批量图片数量"
                    value={batchImageCount}
                    onChange={(event) =>
                      setBatchImageCount(Number(event.target.value))
                    }
                  >
                    <option value={1}>1 张</option>
                    <option value={2}>2 张</option>
                    <option value={4}>4 张</option>
                  </select>
                </label>
              </Flex>
            </Flex>
          ) : null}
        </PointEstimateModal>

        {activeImageBatch ? (
          <div role="status" aria-label="资产图批次状态">
            资产图批次 #{activeImageBatch.id}：{activeImageBatch.status}，成功{' '}
            {activeImageBatch.succeeded}，失败 {activeImageBatch.failed}，等待{' '}
            {activeImageBatch.pending + activeImageBatch.running}
            {activeImageBatch.items.filter((item) => item.status === 'FAILED').map((item) => (
              <div key={item.id} role="alert" style={{ overflowWrap: 'anywhere' }}>
                {item.variantName}：{item.errorMessage || '生成失败，请重试'}
              </div>
            ))}
            {activeImageBatch.failed > 0 &&
              ['FAILED', 'COMPLETED_WITH_FAILURES'].includes(activeImageBatch.status) ? (
                <PointEstimateButton operations={[{ url: `/api/projects/${projectId}/asset-image-batches/${activeImageBatch.id}/retry-failed` }]}
                  size="small"
                  loading={batchSubmitting}
                  onClick={() => void retryFailedAssetImages()}
                >
                  重试失败资产图
                </PointEstimateButton>
              ) : null}
          </div>
        ) : null}
        </fieldset>
        <div className={`${styles.workspace} ${visualAsset ? styles.workspaceOpen : ''}`}>
        <div className={styles.assetColumn}>
        <section aria-label="资产列表" className={styles.assetList}>
        <div className={styles.toolbarRow}>
          <div
            role="tablist"
            aria-label="资产分类"
            className={styles.categoryTabs}
          >
            {assetSections.map((section) => {
              const count = assetsByType[section.type].length;
              const active = activeType === section.type;
              return (
                <button
                  key={section.type}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  onClick={() => {
                    setActiveType(section.type);
                    setGenerationFilter('ALL');
                    setAssetKeyword('');
                    setSelectedAssetIds([]);
                    closeVisualGallery();
                  }}
                  className={styles.categoryTab}
                >
                  <AssetSettingsIcon name={section.type === 'CHARACTER' ? 'user' : section.type === 'SCENE' ? 'scene' : 'cube'} />
                  {elementLabels[section.type]}
                  <span>
                    {count}
                  </span>
                </button>
              );
            })}
          </div>
          <div className={styles.libraryTools}>
          <AssetEpisodeFilter key={projectId} episodes={workspace.episodeNos ?? []} value={episodeFilter}
            onChange={numbers => { setEpisodeFilter(numbers); setSelectedAssetIds([]); closeVisualGallery(); }} />
          <Input
            ref={searchRef}
            className={styles.assetSearch}
            aria-label="搜索资产"
            placeholder={activeType === 'CHARACTER' ? '搜索角色名称或别名' : `搜索${elementLabels[activeType]}名称`}
            prefix={<SearchOutlined />}
            suffix={<kbd className={styles.searchHint}>/</kbd>}
            allowClear
            value={assetKeyword}
            onChange={(event) => {
              setAssetKeyword(event.target.value);
              setSelectedAssetIds([]);
            }}
          />
          <div className={styles.addAsset}>
            <ManualAssetCreate
              key={projectId}
              projectId={projectId}
              type={activeType}
              characters={workspace.characters}
              blocked={normalizationBlocked}
              onCreated={async (created, configure) => {
                if (currentProjectId.current !== projectId) return;
                setAssetKeyword('');
                setSelectedAssetIds([]);
                try {
                  const next = await reload();
                  if (currentProjectId.current !== projectId) return;
                  if (configure) {
                    const assets = created.assetType === 'CHARACTER' ? next.characters
                      : created.assetType === 'SCENE' ? next.scenes : next.props;
                    const item = assets.find((asset) => asset.id === created.assetId);
                    if (item) await openVisualGallery(created.assetType, item);
                    else message.warning('资产已保存，请刷新列表后配置形象');
                  }
                } catch {
                  if (currentProjectId.current !== projectId) return;
                  message.warning('资产已保存，列表刷新失败，正在重新加载');
                  setLoadVersion((value) => value + 1);
                }
              }}
            />
          </div>
          <div ref={moreRef} className={styles.moreWrap}>
            <Button aria-label="更多资产操作" aria-expanded={assetMoreOpen} aria-controls="asset-more-menu"
              className={styles.moreButton} icon={<AssetSettingsIcon name="more" />}
              onClick={() => setAssetMoreOpen((open) => !open)} />
            <fieldset id="asset-more-menu" hidden={!assetMoreOpen} disabled={normalizationBlocked} className={styles.moreMenu}>
            <VirtualAvatarPanel projectId={projectId} disabled={normalizationBlocked} onChanged={() => mutateVariant(async () => undefined, '虚拟人像状态已更新')} />
            <Dropdown
              trigger={['click']}
              getPopupContainer={(trigger) => trigger.parentElement ?? trigger}
              disabled={extractionBusy}
              menu={{
                items: [
                  { key: 'CURRENT', label: '提取当前分类' },
                  { key: 'ALL', label: '提取全部资产' },
                ],
                onClick: ({ key }) =>
                  void extractAssets(key === 'ALL' ? 'ALL' : activeType),
              }}
            >
              <Button
                type="text"
                size="small"
                icon={<RobotOutlined />}
                aria-label="资产提取"
                loading={Boolean(processingAction?.startsWith('extract-'))}
              >
                资产提取
              </Button>
            </Dropdown>
            <PropSimplificationControl key={`prop-simplification-${projectId}`} projectId={projectId} visible={activeType === 'PROP'} disabled={normalizationBlocked}
              revision={workspace.props.map((item) => `${item.id}:${item.name}:${item.appearance}`).join('|')}
              onChange={setPropSimplification} onTrack={follow}
              onRefresh={async () => { closeVisualGallery(); setSelectedAssetIds([]); setShowSceneProps(false); await reload(); }} />
            {activeType === 'CHARACTER' ? (
              <CharacterPromptSimilarity key={`character-similarity-${projectId}`} projectId={projectId} characterCount={workspace.characters.length}
                disabled={normalizationBlocked || extractionBusy} canResolveVariants={canRename} onApplied={reload}
                onInspectVariant={(characterId, variantId) => {
                  const character = workspace.characters.find((item) => item.id === characterId);
                  if (character) void openVisualGallery('CHARACTER', character, variantId);
                }} />
            ) : null}
            </fieldset>
          </div>
          </div>
          </div>
          <div className={styles.filterRow}>
            <fieldset aria-label="图片生成状态筛选" className={styles.statusFilters}>
              {generationFilters.map((filter) => <button key={filter.value} type="button"
                aria-pressed={generationFilter === filter.value}
                disabled={activeType === 'PROP' && showSceneProps}
                onClick={() => { setGenerationFilter(filter.value); setSelectedAssetIds([]); }}>
                {filter.value !== 'ALL' ? <i className={styles.statusDot} data-status={filter.value} /> : null}{filter.label} <span>{activeAssets.filter((asset) => assetMatchesGeneration(asset, filter.value)).length}</span>
              </button>)}
            </fieldset>
            <div className={styles.viewTools}>
              {project?.capabilities?.canEdit && gptControl}
              <span>{selectedAssetIds.length ? `已选择 ${selectedAssetIds.length} 项` : '未选择资产'}</span>
              <fieldset className={styles.viewSwitch} aria-label="卡片密度">
                <button type="button" aria-label="标准卡片" title="标准卡片" aria-pressed={!compactCards} onClick={() => setCompactCards(false)}><AssetSettingsIcon name="grid" /></button>
                <button type="button" aria-label="紧凑卡片" title="紧凑卡片" aria-pressed={compactCards} onClick={() => setCompactCards(true)}><AssetSettingsIcon name="dense" /></button>
              </fieldset>
            </div>
          </div>
          <fieldset
            disabled={normalizationBlocked}
            role="toolbar"
            aria-label={`${elementLabels[activeType]}资产操作`}
            className={styles.assetOperations}
          >
            <Checkbox
              aria-label={assetSearch || generationFilter !== 'ALL' ? '全选搜索结果' : '全选当前分类'}
              disabled={!visibleAssets.length || (activeType === 'PROP' && showSceneProps)}
              checked={
                visibleAssets.length > 0 &&
                visibleAssets.every((item) => selectedAssetIds.includes(item.id))
              }
              indeterminate={
                selectedAssetIds.length > 0 &&
                selectedAssetIds.length < visibleAssets.length
              }
              onChange={(event) =>
                setSelectedAssetIds(
                  event.target.checked
                    ? visibleAssets.map((item) => item.id)
                    : [],
                )
              }
            >
              全选当前展示
            </Checkbox>
            <span>点击卡片查看视觉形象</span>
          </fieldset>
        <div className={styles.gallery}>
        {activeType === 'PROP' && (propSimplification?.appliedPlanId || propSimplification?.production.needsReview) ? (
          <section aria-label="道具制作清单" style={{ marginBottom: 16, padding: '10px 16px', borderRadius: 8, background: 'var(--app-color-primary-bg)' }}>
            <span>{propSimplification.production.needsReview ? '原资产或剧本已变化，请重新分析精简方案。' : `当前按 ${productionProps.items.length} 项独立制作展示，${productionProps.sceneItems.length} 项随场景呈现。原名称及使用记录保留。`}</span>
            <Button type="link" onClick={() => setShowSceneProps((value) => !value)}>{showSceneProps ? '返回独立制作' : '查看场景内物品'}</Button>
          </section>
        ) : null}
        {activeType === 'PROP' && showSceneProps ? <section aria-label="随场景呈现的道具">
          {visibleSceneProps.length ? visibleSceneProps.map((item) => <div key={item.sourceId} style={{ padding: '14px 16px', marginBottom: 8, borderRadius: 8, background: 'var(--app-color-bg-container)' }}>
            <strong>{item.sourceName}</strong><span style={{ marginLeft: 12, color: 'var(--app-color-text-secondary)' }}>{item.sceneIds.map((id) => workspace.scenes.find((scene) => scene.id === id)?.name ?? `场景 #${id}`).join('、')} · 场景待确认 / 更新</span>
          </div>) : <Empty description={assetSearch ? '未找到相关道具' : '暂无随场景呈现的物品'} />}
        </section> : (() => {
          const section =
            assetSections.find((item) => item.type === activeType) ??
            assetSections[0];
          const items = visibleAssets;
          return (
            <section>
              {items.length ? (
                <div className={`${styles.assetGrid} ${compactCards ? styles.assetGridCompact : ''}`}>
                  {items.map((item: AssetRecord, index) => (
                    <AssetCard
                      index={index}
                      key={`${projectId}-${section.type}-${item.id}`}
                      item={item}
                      type={section.type}
                      selected={selectedAssetIds.includes(item.id)}
                      visualActive={visualAsset?.type === section.type && visualAsset.item.id === item.id}
                      readOnly={normalizationBlocked || Boolean(processingAction?.startsWith('delete-'))}
                      renameDisabled={!canRename}
                      onSelectedChange={(selected) =>
                        setSelectedAssetIds((current) =>
                          selected
                            ? [...current, item.id]
                            : current.filter((id) => id !== item.id),
                        )
                      }
                      onDelete={previewAssetDeletion}
                      onSave={saveAsset}
                      onRename={renameAsset}
                      onManageVisual={(type, item) => {
                        void openVisualGallery(type, item);
                      }}
                      onConfigureVoice={setVoiceCharacter}
                    />
                  ))}
                </div>
              ) : (
                <div
                  style={{
                    padding: '56px 0',
                    background: 'var(--app-color-bg-container)',
                    border: '1px dashed var(--app-color-border-secondary)',
                    borderRadius: 10,
                  }}
                >
                  <Empty
                    description={assetSearch ? `未找到相关${elementLabels[section.type]}` : generationFilter !== 'ALL' ? '当前状态下暂无资产' : `暂无${elementLabels[section.type]}设定`}
                  />
                </div>
              )}
            </section>
          );
        })()}
        </div>
        </section>
        {footerActionHost ? createPortal(batchGenerationAction, footerActionHost) : batchGenerationAction}
        <div ref={setSettingsActionHost} className={styles.workbenchActionSlot} />
        </div>
        {visualAsset
          ? (() => {
              const visual = visualAsset.item.visual;
              const variants = [...new Map([
                visual?.primaryVariant,
                visual?.selectedVariant,
                ...(visual?.variants ?? []),
              ].filter((variant): variant is VisualVariant => Boolean(variant))
                .map((variant) => [variant.id, variant])).values()];
              const selectedVariant =
                variants.find(
                  (variant) => variant.id === selectedVisualVariantId,
                ) ??
                variants.find((variant) => variant.primary) ??
                variants[0];
              const primaryVariant = variants.find((variant) => variant.primary);
              const selectedVariantEpisodes = selectedVariant
                ? (visualAsset.item.visual?.episodeBindings ?? [])
                    .filter(
                      (binding) =>
                        binding.variantId === selectedVariant.id &&
                        binding.status === 'ACTIVE',
                    )
                    .sort((left, right) => left.episodeNo - right.episodeNo)
                : [];
              const episodeNumberLabel = selectedVariantEpisodes
                .map((binding) => binding.episodeNo)
                .join('、');
              const episodeTooltip = selectedVariantEpisodes
                .map(
                  (binding) =>
                    `第${binding.episodeNo}集${binding.episodeTitle ? ` ${binding.episodeTitle}` : ''}`,
                )
                .join('、');
              const generationVariant = variants.find(
                (variant) => variant.id === generationVariantId,
              );
              const selectedVariantIndex = variants.findIndex(
                (variant) => variant.id === selectedVariant?.id,
              );
              const selectedEditBlockReason = visualEditBlockReason ||
                (selectedVariant?.generationStatus === 'GENERATING'
                  ? '当前形象正在生成，可切换查看其他形象；完成后可编辑和上传。'
                  : undefined);
              return (
                <>
                  <section aria-label="视觉形象画廊" className={styles.visualPanel}>
                    <header className={styles.visualHeader}>
                      <div className={styles.visualHeading}>
                        <small className={styles.detailEyebrow}>{elementLabels[visualAsset.type]}视觉形象</small>
                        <Typography.Title level={5} style={{ margin: 0, fontSize: 20 }}
                          aria-label={`${visualAsset.item.name}${selectedVariant ? ` · ${selectedVariant.name}` : ''}`}>
                          <span className={styles.visualNames}>
                            <AssetNameEditor key={`${projectId}-${visualAsset.type}-${visualAsset.item.id}`}
                              name={visualAsset.item.name} label={elementLabels[visualAsset.type]} maxLength={100}
                              disabled={!canRename || normalizationBlocked}
                              onSave={(name) => renameAsset(visualAsset.type, visualAsset.item.id, name)} />
                            <span className={styles.detailConfirmed}>{visualAsset.item.status === 'CONFIRMED' ? '已确认' : '待确认'}</span>
                          </span>
                        </Typography.Title>
                        {visualAsset.type === 'CHARACTER' && (
                          <div className={styles.visualAliases}>
                            别名：{('aliases' in visualAsset.item && visualAsset.item.aliases?.join('、')) || '无'}
                          </div>
                        )}
                      </div>
                      <Button
                        type="text"
                        aria-label="关闭视觉形象"
                        onClick={closeVisualGallery}
                        className={styles.closeVisual}
                      >
                        ×
                      </Button>
                    </header>
                    <div className={`${styles.panelContent} ${visualAsset.type === 'CHARACTER' ? styles.characterPanelContent : ''}`}>
                      <div className={styles.detailScroll}>
                        <div className={styles.detailMeta}>
                          <span className={styles.detailVariantName}>                            {selectedVariant && <>
                              <span aria-hidden="true">·</span>
                              <AssetNameEditor key={`${projectId}-variant-${selectedVariant.id}`}
                                name={selectedVariant.name} label="形态" maxLength={100}
                                disabled={!canRename || normalizationBlocked || visualLoading}
                                onSave={(name) => renameVariant(visualAsset.type, visualAsset.item.id, selectedVariant.id, name)} />
                            </>}
</span>
                          <details className={styles.episodeDisclosure}><summary>查看出镜剧集 · {selectedVariantEpisodes.length} 集</summary>                      <div className={styles.visualMeta}>
                        <div className={styles.episodeInfo}>
                          <span>出镜剧集</span>
                          <span
                            role="status"
                            aria-label={selectedVariant ? `${selectedVariant.name}关联剧集` : '关联剧集'}
                            title={episodeTooltip || '暂未关联剧集'}
                          >
                            {episodeNumberLabel ? `第 ${episodeNumberLabel} 集` : '暂未关联剧集'}
                          </span>
                        </div>
                        {'production' in visualAsset.item && visualAsset.item.production ? <div className={styles.episodeInfo}><span>共用来源</span><span>{visualAsset.item.production.sourceNames.join('、')}</span></div> : null}
                      </div>
</details>
                        </div>
                      <div className={styles.visualContent}>
                        {visualLoading ? (
                          <div role="status">视觉形象加载中</div>
                        ) : null}
                        {visualError ? (
                          <div role="alert">
                            视觉形象加载失败{' '}
                            <button
                              type="button"
                              onClick={() => void openVisualGallery(visualAsset.type, visualAsset.item)}
                            >
                              重试视觉形象
                            </button>
                          </div>
                        ) : null}
                        {selectedVariant ? (
                          <div data-testid="视觉形象主图预览" className={styles.visualPreview}>
                            <StableImage
                              src={selectedVariant.currentImageThumbnailUrl}
                              preview={{
                                src: selectedVariant.currentImageUrl || selectedVariant.currentImageThumbnailUrl || undefined,
                                cover: '点击放大',
                              }}
                              alt={`${selectedVariant.name}预览图`}
                              fallback={<AssetSettingsPlaceholder type={visualAsset.type} />}
                              style={{ background: 'transparent' }}
                              loading="eager"
                              imageStyle={{ objectFit: 'contain' }}
                            />
                            <GenerationStatusOverlay badge
                              status={selectedVariant.generationStatus}
                              label={`${selectedVariant.name}主预览生成状态`}
                            />
                            {variants.length > 1 ? (
                              <>
                                <Button
                                  aria-label="查看上一个视觉形象"
                                  className={`${styles.previewNav} ${styles.previewPrevious}`}
                                  onClick={() => setSelectedVisualVariantId(
                                    variants[(selectedVariantIndex - 1 + variants.length) % variants.length]?.id,
                                  )}
                                >
                                  ‹
                                </Button>
                                <Button
                                  aria-label="查看下一个视觉形象"
                                  className={`${styles.previewNav} ${styles.previewNext}`}
                                  onClick={() => setSelectedVisualVariantId(
                                    variants[(selectedVariantIndex + 1) % variants.length]?.id,
                                  )}
                                >
                                  ›
                                </Button>
                              </>
                            ) : null}
                          </div>
                        ) : (
                          <Empty description="暂无视觉形象" />
                        )}
                        <div className={styles.variantArea}>
                          <div className={styles.detailSectionTitle}><span>{visualAsset.type === 'CHARACTER' ? '角色形态' : '视觉形象'} <small> · {visual?.variantCount ?? variants.length} 个</small></span><small>点击切换形象</small></div>
                          <div className={styles.variantRow}>
                            <section
                              ref={thumbnailViewportRef}
                              aria-label="视觉形象缩略图列表"
                              onWheel={scrollVisualThumbnails}
                              className={styles.variantThumbnails}
                            >
                              {variants.map((variant) => {
                                const selected = variant.id === selectedVariant?.id;
                                const deleteBlockReason = visualEditBlockReason ||
                                  (variant.generationStatus === 'GENERATING' ? '当前形象正在生成，完成后可删除。' : undefined);
                                return (
                                  <div
                                    key={variant.id}
                                    data-testid={`视觉形象缩略图-${variant.name}`}
                                    className={`${styles.variantThumbnail} ${variant.primary ? styles.primaryThumbnail : ''}`}
                                    onMouseEnter={() => setHoveredThumbnailId(variant.id)}
                                    onMouseLeave={() => setHoveredThumbnailId(undefined)}
                                  >
                                    <button
                                      type="button"
                                      aria-label={`选择${variant.name}`}
                                      aria-pressed={selected}
                                      onClick={() => setSelectedVisualVariantId(variant.id)}
                                      className={styles.variantButton}
                                    >
                                      <span className={`${styles.variantImage} ${selected ? styles.variantImageSelected : ''}`}>
                                        <StableImage
                                          src={variant.currentImageThumbnailUrl}
                                          alt={`${variant.name}缩略图`}
                                          style={{ background: 'transparent' }}
                                          fallback={<AssetSettingsIcon name={visualAsset.type === 'CHARACTER' ? 'user' : visualAsset.type === 'SCENE' ? 'scene' : 'cube'} />}
                                          imageStyle={{ objectFit: 'contain' }}
                                        />
                                        {visualAsset.type === 'CHARACTER' && isVirtualAvatarVariant(variant) ? (
                                          <Tag color="green" style={{ position: 'absolute', top: 6, left: 6, zIndex: 2, margin: 0 }}>
                                            虚拟
                                          </Tag>
                                        ) : null}
                                        {variant.generationStatus !== 'NOT_STARTED' ? <GenerationStatusOverlay compact
                                          status={variant.generationStatus} label={`${variant.name}缩略图生成状态`} /> : null}
                                      </span>
                                      <span className={styles.variantName} title={variant.name}>
                                        {variant.name}
                                      </span>
                                    </button>
                                    <Button
                                      size="small"
                                      danger
                                      icon={<DeleteOutlined />}
                                      aria-label={`删除${variant.name}`}
                                      disabled={Boolean(deleteBlockReason)}
                                      title={deleteBlockReason}
                                      onClick={(event) => {
                                        event.stopPropagation();
                                        setVariantDeletion({ variant, type: visualAsset.type, assetId: visualAsset.item.id, requestId: visualRequestIdRef.current });
                                      }}
                                      className={styles.deleteVariant}
                                      style={{
                                        opacity: hoveredThumbnailId === variant.id ? 1 : 0,
                                        pointerEvents: hoveredThumbnailId === variant.id ? 'auto' : 'none',
                                      }}
                                    />
                                  </div>
                                );
                              })}
                            </section>
                            <section aria-label="视觉形象新增入口" className={styles.addVariantEntry}>
                              {addingVariant ? (
                                <div className={styles.addVariantForm}>
                                  <Input
                                    aria-label="新视觉形象名称"
                                    disabled={normalizationBlocked}
                                    title={visualEditBlockReason}
                                    value={newVariantName}
                                    onChange={(event) => setNewVariantName(event.target.value)}
                                    placeholder="新形象名称"
                                  />
                                  <Button
                                    type="primary"
                                    aria-label="确认新增视觉形象"
                                    disabled={normalizationBlocked}
                                    title={visualEditBlockReason}
                                    onClick={addVariant}
                                  >
                                    新增
                                  </Button>
                                </div>
                              ) : (
                                <button
                                  type="button"
                                  aria-label="新增变装"
                                  disabled={normalizationBlocked}
                                  title={visualEditBlockReason}
                                  onClick={() => setAddingVariant(true)}
                                  className={styles.addVariantButton}
                                >
                                  <span className={styles.addVariantIcon}><PlusOutlined /></span>
                                  <span className={styles.variantName}>
                                    {visualAsset.type === 'CHARACTER' ? '添加变装' : '添加形象'}
                                  </span>
                                </button>
                              )}
                            </section>
                          </div>
                          {(visual?.total ?? 0) > (visual?.pageSize ?? 20) ? (
                            <Pagination
                              current={visual?.current || 1}
                              pageSize={visual?.pageSize || 20}
                              total={visual?.total || 0}
                              showSizeChanger
                              size="small"
                              onChange={(page, size) => void loadVisualPage(page, size)}
                              className={styles.variantPagination}
                            />
                          ) : null}
                        </div>
                        {selectedVariant?.errorMessage ? (
                          <Typography.Text type="danger">{selectedVariant.errorMessage}</Typography.Text>
                        ) : null}
                      </div>
                      <div role="tablist" aria-label="资产详情内容" className={styles.detailTabs}>
                        <button type="button" role="tab" id="asset-overview-tab" aria-controls="asset-overview-panel" aria-selected={detailTab === 'overview'} onClick={() => setDetailTab('overview')}>概览</button>
                        <button type="button" role="tab" id="asset-prompt-tab" aria-controls="asset-prompt-panel" aria-selected={detailTab === 'prompt'} onClick={() => setDetailTab('prompt')}>原始提示词</button>
                      </div>
                      <div role="tabpanel" id="asset-overview-panel" aria-labelledby="asset-overview-tab" hidden={detailTab !== 'overview'} className={styles.detailOverview}>
                        <span className={styles.detailLabel}>外观设定</span>
                        <p className={styles.assetDescription}>{assetAppearanceSummary(selectedVariant?.appearance) || assetAppearanceSummary(getDescription(visualAsset.type, visualAsset.item)) || assetAppearanceSummary(getSummary(visualAsset.type, visualAsset.item)) || '暂无外观描述，可在原始提示词中查看完整设定。'}</p>
                        <div className={styles.detailFields}>
                          <div><span className={styles.detailLabel}>资产信息</span><p>{assetAppearanceSummary(getSummary(visualAsset.type, visualAsset.item)) || elementLabels[visualAsset.type]} · {visual?.variantCount ?? visualAsset.item.visualSummary?.variantCount ?? variants.length} 个形态</p></div>
                          <div><span className={styles.detailLabel}>视觉风格</span><p>{project?.visualStyle || '未设置'}</p></div>
                          <div><span className={styles.detailLabel}>图像状态</span><p>{selectedVariant?.generationStatus === 'COMPLETED' ? '已完成' : generationStatusLabel(selectedVariant?.generationStatus || 'NOT_STARTED')}</p></div>
                          <div><span className={styles.detailLabel}>关联剧集</span><p>{selectedVariantEpisodes.length} 集</p></div>
                        </div>
                      </div>
                      <div role="tabpanel" id="asset-prompt-panel" aria-labelledby="asset-prompt-tab" hidden={detailTab !== 'prompt'} className={styles.detailPrompt}>
                        <AssetVisualPromptEditor
                          key={`${projectId}-${visualAsset.type}-${visualAsset.item.id}-${primaryVariant?.id}`}
                          projectId={projectId}
                          assetLabel={visualAsset.type === 'CHARACTER' ? '角色' : visualAsset.type === 'SCENE' ? '场景' : '道具'}
                          assetName={visualAsset.item.name}
                          primaryVariant={primaryVariant}
                          fallbackPrompt={visualAsset.item.prompt}
                          blockedReason={visualEditBlockReason}
                          onSaved={applySavedCharacterPrompt}
                        />
                      </div>
                      </div>
                      {selectedEditBlockReason ? (
                        <p role="status" aria-label="视觉形象操作提示" id="visual-edit-block-reason" className={styles.visualBlockReason}>
                          {selectedEditBlockReason}
                        </p>
                      ) : null}
                      {selectedVariant ? (
                        <section aria-label="视觉形象操作" aria-describedby={selectedEditBlockReason ? 'visual-edit-block-reason' : undefined} className={styles.visualActions}>
                          {visualAsset.type === 'CHARACTER' ? (
                            <VirtualAvatarPanel
                              key={selectedVariant.id}
                              projectId={projectId}
                              disabled={Boolean(selectedEditBlockReason)}
                              variant={selectedVariant}
                              onChanged={() => mutateVariant(async () => undefined, '虚拟人像状态已更新')}
                            />
                          ) : null}
                          <Button
                            icon={<EditOutlined />}
                            disabled={Boolean(selectedEditBlockReason)}
                            title={selectedEditBlockReason}
                            aria-label={`${selectedVariant.generationStatus === 'FAILED' ? '重新生成' : '生成图片'}${selectedVariant.name}`}
                            onClick={() => openVariantGenerator(selectedVariant)}
                          >
                            {selectedVariant.generationStatus === 'COMPLETED'
                              ? selectedVariant.primary ? '重绘主形象' : '重绘当前变装'
                              : selectedVariant.generationStatus === 'FAILED' ? '重新生成' : '生成图片'}
                          </Button>
                          {!selectedVariant.primary ? (
                            <Button
                              disabled={Boolean(selectedEditBlockReason)}
                              title={selectedEditBlockReason}
                              onClick={() => mutateVariant(
                                () => selectPrimaryVisualVariant(projectId, selectedVariant.id),
                                '主形象已更新',
                              )}
                            >
                              设为主形象
                            </Button>
                          ) : null}
                          <AssetLocalImageUpload
                            key={`${projectId}-${selectedVariant.id}`}
                            projectId={projectId}
                            variantId={selectedVariant.id}
                            disabled={normalizationBlocked || selectedVariant.generationStatus === 'GENERATING'}
                            disabledReason={selectedEditBlockReason}
                            onUploaded={() => mutateVariant(async () => undefined, '本地图片已更新')}
                          />
                        </section>
                      ) : null}
                    </div>
                  </section>
                  <AssetVariantGenerationModal
                    open={Boolean(generationVariant)}
                    projectId={projectId}
                    variant={generationVariant}
                    disabled={normalizationBlocked}
                    onImageSelected={() => mutateVariant(async () => undefined, '已选用配图')}
                    assetType={visualAsset.type}
                    primaryVariant={primaryVariant}
                    imageModels={imageModels}
                    values={{
                      prompt: generationPrompt,
                      modelId: generationModelId,
                      negativePrompt: generationNegativePrompt,
                      aspectRatio: generationAspectRatio,
                      gptOptions,
                      imageCount: generationImageCount,
                    }}
                    submitting={generationSubmitting}
                    onChange={(values) => {
                      if (values.prompt !== undefined) setGenerationPrompt(values.prompt);
                      if ('modelId' in values) setGenerationModelId(values.modelId);
                      if (values.negativePrompt !== undefined) setGenerationNegativePrompt(values.negativePrompt);
                      if (values.aspectRatio !== undefined) {
                        setGenerationAspectRatio(values.aspectRatio);
                      }
                      if (values.imageCount !== undefined) {
                        setGenerationImageCount(values.imageCount);
                      }
                    }}
                    onCancel={() => setGenerationVariantId(undefined)}
                    onSubmit={submitVariantGeneration}
                  />
                </>
              );
            })()
          : null}

          {voiceCharacter ? <CharacterVoiceModal key={`${projectId}-${voiceCharacter.id}`} projectId={projectId} characterId={voiceCharacter.id} characterName={voiceCharacter.name}
            disabled={normalizationBlocked} onClose={() => setVoiceCharacter(undefined)} onSaved={() => setVoiceCharacter(undefined)} /> : null}
        </div>
      </div>
    </div>
  );
};

export default ProductionWorkbenchSettings;
