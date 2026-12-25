import { createDownloadTask } from '@/pages/downloads/service';
import type { VideoGenerationSettings } from './useStoryboardVideoSettings';
import type { MediaPage, MediaPageParams } from '@/services/media/paging';
import { pointEstimatedRequest as request } from '@/services/point-estimate';
import type { AssetLibraryResponse } from '@/pages/asset-library/service';

export const queryStoryboardVideoFrames = (
  projectId: number,
  params: MediaPageParams & { episodeNo?: number; shotNo?: number; sourceVideoResultId?: number; keyword?: string },
  signal?: AbortSignal,
) => request<ApiResponse<AssetLibraryResponse>>(`/api/projects/${projectId}/storyboard-video-frames`, { params, signal });

export type ApiResponse<T> = {
  success: boolean;
  data: T;
  errorCode?: string;
  errorMessage?: string;
};

export type ScriptInfo = {
  id: number;
  projectId: number;
  title: string;
  sourceType: string;
  content?: string;
  status: string;
  currentVersionId?: number | null;
  updatedAt?: string;
};

export type ScriptVersion = {
  id: number;
  scriptId?: number;
  versionNo: number;
  sourceType: string;
  inputSummary?: string | null;
  content?: string;
  status?: string;
  createdAt?: string;
};

export type ScriptEpisode = {
  episodeId?: number;
  episodeNo: number;
  title: string;
  content?: string | null;
  summary?: string | null;
  contentFingerprint?: string | null;
  generatedByRunId?: number | null;
  formalSummary?: {
    id: number;
    schemaVersion: number;
    content: {
      summary: string;
      highlights: string[];
      endingHook?: string | null;
    };
    source: string;
    generatedByRunId?: number | null;
  } | null;
};

export type VisualVariant = {
  generationSpec?: { negativePrompt?: string | null; aspectRatio?: string | null; promptMode?: string | null } | null;
  id: number;
  assetType: Exclude<ScriptElementType, 'ALL'>;
  assetId: number;
  name: string;
  appearance?: string | null;
  prompt?: string | null;
  sourceType: string;
  generationStatus: string;
  generationTaskId?: number | null;
  currentImageResultId?: number | null;
  currentImageUrl?: string | null;
  currentImageThumbnailUrl?: string | null;
  virtualAvatarAssetId?: string | null;
  virtualAvatar?: boolean;
  errorCode?: string | null;
  errorMessage?: string | null;
  primary: boolean;
  usable: boolean;
};

export type VisualEpisodeBinding = {
  id: number;
  variantId: number;
  episodeId: number;
  episodeNo: number;
  episodeTitle: string;
  preferred: boolean;
  status: string;
};

export type AssetVisualWorkspace = {
  summaryOnly?: boolean;
  variantCount: number;
  primaryVariant?: VisualVariant | null;
  selectedVariant?: VisualVariant | null;
  current?: number;
  pageSize?: number;
  total?: number;
  variants: VisualVariant[];
  generationSummary: Record<string, number>;
  episodeBindings: VisualEpisodeBinding[];
  resolvedImageUrl?: string | null;
  resolvedImageThumbnailUrl?: string | null;
  resolvedImageSource?: string | null;
};

export type AssetImagePreview = {
  generationStatus?: string | null;
  pendingImageThumbnailUrl?: string | null;
};

export type AssetVisualSummary = {
  variantCount: number;
  episodeCount: number;
  episodeNos?: number[];
  primaryImage?: { id: number; name: string; thumbnail: string } | null;
};

export type CharacterAsset = {
  id: number;
  name: string;
  aliases?: string[];
  roleType: string;
  gender: string;
  ageRange: string;
  identity: string;
  personality: string[];
  appearance: string;
  prompt: string;
  status: 'DRAFT' | 'CONFIRMED' | 'PENDING_REVIEW';
  mergeTargetId?: number | null;
  mainImageThumbnailUrl?: string | null;
  imagePreview?: AssetImagePreview;
  visualSummary?: AssetVisualSummary;
  visual?: AssetVisualWorkspace;
};

export type SceneAsset = {
  id: number;
  name: string;
  sceneType: string;
  atmosphere: string;
  description: string;
  visualStyle: string;
  prompt: string;
  status: 'DRAFT' | 'CONFIRMED' | 'PENDING_REVIEW';
  mergeTargetId?: number | null;
  mainImageThumbnailUrl?: string | null;
  imagePreview?: AssetImagePreview;
  visualSummary?: AssetVisualSummary;
  visual?: AssetVisualWorkspace;
};

export type PropAsset = {
  production?: { name: string; mode: string; sourceNames: string[] };
  id: number;
  name: string;
  propType: string;
  appearance: string;
  plotFunction: string;
  prompt: string;
  status: 'DRAFT' | 'CONFIRMED' | 'PENDING_REVIEW';
  mergeTargetId?: number | null;
  mainImageThumbnailUrl?: string | null;
  imagePreview?: AssetImagePreview;
  visualSummary?: AssetVisualSummary;
  visual?: AssetVisualWorkspace;
};

export type StoryboardShot = {
  editVersion?: string;
  videoGenerationSettings?: VideoGenerationSettings | null;
  id: number;
  shotNo: number;
  storyboardNo?: number;
  episodeId?: number | null;
  episodeNo: number;
  shotType: string;
  visualDescription: string;
  characters: string;
  scene: string;
  props?: string | null;
  dialogue: string;
  durationSeconds: number;
  shotPlan?: StoryboardShotPlan | null;
  promptDocument?: StoryboardPromptDocument | null;
  materialBindingStatus?: 'BOUND' | 'ASSET_PENDING' | 'LEGACY' | string;
  sourceFingerprint?: string | null;
  generatedByRunId?: number | null;
  imagePrompt: string;
  videoPrompt: string;
  firstFrameUrl?: string | null;
  firstFrameThumbnailUrl?: string | null;
  currentVideoResultId?: number | null;
  currentVideoUrl?: string | null;
  currentAudioUrl?: string | null;
  currentSubtitleId?: number | null;
  currentSubtitleUrl?: string | null;
  currentShotResultId?: number | null;
  currentShotVideoUrl?: string | null;
  assetReferences?: StoryboardAssetReference[];
};

export type StoryboardAssetReference = {
  id?: number | null;
  assetType: 'CHARACTER' | 'SCENE' | 'PROP';
  assetId?: number | null;
  assetName?: string | null;
  variantId?: number | null;
  variantName?: string | null;
  imageUrl?: string | null;
  imageThumbnailUrl?: string | null;
  referenceRole: 'VISIBLE' | 'MAIN' | 'SUPPORTING' | 'TRANSITION';
  sortOrder: number;
  resolutionStatus: 'RESOLVED' | 'ASSET_PENDING' | 'UNRESOLVED' | 'SCENE_INCLUDED';
  sourceType: 'AI' | 'MANUAL' | 'LEGACY';
  sourceName?: string | null;
  lockedByUser: boolean;
};

export type StoryboardAssetReferenceInput = Pick<
  StoryboardAssetReference,
  'assetType' | 'assetId' | 'variantId' | 'referenceRole' | 'sortOrder' | 'sourceName'
>;

export type StoryboardInternalShot = {
  shotId?: string;
  shotNo: number;
  durationSeconds: number;
  positioning: string;
  action: string;
  dialogue?: string | null;
  narration?: string | null;
  innerOs?: string | null;
};

export type StoryboardWarning = {
  code: string;
  storyboardNo?: number;
  shotNo?: number;
  message: string;
};

export type StoryboardClassificationWarning = {
  code: string;
  segmentId: string;
};

export type StoryboardDiagnostics = {
  normalizationCount: number;
  derivedSoundCount: number;
  actionWarnings: StoryboardWarning[];
  classificationWarnings: StoryboardClassificationWarning[];
  businessCallCount: number;
  technicalRetryCount: number;
};

export type StoryboardShotPlan = {
  sourceText?: string | null;
  storyboardNo: number;
  durationSeconds: number;
  time?: string | null;
  lighting?: string | null;
  warnings?: StoryboardWarning[];
  diagnostics?: StoryboardDiagnostics;
  shots: StoryboardInternalShot[];
};

export type StoryboardBatchItem = {
  id: number;
  episodeId: number;
  episodeNo: number;
  executionId: number;
  status: 'PENDING' | 'RUNNING' | 'SUCCESS' | 'SUCCESS_WITH_WARNING' | 'FAILED';
  warningCount: number;
  businessCallCount: number;
  technicalRetryCount: number;
  settledPoints: number;
  errorCode?: string | null;
  errorMessage?: string | null;
};

export type StoryboardBatch = {
  skipped?: Record<number, string>;
  id: number;
  projectId: number;
  name: string;
  status:
    | 'PENDING'
    | 'RUNNING'
    | 'SUCCEEDED'
    | 'SUCCEEDED_WITH_WARNING'
    | 'COMPLETED_WITH_FAILURES'
    | 'FAILED';
  total: number;
  pending: number;
  running: number;
  succeeded: number;
  warning: number;
  failed: number;
  businessCallCount: number;
  technicalRetryCount: number;
  settledPoints: number;
  items: StoryboardBatchItem[];
  createdAt: string;
};

export type StoryboardPromptNode =
  | { type: 'text'; text: string }
  | { type: 'voice'; speakerId: number; speakerName: string; voiceMode: 'INHERIT' | 'NONE' | 'EXPLICIT';
      voice?: { sourceProjectId: number; resourceType: 'PROJECT_AUDIO_ASSET' | 'AI_VOICE_RESULT' | 'SYSTEM_AUDIO_ASSET'; resourceId: number; name?: string } }
  | { type: 'duration'; shotId: string; seconds: number }
  | { type: 'dialogue'; shotId: string; kind: 'DIALOGUE' | 'NARRATION' | 'INNER_OS'; text: string; speakerId?: number; speakerName?: string; sourceSegmentId?: string;
      voiceMode?: 'INHERIT' | 'NONE' | 'EXPLICIT';
      speakerResolution?: 'RESOLVED' | 'UNCONFIRMED' | 'AMBIGUOUS';
      voice?: { sourceProjectId: number; resourceType: 'PROJECT_AUDIO_ASSET' | 'AI_VOICE_RESULT' | 'SYSTEM_AUDIO_ASSET'; resourceId: number; name?: string } }
  | {
      type: 'mention';
      mediaType: 'IMAGE' | 'VIDEO' | 'AUDIO';
      sourceType: string;
      sourceId: number;
      assetType?: 'CHARACTER' | 'SCENE' | 'PROP';
      assetId?: number;
      variantId?: number;
      displayName: string;
      bindingSource?: 'FORMAL';
    };

export type StoryboardPromptDocument = {
  version: 2 | 3;
  freeform?: boolean;
  nodes: StoryboardPromptNode[];
};

export type ProductionWorkspaceState = {
  projectId: number;
  script: ScriptInfo | null;
  versions: ScriptVersion[];
  characters: CharacterAsset[];
  scenes: SceneAsset[];
  props: PropAsset[];
  storyboards: StoryboardShot[];
  episodes?: ScriptEpisode[];
  episodeWarnings?: { code: string; message: string }[];
  analysis?: ScriptAnalysisTask | null;
  globalUnderstanding?: ScriptGlobalUnderstanding | null;
};

export type AssetSettingsSummary = Pick<
  ProductionWorkspaceState,
  'projectId' | 'characters' | 'scenes' | 'props'
> & { episodeNos?: number[] };
export type AssetSettingsWorkspace = AssetSettingsSummary;

export type ScriptPageWorkspace = Pick<
  ProductionWorkspaceState,
  | 'projectId'
  | 'script'
  | 'versions'
  | 'episodes'
  | 'episodeWarnings'
  | 'analysis'
  | 'globalUnderstanding'
>;

export type StoryboardWorkspacePage = {
  projectId: number;
  episodes: ScriptEpisode[];
  episodeNo: number;
  current: number;
  pageSize: number;
  total: number;
  storyboards: StoryboardShot[];
  storyboardNavigation?: StoryboardNavigationItem[];
};

export type StoryboardNavigationItem = { id: number; shotNo: number; storyboardNo?: number; hasVideo: boolean };

export type ScriptGlobalUnderstanding = {
  id: number;
  schemaVersion: number;
  content: Record<string, unknown>;
  analyzedContentHash: string;
  lastAgentRunId?: number | null;
  updatedAt: string;
};

export type ScriptAnalysisStage = {
  id: number;
  stageCode: string;
  stageOrder: number;
  status: string;
  progressPercent: number;
  completedUnits: number;
  totalUnits: number;
  currentAction?: string | null;
  errorCode?: string | null;
  errorMessage?: string | null;
  retryable?: boolean;
  agentRunId?: number | null;
  resultJson?: string | null;
  providerRequestId?: string | null;
  aiCallLogId?: number | null;
  durationMs?: number | null;
  resultErrorCode?: string | null;
  resultErrorMessage?: string | null;
  resultRetryable?: boolean | null;
  fanout?: EpisodeFanoutProgress | null;
  splitProgress?: EpisodeSplitProgress | null;
};

export type EpisodeSplitProgress = {
  mode: 'FULL' | 'CHUNK_FALLBACK';
  fallbackReason?: string | null;
  totalChunks: number;
  completedChunks: number;
  failedChunks: number;
  stale: boolean;
};

export type EpisodeFanoutUnit = {
  episodeId: number;
  episodeKey: string;
  status: string;
  childRunId?: number | null;
  errorCode?: string | null;
  errorMessage?: string | null;
};

export type EpisodeFanoutProgress = {
  snapshotId: number;
  status: string;
  total: number;
  completed: number;
  failed: number;
  currentEpisodeId?: number | null;
  currentEpisodeKey?: string | null;
  retryable: boolean;
  stale: boolean;
  units: EpisodeFanoutUnit[];
  cache?: {
    knownCalls: number;
    unknownCalls: number;
    promptTokens?: number | null;
    cachedInputTokens?: number | null;
    hitRate?: number | null;
  } | null;
  timing?: {
    queueMs?: number | null;
    preparationMs?: number | null;
    modelMs?: number | null;
    validationSaveMs?: number | null;
    totalMs?: number | null;
    firstByteMs?: number | null;
  } | null;
};

export type EpisodePipelineStatus = {
  episodeId: number;
  episodeKey: string;
  episodeNo: number;
  summaryStatus: string;
  summaryRunId?: number | null;
  summaryError?: string | null;
  recognitionStatus: string;
  recognitionRunId?: number | null;
  recognitionError?: string | null;
  storyboardStatus?: string | null;
  storyboardExecutionId?: number | null;
  storyboardId?: number | null;
  storyboardError?: string | null;
  autoTriggered: boolean;
  protectedExisting: boolean;
};

export type ScriptAnalysisTask = {
  id: number;
  scriptVersionId: number;
  status: string;
  currentStage?: string | null;
  overallProgress: number;
  currentAction?: string | null;
  errorCode?: string | null;
  errorMessage?: string | null;
  stages: ScriptAnalysisStage[];
  episodes?: EpisodePipelineStatus[];
};

export type GenerateScriptValues = {
  title?: string;
  storyIdea: string;
  genre: string;
  episodeCount?: number;
  duration?: number;
  mainCharacter?: string;
  styleRequirement?: string;
  referenceContent?: string;
};

export type ScriptElementType = 'CHARACTER' | 'SCENE' | 'PROP' | 'ALL';

export type RewriteScriptValues = {
  rewriteType: string;
  requirement?: string;
  outputLength?: string;
};

export type SaveScriptValues = {
  title?: string;
  content: string;
  status: 'DRAFT' | 'CONFIRMED';
};

export type UpdateScriptElementValues = {
  name: string;
  roleType?: string;
  gender?: string;
  ageRange?: string;
  identity?: string;
  personality?: string[];
  appearance?: string;
  sceneType?: string;
  atmosphere?: string;
  description?: string;
  visualStyle?: string;
  propType?: string;
  plotFunction?: string;
  relatedCharacter?: string;
  prompt?: string;
  status?: 'DRAFT' | 'CONFIRMED' | 'PENDING_REVIEW';
};

export type SaveStoryboardValues = {
  episodeNo?: number;
  shotNo?: number;
  storyboardNo?: number;
  sceneNo?: string;
  shotType?: string;
  visualDescription: string;
  characters?: string;
  actions?: string;
  dialogue?: string;
  scene?: string;
  props?: string;
  mood?: string;
  durationSeconds?: number;
  imagePrompt?: string;
  videoPrompt?: string;
  promptDocument?: StoryboardPromptDocument;
  status?: 'DRAFT' | 'CONFIRMED';
};

export type PromptTargetType =
  | 'ALL'
  | 'CHARACTER'
  | 'SCENE'
  | 'PROP'
  | 'STORYBOARD';

export type AiImageResult = {
  id: number;
  taskId: number;
  targetType: string;
  targetId: number;
  imageUrl: string;
  thumbnailUrl?: string | null;
  width?: number | null;
  height?: number | null;
  fileSize?: number | null;
  materialId?: number | null;
  selected: boolean;
  status: string;
  createdAt?: string;
};

export type AiImageTask = {
  id: number;
  projectId: number;
  taskType: string;
  targetType: string;
  targetId: number;
  modelId: number;
  providerCode: string;
  model: string;
  prompt: string;
  negativePrompt?: string | null;
  referenceImages: string[];
  aspectRatio: string;
  imageCount: number;
  style?: string | null;
  quality?: string | null;
  seed?: string | null;
  status: string;
  errorMessage?: string | null;
  startedAt?: string | null;
  completedAt?: string | null;
  createdBy: number;
  createdAt?: string;
  results: AiImageResult[];
  executionId?: number;
  execution?: API.AiExecutionResponse;
};

export type CreateAiImageTaskValues = {
  gptOptions?: import('./AssetGptSettings').GptOptions;
  taskType: string;
  targetType: string;
  targetId: number;
  modelId?: number;
  prompt: string;
  negativePrompt?: string;
  referenceImages?: string[];
  usePrimaryReference?: boolean;
  uploadedReferenceIds?: number[];
  aspectRatio: string;
  imageCount: number;
  style?: string;
  quality?: string;
  seed?: string;
};

export const queryScriptPageWorkspace = async (projectId: number) =>
  request<ApiResponse<ScriptPageWorkspace>>(
    `/api/projects/${projectId}/script-page-workspace`,
  );

export const queryScriptContent = async (projectId: number) =>
  request<ApiResponse<ScriptInfo | null>>(
    `/api/projects/${projectId}/script-content`,
  );

export const queryScriptVersion = async (
  projectId: number,
  versionId: number,
) =>
  request<ApiResponse<ScriptVersion>>(
    `/api/projects/${projectId}/script-versions/${versionId}`,
  );

export const queryScriptEpisode = async (
  projectId: number,
  episodeId: number,
) =>
  request<ApiResponse<ScriptEpisode>>(
    `/api/projects/${projectId}/script-episodes/${episodeId}`,
  );

export const queryCurrentScriptAnalysis = async (projectId: number) =>
  request<ApiResponse<ScriptAnalysisTask | null>>(
    `/api/projects/${projectId}/script-analysis/current`,
  );

export const queryAssetSettingsSummary = async (projectId: number) =>
  request<ApiResponse<AssetSettingsSummary>>(
    `/api/projects/${projectId}/asset-settings-summary`,
  );

export const queryAssetVisualWorkspace = async (
  projectId: number,
  elementType: Exclude<ScriptElementType, 'ALL'>,
  elementId: number,
  params: MediaPageParams & { selectedVariantId?: number } = {},
  signal?: AbortSignal,
) =>
  request<ApiResponse<AssetVisualWorkspace>>(
    `/api/projects/${projectId}/script-elements/${elementType}/${elementId}/visual-workspace`,
    { params, skipErrorHandler: true, signal },
  );

export type AssetVisualStatus = {
  variantId: number;
  available: boolean;
  generationStatus: string;
  generationTaskId?: number | null;
  currentImageResultId?: number | null;
  displayReady: boolean;
  errorCode?: string | null;
  errorMessage?: string | null;
};

export const queryAssetVisualStatuses = async (
  projectId: number, variantIds: number[], signal?: AbortSignal,
) => request<ApiResponse<AssetVisualStatus[]>>(
  `/api/projects/${projectId}/visual-variants/generation-status`,
  { params: { variantIds: variantIds.join(',') }, signal, skipErrorHandler: true },
);

export type EpisodeCard = {
  episodeId?: number;
  episodeNo: number;
  title: string;
  total: number;
  ready: number;
  selected: boolean;
  versionId?: number;
  cover?: string;
  parsePoints: number;
  imagePoints: number;
  videoPoints: number;
};

export type EpisodeSummary = {
  episodes: EpisodeCard[];
  history: { episodeNo: number; status: string; createdAt: string }[];
};

export const queryEpisodeOverview = (project: number) =>
  request<ApiResponse<EpisodeSummary>>(`/api/projects/${project}/storyboard-episodes`);

export const queryStoryboardWorkspace = async (
  projectId: number,
  params: { episodeNo?: number; current?: number; pageSize?: number } = {},
) =>
  request<ApiResponse<StoryboardWorkspacePage>>(
    `/api/projects/${projectId}/storyboard-workspace`,
    { params },
  );

export const queryStoryboardEditorPage = async (
  projectId: number,
  params: { episodeNo?: number; current?: number; pageSize?: number; storyboardId?: number } = {},
) =>
  request<ApiResponse<StoryboardWorkspacePage>>(
    `/api/projects/${projectId}/storyboard-editor-page`,
    { params },
  );

export const queryStoryboardEpisodeDetails = async (
  projectId: number,
  episodeId: number,
  signal?: AbortSignal,
) =>
  request<ApiResponse<ScriptEpisode>>(
    `/api/projects/${projectId}/storyboard-episodes/${episodeId}/details`,
    { signal },
  );

export type StoryboardGenerationResult = {
  episodeId: number;
  storyboardCount: number;
  preservedStoryboardCount: number;
};

export const queryStoryboardGenerationResult = async (
  projectId: number,
  executionId: number,
  signal?: AbortSignal,
) =>
  request<ApiResponse<StoryboardGenerationResult | null>>(
    `/api/projects/${projectId}/storyboard-generations/${executionId}/result`,
    { signal, skipErrorHandler: true, timeout: 5000 },
  );

export type StoryboardMediaSummary = {
  imageTasks: AiImageTask[];
  videoTasks: AiVideoTask[];
  voiceTasks: AiVoiceTask[];
  assetVisuals?: Array<{ key: string; visual: AssetVisualWorkspace }>;
  videoHistory?: Array<MediaPage<AiVideoResult> & { storyboardId: number }>;
};

export const queryStoryboardMedia = (
  projectId: number,
  storyboardIds: number[],
  signal?: AbortSignal,
) => request<ApiResponse<StoryboardMediaSummary>>(`/api/projects/${projectId}/storyboard-media`, {
  params: { storyboardIds: storyboardIds.join(',') }, signal,
});

export const retryScriptAnalysis = async (
  projectId: number,
  stageCode: string,
) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/script-analysis/current/retry/${stageCode}`,
    { method: 'POST' },
  );

export const reanalyzeScript = async (projectId: number, expectedModelId?: number) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/script-analysis/current/reanalyze`,
    { method: 'POST', params: { expectedModelId }, pointEstimateConfirmed: expectedModelId != null },
  );

export const reanalyzeScriptVersion = async (
  projectId: number,
  versionId: number,
) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/script-analysis/versions/${versionId}/reanalyze`,
    { method: 'POST' },
  );

export type SaveEpisodeSummaryValues = {
  summary: string;
  highlights: string[];
  endingHook?: string | null;
  overwrite: boolean;
};

export const regenerateEpisodeSplitting = async (projectId: number) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/script-analysis/current/regenerate-episodes`,
    { method: 'POST' },
  );

export const updateEpisodeSummary = async (
  projectId: number,
  episodeId: number,
  values: SaveEpisodeSummaryValues,
) =>
  request<ApiResponse<ScriptEpisode['formalSummary']>>(
    `/api/projects/${projectId}/episodes/${episodeId}/summary`,
    { method: 'PUT', data: values },
  );

export const regenerateEpisodeSummary = async (
  projectId: number,
  episodeId: number,
) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/episodes/${episodeId}/summary/regenerate`,
    { method: 'POST', data: { overwrite: true } },
  );

export const regenerateEpisodeAssets = async (
  projectId: number,
  episodeId: number,
) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/episodes/${episodeId}/assets/regenerate`,
    { method: 'POST' },
  );

export const generateScript = async (
  projectId: number,
  values: GenerateScriptValues,
) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/scripts/ai-generate`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const rewriteScript = async (
  projectId: number,
  values: RewriteScriptValues,
) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/scripts/ai-rewrite`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const saveCurrentScript = async (
  projectId: number,
  values: SaveScriptValues,
) =>
  request<ApiResponse<void>>(`/api/projects/${projectId}/scripts/current`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    data: values,
  });

export const applyScriptVersion = async (
  projectId: number,
  versionId: number,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/scripts/versions/${versionId}/apply`,
    { method: 'PUT' },
  );

export type AssetReextractionScope = ScriptElementType;
export type AssetPromptPolicy = 'FILL_EMPTY' | 'REGENERATE_ALL';

export type AssetReextractionPreflight = {
  targetType: AssetReextractionScope;
  existingAssets: number;
  existingVariants: number;
  existingPrompts: number;
  requiresConfirmation: boolean;
};

export const queryAssetReextractionPreflight = async (
  projectId: number,
  targetType: AssetReextractionScope,
) =>
  request<ApiResponse<AssetReextractionPreflight>>(
    `/api/projects/${projectId}/asset-reextraction/preflight`,
    { params: { targetType } },
  );

export const submitAssetReextraction = async (
  projectId: number,
  values: {
    targetType: AssetReextractionScope;
    promptPolicy: AssetPromptPolicy;
  },
) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/asset-reextraction`,
    {
      method: 'POST',
      skipErrorHandler: true,
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const createVisualVariant = async (
  projectId: number,
  elementType: Exclude<ScriptElementType, 'ALL'>,
  elementId: number,
  values: Partial<VisualVariant>,
) =>
  request<ApiResponse<VisualVariant>>(
    `/api/projects/${projectId}/script-elements/${elementType}/${elementId}/visual-variants`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const renameScriptElement = async (
  projectId: number,
  elementType: Exclude<ScriptElementType, 'ALL'>,
  elementId: number,
  name: string,
) => request<ApiResponse<void>>(
  `/api/projects/${projectId}/script-elements/${elementType}/${elementId}/name`,
  { method: 'PUT', data: { name }, skipErrorHandler: true },
);

export const renameVisualVariant = async (projectId: number, variantId: number, name: string) =>
  request<ApiResponse<void>>(`/api/projects/${projectId}/visual-variants/${variantId}/name`,
    { method: 'PUT', data: { name }, skipErrorHandler: true });

export const updateVisualVariant = async (
  projectId: number,
  variantId: number,
  values: Partial<VisualVariant>,
) =>
  request<ApiResponse<VisualVariant>>(
    `/api/projects/${projectId}/visual-variants/${variantId}`,
    {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const bindVisualVariantImageUpload = async (
  projectId: number,
  variantId: number,
  sessionToken: string,
) =>
  request<ApiResponse<VisualVariant>>(
    `/api/projects/${projectId}/visual-variants/${variantId}/image-upload`,
    { method: 'POST', data: { sessionToken } },
  );

export const uploadVisualVariantReference = (
  projectId: number,
  variantId: number,
  sessionToken: string,
) =>
  request<ApiResponse<{ id: number; thumbnailUrl: string }>>(
    `/api/projects/${projectId}/visual-variants/${variantId}/image-upload/reference`,
    { method: 'POST', data: { sessionToken } },
  );

export const selectPrimaryVisualVariant = async (
  projectId: number,
  variantId: number,
) =>
  request<ApiResponse<VisualVariant>>(
    `/api/projects/${projectId}/visual-variants/${variantId}/primary`,
    { method: 'PUT' },
  );

export const deleteVisualVariant = async (
  projectId: number,
  variantId: number,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/visual-variants/${variantId}`,
    { method: 'DELETE', skipErrorHandler: true },
  );

export const bindVisualVariantEpisodes = async (
  projectId: number,
  variantId: number,
  values: { episodeIds: number[]; preferred: boolean },
) =>
  request<ApiResponse<VisualEpisodeBinding[]>>(
    `/api/projects/${projectId}/visual-variants/${variantId}/episode-bindings`,
    {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const updateScriptElement = async (
  projectId: number,
  elementType: Exclude<ScriptElementType, 'ALL'>,
  elementId: number,
  values: UpdateScriptElementValues,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/script-elements/${elementType}/${elementId}`,
    {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export type AssetDeletionImpact = {
  assetName: string;
  affectedStoryboardCount: number;
  promptMentionCount: number;
};

export const queryAssetDeletionImpact = async (
  projectId: number,
  elementType: Exclude<ScriptElementType, 'ALL'>,
  elementId: number,
) => request<ApiResponse<AssetDeletionImpact>>(
  `/api/projects/${projectId}/script-elements/${elementType}/${elementId}/deletion-impact`,
);

export const deleteScriptElement = async (
  projectId: number,
  elementType: Exclude<ScriptElementType, 'ALL'>,
  elementId: number,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/script-elements/${elementType}/${elementId}`,
    { method: 'DELETE' },
  );

export const breakdownStoryboards = async (
  projectId: number,
  values: { episodeId: number; overwriteMaterials?: boolean; overwritePrompts?: boolean; options?: StoryboardOptions },
) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/storyboards/ai-breakdown`,
    {
      method: 'POST',
      pointEstimateConfirmed: Boolean(values.options?.revision),
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const replaceStoryboardAssetReferences = async (
  projectId: number,
  storyboardId: number,
  references: StoryboardAssetReferenceInput[],
  editVersion?: string,
) => {
  const response = await request<{
    data: ApiResponse<StoryboardAssetReference[]>;
    headers: Record<string, string | undefined>;
  }>(
    `/api/projects/${projectId}/storyboards/${storyboardId}/asset-references`,
    {
      method: 'PUT',
      getResponse: true,
      headers: { 'Content-Type': 'application/json', ...(editVersion ? { 'X-Storyboard-Edit-Version': editVersion } : {}) },
      data: { references },
    },
  );
  const version = response.headers['x-storyboard-edit-version'];
  return { ...response.data, editVersion: typeof version === 'string' ? version : undefined };
};

export type StoryboardOptions = {
  skill: string;
  textModelId: number;
  videoModelId: number;
  scriptVersionId: number;
  maxSeconds: number;
  revision: string;
};
export const createStoryboardBatch = async (
  projectId: number,
  values: { episodeIds: number[]; options?: StoryboardOptions },
) =>
  request<ApiResponse<StoryboardBatch>>(
    `/api/projects/${projectId}/storyboard-batches`,
    {
      method: 'POST',
      pointEstimateConfirmed: Boolean(values.options?.revision),
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const queryStoryboardBatch = async (
  projectId: number,
  batchId: number,
  signal?: AbortSignal,
) =>
  request<ApiResponse<StoryboardBatch>>(
    `/api/projects/${projectId}/storyboard-batches/${batchId}`,
    { signal, skipErrorHandler: Boolean(signal) },
  );

export const queryLatestStoryboardBatch = async (projectId: number) =>
  request<ApiResponse<StoryboardBatch | null>>(
    `/api/projects/${projectId}/storyboard-batches/latest`,
  );

export const createStoryboard = async (
  projectId: number,
  values: SaveStoryboardValues,
) =>
  request<ApiResponse<void>>(`/api/projects/${projectId}/storyboards`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Idempotency-Key': crypto.randomUUID(),
    },
    data: values,
  });

export type StoryboardInsertPosition = 'BEFORE' | 'AFTER';
export const insertStoryboard = (
  projectId: number,
  anchorStoryboardId: number,
  insertPosition: StoryboardInsertPosition,
  values: SaveStoryboardValues,
  requestKey: string,
  copyAssetBindings?: true,
) => request<ApiResponse<{ id: number; episodeNo: number; shotNo: number; position: number }>>(
  `/api/projects/${projectId}/storyboards/insert`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'Idempotency-Key': requestKey },
    data: { anchorStoryboardId, insertPosition, values, copyAssetBindings },
  },
);

export const updateStoryboard = async (
  projectId: number,
  storyboardId: number,
  values: SaveStoryboardValues,
  editVersion?: string,
) =>
  request<ApiResponse<string | null>>(
    `/api/projects/${projectId}/storyboards/${storyboardId}`,
    {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json', ...(editVersion ? { 'X-Storyboard-Edit-Version': editVersion } : {}) },
      data: values,
      ...(editVersion ? { skipErrorHandler: true } : {}),
    },
  );

export const moveStoryboard = async (
  projectId: number,
  storyboardId: number,
  values: { shotNo: number },
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/storyboards/${storyboardId}/move`,
    {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const confirmStoryboards = async (projectId: number) =>
  request<ApiResponse<void>>(`/api/projects/${projectId}/storyboards/confirm`, {
    method: 'PUT',
  });

export const deleteStoryboard = async (
  projectId: number,
  storyboardId: number,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/storyboards/${storyboardId}`,
    { method: 'DELETE' },
  );

export const generateWorkflowPrompts = async (
  projectId: number,
  values: { targetType: PromptTargetType; targetId?: number },
) =>
  request<ApiResponse<API.AiExecutionResponse>>(
    `/api/projects/${projectId}/prompts/ai-generate`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const queryAiImageTasks = async (
  projectId: number,
  params?: MediaPageParams & { taskType?: string; status?: string; targetType?: string; targetId?: number },
) =>
  request<ApiResponse<MediaPage<AiImageTask>>>(
    `/api/projects/${projectId}/ai-image-tasks`,
    {
      params,
    },
  );

export const queryAiImageTask = async (projectId: number, taskId: number, signal?: AbortSignal) =>
  request<ApiResponse<AiImageTask>>(
    `/api/projects/${projectId}/ai-image-tasks/${taskId}`,
    { signal, skipErrorHandler: Boolean(signal) },
  );

export const queryAiImageResults = (
  projectId: number,
  params: MediaPageParams & {
    taskId?: number;
    targetType?: string;
    targetId?: number;
  },
  signal?: AbortSignal,
) =>
  request<ApiResponse<MediaPage<AiImageResult>>>(
    `/api/projects/${projectId}/ai-image-results`,
    { params, signal },
  );

export const createAiImageTask = async (
  projectId: number,
  values: CreateAiImageTaskValues,
) =>
  request<ApiResponse<AiImageTask>>(
    `/api/projects/${projectId}/ai-image-tasks`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export type AssetImageBatchValues = {
  gptOptions?: import('./AssetGptSettings').GptOptions;
  assetType: Exclude<ScriptElementType, 'ALL'>;
  assetIds?: number[];
  mode: 'PRIMARY' | 'ALL';
  modelId?: number;
  aspectRatio: string;
  imageCount: number;
  storyboardId?: number;
  referenceIds?: number[];
  confirmedChoices?: StoryboardImageBatchChoice[];
};

export type StoryboardImageBatchChoice = {
  referenceId: number;
  assetId: number | null;
  variantId: number | null;
  variantName: string | null;
  status: string;
  primaryVariantId: number | null;
  primaryVariantName: string | null;
};

export type AssetImageBatchPreflight = {
  assetType: Exclude<ScriptElementType, 'ALL'>;
  mode: 'PRIMARY' | 'ALL';
  selectedAssets: number;
  plannedTasks: number;
  waitingDependencies: number;
  skippedCompleted: number;
  skippedGenerating: number;
  skippedMissingPrompt: number;
  skippedOther: number;
  totalImages: number;
  choices?: StoryboardImageBatchChoice[];
};

export type AssetImageBatchItem = {
  id: number;
  assetId: number;
  variantId: number;
  variantName: string;
  stage: string;
  status: string;
  dependencyItemId?: number | null;
  taskId?: number | null;
  errorMessage?: string | null;
};

export type AssetImageBatch = {
  id: number;
  projectId: number;
  assetType: Exclude<ScriptElementType, 'ALL'>;
  mode: 'PRIMARY' | 'ALL' | 'STORYBOARD';
  status: string;
  total: number;
  pending: number;
  running: number;
  succeeded: number;
  failed: number;
  skipped: number;
  modelId?: number | null;
  aspectRatio: string;
  imageCount: number;
  items: AssetImageBatchItem[];
  createdAt: string;
};

export const queryAssetImageBatchPreflight = async (
  projectId: number,
  values: AssetImageBatchValues,
  signal?: AbortSignal,
) =>
  request<ApiResponse<AssetImageBatchPreflight>>(
    `/api/projects/${projectId}/asset-image-batches/preflight`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: values,
      signal,
      skipErrorHandler: Boolean(signal),
    },
  );

export const createAssetImageBatch = async (
  projectId: number,
  values: AssetImageBatchValues,
  idempotencyKey: string = crypto.randomUUID(),
  options?: { pointEstimateConfirmed: boolean; signal: AbortSignal },
) =>
  request<ApiResponse<AssetImageBatch>>(
    `/api/projects/${projectId}/asset-image-batches`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': idempotencyKey,
      },
      data: values,
      skipErrorHandler: Boolean(options?.signal),
      ...options,
    },
  );

export const queryAssetImageBatch = async (
  projectId: number,
  batchId: number,
  signal?: AbortSignal,
) =>
  request<ApiResponse<AssetImageBatch>>(
    `/api/projects/${projectId}/asset-image-batches/${batchId}`,
    { signal, skipErrorHandler: Boolean(signal) },
  );

export const retryAssetImageBatch = async (projectId: number, batchId: number) =>
  request<ApiResponse<AssetImageBatch>>(
    `/api/projects/${projectId}/asset-image-batches/${batchId}/retry-failed`,
    { method: 'POST', headers: { 'Idempotency-Key': crypto.randomUUID() } },
  );

export const regenerateAiImageTask = async (
  projectId: number,
  taskId: number,
  idempotencyKey = crypto.randomUUID(),
) =>
  request<ApiResponse<AiImageTask>>(
    `/api/projects/${projectId}/ai-image-tasks/${taskId}/regenerate`,
    { method: 'POST', headers: { 'Idempotency-Key': idempotencyKey } },
  );

export const cancelAiImageTask = async (projectId: number, taskId: number) =>
  request<ApiResponse<AiImageTask>>(
    `/api/projects/${projectId}/ai-image-tasks/${taskId}/cancel`,
    { method: 'PUT' },
  );

export const deleteAiImageTask = async (projectId: number, taskId: number) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/ai-image-tasks/${taskId}`,
    { method: 'DELETE' },
  );

export const getAiImageResultDownloadUrl = (
  projectId: number,
  resultId: number,
) => `/api/projects/${projectId}/ai-image-results/${resultId}/download`;

export const deleteAiImageResult = async (
  projectId: number,
  resultId: number,
  force = false,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/ai-image-results/${resultId}`,
    {
      method: 'DELETE',
      params: { force },
    },
  );

export const saveAiImageResultAsMaterial = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<AiImageResult>>(
    `/api/projects/${projectId}/ai-image-results/${resultId}/save-material`,
    { method: 'POST' },
  );

export const selectAiImageResult = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<AiImageResult>>(
    `/api/projects/${projectId}/ai-image-results/${resultId}/selected`,
    { method: 'PUT' },
  );

export type AiVideoTaskStatus =
  | 'PENDING'
  | 'SUBMITTING'
  | 'GENERATING'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELED';

export type AiVideoResult = {
  processingType?: 'SUBTITLE_ERASE' | 'VIDEO_ENHANCE' | null;
  sourceResultId?: number | null;
  processingMethod?: 'AUTO' | 'REGION' | 'ENHANCE' | 'ENHANCE_SR' | null;
  processingQuality?: 'PRO' | 'STANDARD' | '1080p' | null;
  id: number;
  taskId: number;
  storyboardId: number;
  videoUrl: string;
  storagePath: string;
  coverUrl?: string | null;
  durationSeconds?: number | null;
  width?: number | null;
  height?: number | null;
  fileSize?: number | null;
  format?: string | null;
  materialId?: number | null;
  isSelected: boolean;
  status: string;
  createdAt?: string;
};

export type AiVideoTask = {
  id: number;
  executionId?: number;
  executionPhase?: string | null;
  retryable?: boolean;
  progress?: number | null;
  execution?: API.AiExecutionResponse;
  projectId: number;
  storyboardId: number;
  modelId: number;
  providerCode: string;
  model: string;
  prompt: string;
  negativePrompt?: string | null;
  firstFrameUrl: string | null;
  durationSeconds: number;
  aspectRatio: string;
  resolution?: string | null;
  motionStrength?: string | null;
  cameraMovement?: string | null;
  externalTaskId?: string | null;
  externalStatus?: string | null;
  status: AiVideoTaskStatus;
  errorMessage?: string | null;
  submittedAt?: string | null;
  startedAt?: string | null;
  completedAt?: string | null;
  createdAt?: string;
  referenceDiagnostics?: {
    limits?: { image?: number; video?: number; audio?: number };
    failedImages?: Array<{
      contentIndex: number;
      label: string;
      displayName: string;
      imageUrl?: string | null;
    }>;
    kept?: Array<{
      reference?: { displayName?: string; bindingRole?: string; assetType?: string; assetId?: number };
      displayName?: string;
    }>;
    omitted?: Array<{
      displayName?: string;
      reason?: string;
      assetType?: string;
      assetId?: number;
      sourceType?: string;
      sourceId?: number;
      variantId?: number;
    }>;
  };
  results: AiVideoResult[];
};

export type CreateAiVideoTaskValues = {
  storyboardId: number;
  modelId?: number;
  prompt: string;
  negativePrompt?: string;
  firstFrameUrl?: string;
  durationSeconds?: number;
  aspectRatio: string;
  resolution?: string;
  generateAudio?: boolean;
  watermark?: boolean;
  cameraMovement?: string;
  motionStrength?: string;
  randomSeed?: number;
  textOnly?: boolean;
  skipUnavailableImages?: boolean;
};

export const queryAiVideoTasks = async (
  projectId: number,
  params?: MediaPageParams & { status?: AiVideoTaskStatus; storyboardId?: number },
) =>
  request<ApiResponse<MediaPage<AiVideoTask>>>(
    `/api/projects/${projectId}/ai-video-tasks`,
    { params },
  );

export const queryAiVideoResults = (
  projectId: number,
  params: MediaPageParams & { storyboardId?: number },
  signal?: AbortSignal,
) =>
  request<ApiResponse<MediaPage<AiVideoResult>>>(
    `/api/projects/${projectId}/ai-video-results`,
    { params, signal },
  );

export const createAiVideoTask = async (
  projectId: number,
  values: CreateAiVideoTaskValues,
  pointEstimateConfirmed = false,
) =>
  request<ApiResponse<AiVideoTask>>(
    `/api/projects/${projectId}/ai-video-tasks`,
    {
      method: 'POST',
      pointEstimateConfirmed,
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const pollAiVideoTask = async (projectId: number, taskId: number) =>
  request<ApiResponse<AiVideoTask>>(
    `/api/projects/${projectId}/ai-video-tasks/${taskId}/poll`,
    { method: 'POST' },
  );

export const cancelAiVideoTask = async (projectId: number, taskId: number) =>
  request<ApiResponse<AiVideoTask>>(
    `/api/projects/${projectId}/ai-video-tasks/${taskId}/cancel`,
    { method: 'POST' },
  );

export const regenerateAiVideoTask = async (
  projectId: number,
  taskId: number,
  pointEstimateConfirmed = false,
) =>
  request<ApiResponse<AiVideoTask>>(
    `/api/projects/${projectId}/ai-video-tasks/${taskId}/regenerate`,
    { method: 'POST', pointEstimateConfirmed },
  );

export const deleteAiVideoTask = async (projectId: number, taskId: number) =>
  request<ApiResponse<null>>(
    `/api/projects/${projectId}/ai-video-tasks/${taskId}`,
    { method: 'DELETE' },
  );

export const downloadAiVideoResult = (projectId: number, resultId: number) =>
  createDownloadTask(`视频_${resultId}`, [{ kind: 'VIDEO', projectId, id: resultId }]);

export const saveAiVideoResultAsMaterial = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<AiVideoResult>>(
    `/api/projects/${projectId}/ai-video-results/${resultId}/save-material`,
    { method: 'POST' },
  );

export const bindAiVideoResultToStoryboard = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<AiVideoResult>>(
    `/api/projects/${projectId}/ai-video-results/${resultId}/bind-storyboard`,
    { method: 'POST' },
  );

export const deleteAiVideoResult = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<null>>(
    `/api/projects/${projectId}/ai-video-results/${resultId}`,
    { method: 'DELETE' },
  );

export type ShotTaskStatus =
  | 'PENDING'
  | 'PROCESSING'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELED';

export type AiVoiceResult = {
  id: number;
  taskId: number;
  storyboardId: number;
  audioUrl: string;
  storagePath: string;
  durationSeconds?: number | null;
  fileSize?: number | null;
  format?: string | null;
  materialId?: number | null;
  selected: boolean;
  status: string;
  createdAt?: string;
};

export type AiVoiceTask = {
  id: number;
  projectId: number;
  storyboardId: number;
  providerCode?: string | null;
  model?: string | null;
  voiceType: string;
  speakerName?: string | null;
  voiceId: string;
  textContent: string;
  speed?: number | null;
  pitch?: number | null;
  volume?: number | null;
  status: ShotTaskStatus;
  errorMessage?: string | null;
  startedAt?: string | null;
  completedAt?: string | null;
  createdAt?: string;
  results: AiVoiceResult[];
};

export type CreateAiVoiceTaskValues = {
  storyboardId: number;
  voiceType: string;
  speakerName?: string;
  voiceId: string;
  textContent: string;
  speed?: number;
  pitch?: number;
  volume?: number;
};

export type SubtitleSegment = {
  text: string;
  startTime: number;
  endTime: number;
};

export type StoryboardSubtitle = {
  id: number;
  storyboardId: number;
  voiceResultId?: number | null;
  subtitleType: string;
  textContent: string;
  srtUrl?: string | null;
  styleConfig?: string | null;
  selected: boolean;
  status: string;
  createdAt?: string;
  segments: SubtitleSegment[];
};

export type CreateStoryboardSubtitleValues = {
  storyboardId: number;
  voiceResultId?: number;
  subtitleType: string;
  textContent: string;
  startTime?: number;
  endTime?: number;
  styleConfig?: Record<string, unknown>;
};

export type UpdateStoryboardSubtitleValues = {
  textContent: string;
  startTime?: number;
  endTime?: number;
  styleConfig?: Record<string, unknown>;
};

export type ShotComposeResult = {
  id: number;
  taskId: number;
  storyboardId: number;
  videoUrl: string;
  storagePath: string;
  coverUrl?: string | null;
  durationSeconds?: number | null;
  width?: number | null;
  height?: number | null;
  fileSize?: number | null;
  format?: string | null;
  materialId?: number | null;
  selected: boolean;
  status: string;
  createdAt?: string;
};

export type ShotComposeTask = {
  id: number;
  projectId: number;
  storyboardId: number;
  voiceResultId?: number | null;
  subtitleId?: number | null;
  composeConfig?: string | null;
  status: ShotTaskStatus;
  errorMessage?: string | null;
  startedAt?: string | null;
  completedAt?: string | null;
  createdAt?: string;
  results: ShotComposeResult[];
};

export type CreateShotComposeTaskValues = {
  storyboardId: number;
  voiceResultId?: number;
  subtitleId?: number;
  includeSubtitle?: boolean;
  audioVolume?: number;
  outputFormat?: string;
};

export type EpisodeComposeTaskStatus =
  | 'PENDING_VALIDATION'
  | 'VALIDATION_FAILED'
  | 'PENDING'
  | 'PROCESSING'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELED';

export type EpisodeComposeItem = {
  id: number;
  taskId: number;
  episodeNo: number;
  storyboardId: number;
  storyboardOrder: number;
  shotResultId?: number | null;
  videoUrl?: string | null;
  durationSeconds?: number | null;
  width?: number | null;
  height?: number | null;
  status: string;
  errorMessage?: string | null;
  createdAt?: string;
};

export type EpisodeVideoVersion = {
  id: number;
  episodeNo: number;
  composeTaskId: number;
  versionNo: number;
  versionName: string;
  videoUrl: string;
  storagePath: string;
  coverUrl?: string | null;
  durationSeconds?: number | null;
  width?: number | null;
  height?: number | null;
  fileSize?: number | null;
  format?: string | null;
  materialId?: number | null;
  current: boolean;
  status: string;
  createdAt?: string;
};

export type EpisodeExportRecord = {
  id: number;
  episodeNo: number;
  videoVersionId: number;
  exportType: string;
  exportStatus: string;
  fileName?: string | null;
  fileSize?: number | null;
  downloadUrl?: string | null;
  errorMessage?: string | null;
  createdAt?: string;
};

export type EpisodeComposeTask = {
  id: number;
  projectId: number;
  episodeNo: number;
  taskName: string;
  composeConfig?: string | null;
  storyboardCount: number;
  totalDurationSeconds?: number | null;
  status: EpisodeComposeTaskStatus;
  errorMessage?: string | null;
  startedAt?: string | null;
  completedAt?: string | null;
  createdAt?: string;
  items: EpisodeComposeItem[];
  videoVersion?: EpisodeVideoVersion | null;
};

export type CreateEpisodeComposeTaskValues = {
  episodeNo: number;
  taskName?: string;
  versionName?: string;
  outputFormat?: string;
  quality?: string;
  generateCover?: boolean;
};

export type RenameEpisodeVideoVersionValues = {
  versionName: string;
};

export const queryAiVoiceTasks = async (
  projectId: number,
  params?: MediaPageParams & { status?: string; storyboardId?: number },
) =>
  request<ApiResponse<MediaPage<AiVoiceTask>>>(
    `/api/projects/${projectId}/ai-voice-tasks`,
    { params },
  );

export const createAiVoiceTask = async (
  projectId: number,
  values: CreateAiVoiceTaskValues,
) =>
  request<ApiResponse<AiVoiceTask>>(
    `/api/projects/${projectId}/ai-voice-tasks`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const bindAiVoiceResultToStoryboard = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<AiVoiceResult>>(
    `/api/projects/${projectId}/ai-voice-results/${resultId}/bind-storyboard`,
    { method: 'POST' },
  );

export const saveAiVoiceResultAsMaterial = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<AiVoiceResult>>(
    `/api/projects/${projectId}/ai-voice-results/${resultId}/save-material`,
    { method: 'POST' },
  );

export const deleteAiVoiceResult = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/ai-voice-results/${resultId}`,
    { method: 'DELETE' },
  );

export const createStoryboardSubtitle = async (
  projectId: number,
  values: CreateStoryboardSubtitleValues,
) =>
  request<ApiResponse<StoryboardSubtitle>>(
    `/api/projects/${projectId}/storyboard-subtitles`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const queryStoryboardSubtitles = async (
  projectId: number,
  params?: MediaPageParams & { storyboardId?: number; status?: string },
) =>
  request<ApiResponse<MediaPage<StoryboardSubtitle>>>(
    `/api/projects/${projectId}/storyboard-subtitles`,
    { params },
  );

export const queryStoryboardSubtitle = (projectId: number, subtitleId: number, signal?: AbortSignal) =>
  request<ApiResponse<StoryboardSubtitle>>(`/api/projects/${projectId}/storyboard-subtitles/${subtitleId}`, { signal });

export const updateStoryboardSubtitle = async (
  projectId: number,
  subtitleId: number,
  values: UpdateStoryboardSubtitleValues,
) =>
  request<ApiResponse<StoryboardSubtitle>>(
    `/api/projects/${projectId}/storyboard-subtitles/${subtitleId}`,
    {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const deleteStoryboardSubtitle = async (
  projectId: number,
  subtitleId: number,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/storyboard-subtitles/${subtitleId}`,
    { method: 'DELETE' },
  );

export const selectStoryboardSubtitle = async (
  projectId: number,
  subtitleId: number,
) =>
  request<ApiResponse<StoryboardSubtitle>>(
    `/api/projects/${projectId}/storyboard-subtitles/${subtitleId}/selected`,
    { method: 'PUT' },
  );

export const queryShotComposeTasks = async (
  projectId: number,
  params?: MediaPageParams & { status?: string; storyboardId?: number },
) =>
  request<ApiResponse<MediaPage<ShotComposeTask>>>(
    `/api/projects/${projectId}/shot-compose-tasks`,
    { params },
  );

export const createShotComposeTask = async (
  projectId: number,
  values: CreateShotComposeTaskValues,
) =>
  request<ApiResponse<ShotComposeTask>>(
    `/api/projects/${projectId}/shot-compose-tasks`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const queryEpisodeComposeTasks = async (
  projectId: number,
  params?: MediaPageParams & { episodeNo?: number; status?: EpisodeComposeTaskStatus },
) =>
  request<ApiResponse<MediaPage<EpisodeComposeTask>>>(
    `/api/projects/${projectId}/episode-compose-tasks`,
    { params },
  );

export const queryEpisodeComposeTask = async (
  projectId: number,
  taskId: number,
) =>
  request<ApiResponse<EpisodeComposeTask>>(
    `/api/projects/${projectId}/episode-compose-tasks/${taskId}`,
  );

export const createEpisodeComposeTask = async (
  projectId: number,
  values: CreateEpisodeComposeTaskValues,
) =>
  request<ApiResponse<EpisodeComposeTask>>(
    `/api/projects/${projectId}/episode-compose-tasks`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const cancelEpisodeComposeTask = async (
  projectId: number,
  taskId: number,
) =>
  request<ApiResponse<EpisodeComposeTask>>(
    `/api/projects/${projectId}/episode-compose-tasks/${taskId}/cancel`,
    { method: 'POST' },
  );

export const regenerateEpisodeComposeTask = async (
  projectId: number,
  taskId: number,
) =>
  request<ApiResponse<EpisodeComposeTask>>(
    `/api/projects/${projectId}/episode-compose-tasks/${taskId}/regenerate`,
    { method: 'POST' },
  );

export const deleteEpisodeComposeTask = async (
  projectId: number,
  taskId: number,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/episode-compose-tasks/${taskId}`,
    { method: 'DELETE' },
  );

export const queryEpisodeVideoVersions = async (
  projectId: number,
  episodeNo: number,
  params?: MediaPageParams,
) =>
  request<ApiResponse<MediaPage<EpisodeVideoVersion>>>(
    `/api/projects/${projectId}/episode-video-versions`,
    { params: { episodeNo, ...params } },
  );

export const queryEpisodeVideoVersion = async (
  projectId: number,
  versionId: number,
) =>
  request<ApiResponse<EpisodeVideoVersion>>(
    `/api/projects/${projectId}/episode-video-versions/${versionId}`,
  );

export const renameEpisodeVideoVersion = async (
  projectId: number,
  versionId: number,
  values: RenameEpisodeVideoVersionValues,
) =>
  request<ApiResponse<EpisodeVideoVersion>>(
    `/api/projects/${projectId}/episode-video-versions/${versionId}`,
    {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      data: values,
    },
  );

export const setCurrentEpisodeVideoVersion = async (
  projectId: number,
  versionId: number,
) =>
  request<ApiResponse<EpisodeVideoVersion>>(
    `/api/projects/${projectId}/episode-video-versions/${versionId}/current`,
    { method: 'POST' },
  );

export const downloadEpisodeVideoVersion = (projectId: number, versionId: number) =>
  createDownloadTask(`成片_${versionId}`, [{ kind: 'EPISODE_VERSION', projectId, id: versionId }]);

export const saveEpisodeVideoMaterial = async (
  projectId: number,
  versionId: number,
) =>
  request<ApiResponse<EpisodeVideoVersion>>(
    `/api/projects/${projectId}/episode-video-versions/${versionId}/save-material`,
    { method: 'POST' },
  );

export const deleteEpisodeVideoVersion = async (
  projectId: number,
  versionId: number,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/episode-video-versions/${versionId}`,
    { method: 'DELETE' },
  );

export const queryEpisodeExportRecords = async (
  projectId: number,
  params?: MediaPageParams & { episodeNo?: number },
) =>
  request<ApiResponse<MediaPage<EpisodeExportRecord>>>(
    `/api/projects/${projectId}/episode-export-records`,
    { params },
  );

export const cancelAiVoiceTask = async (projectId: number, taskId: number) =>
  request<ApiResponse<AiVoiceTask>>(
    `/api/projects/${projectId}/ai-voice-tasks/${taskId}/cancel`,
    { method: 'POST' },
  );

export const regenerateAiVoiceTask = async (
  projectId: number,
  taskId: number,
) =>
  request<ApiResponse<AiVoiceTask>>(
    `/api/projects/${projectId}/ai-voice-tasks/${taskId}/regenerate`,
    { method: 'POST' },
  );

export const deleteAiVoiceTask = async (projectId: number, taskId: number) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/ai-voice-tasks/${taskId}`,
    { method: 'DELETE' },
  );

export const queryAiVoiceTaskResults = async (
  projectId: number,
  taskId: number,
) =>
  request<ApiResponse<AiVoiceResult[]>>(
    `/api/projects/${projectId}/ai-voice-tasks/${taskId}/results`,
  );

export const cancelShotComposeTask = async (
  projectId: number,
  taskId: number,
) =>
  request<ApiResponse<ShotComposeTask>>(
    `/api/projects/${projectId}/shot-compose-tasks/${taskId}/cancel`,
    { method: 'POST' },
  );

export const regenerateShotComposeTask = async (
  projectId: number,
  taskId: number,
) =>
  request<ApiResponse<ShotComposeTask>>(
    `/api/projects/${projectId}/shot-compose-tasks/${taskId}/regenerate`,
    { method: 'POST' },
  );

export const deleteShotComposeTask = async (
  projectId: number,
  taskId: number,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/shot-compose-tasks/${taskId}`,
    { method: 'DELETE' },
  );

export const queryShotComposeTaskResults = async (
  projectId: number,
  taskId: number,
) =>
  request<ApiResponse<ShotComposeResult[]>>(
    `/api/projects/${projectId}/shot-compose-tasks/${taskId}/results`,
  );

export const saveShotComposeResultAsMaterial = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<ShotComposeResult>>(
    `/api/projects/${projectId}/shot-compose-results/${resultId}/save-material`,
    { method: 'POST' },
  );

export const bindShotComposeResultToStoryboard = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<ShotComposeResult>>(
    `/api/projects/${projectId}/shot-compose-results/${resultId}/bind-storyboard`,
    { method: 'POST' },
  );

export const deleteShotComposeResult = async (
  projectId: number,
  resultId: number,
) =>
  request<ApiResponse<void>>(
    `/api/projects/${projectId}/shot-compose-results/${resultId}`,
    { method: 'DELETE' },
  );


export const downloadStoryboardVideo = (projectId: number, storyboardId: number) =>
  createDownloadTask(`分镜视频_${storyboardId}`, [{ kind: 'STORYBOARD_VIDEO', projectId, id: storyboardId }]);

export const downloadEpisodeStoryboardVideos = (projectId: number, episodeNo: number) =>
  createDownloadTask(`第${episodeNo}集_全部分镜视频`, [{ kind: 'EPISODE_STORYBOARDS', projectId, id: episodeNo }]);

export const exportJianyingDraft = (projectId: number, episodeNo: number, signal: AbortSignal) =>
  createDownloadTask(`第${episodeNo}集_剪映草稿`, [{ kind: 'JIANYING_DRAFT', projectId, id: episodeNo }], signal, { notify: false });

export const saveStoryboardVideoSettings = (projectId: number, storyboardId: number, values: VideoGenerationSettings) =>
  request<ApiResponse<VideoGenerationSettings>>(`/api/projects/${projectId}/storyboards/${storyboardId}/video-generation-settings`, {
    method: 'PUT', data: values,
  });
