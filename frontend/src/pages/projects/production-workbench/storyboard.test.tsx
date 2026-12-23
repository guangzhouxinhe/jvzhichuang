import { recordedPointEstimates } from '@root/tests/mockPointEstimate';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { createPortal } from 'react-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import ProductionWorkbench, { preserveReferenceClientKeys } from './storyboard';
import {
  imageFor,
  reorderReferencesWithinType,
  sortableIdFor,
} from './StoryboardAssetReferenceEditor';
import type { AiVideoTask, ScriptEpisode } from './service';
import { PointEstimateCancelledError } from '@/services/point-estimate';
import { hydratePromptDocument } from './storyboard-references';

vi.mock('./storyboard-references', async (original) => {
  const actual = await original<typeof import('./storyboard-references')>();
  return { ...actual, hydratePromptDocument: vi.fn(actual.hydratePromptDocument) };
});

const mocks = vi.hoisted(() => ({
  previewContinuation: vi.fn(),
  startContinuation: vi.fn(),
  querySubtitleEraseTasks: vi.fn(),
  queryEnhancements: vi.fn(),
  previewEnhancement: vi.fn(),
  createEnhancement: vi.fn(),
  createSubtitleEraseTask: vi.fn(),
  retrySubtitleEraseTask: vi.fn(),
  locationSearch: '',
  startUpload: vi.fn(),
  bindImageUpload: vi.fn(),
  projectId: '1',
  outletContext: undefined as { project?: any } | undefined,
  queryProjectMetadata: vi.fn(),
  queryStoryboardEditorPage: vi.fn(),
  queryStoryboardEpisodeDetails: vi.fn(),
  queryStoryboardGenerationResult: vi.fn(),
  queryProject: vi.fn(),
  queryProjectAiModels: vi.fn(),
  queryProjectAiConfig: vi.fn(),
  queryScriptWorkspace: vi.fn(),
  queryScriptPageWorkspace: vi.fn(),
  queryAssetSettingsSummary: vi.fn(),
  queryAssetVisualWorkspace: vi.fn(),
  queryAssetVisualStatuses: vi.fn(),
  queryStoryboardWorkspace: vi.fn(),
  queryStoryboardMedia: vi.fn(),
  queryAiImageTasks: vi.fn(),
  queryAiImageTask: vi.fn(),
  queryAiImageResults: vi.fn(),
  selectAiImageResult: vi.fn(),
  createAiImageTask: vi.fn(),
  regenerateAiImageTask: vi.fn(),
  cancelAiImageTask: vi.fn(),
  queryAiVideoTasks: vi.fn(),
  queryAiVideoResults: vi.fn(),
  bindAiVideoResultToStoryboard: vi.fn(),
  queryAiVoiceTasks: vi.fn(),
  createAiVoiceTask: vi.fn(),
  saveStoryboardVideoSettings: vi.fn(),
  createAiVideoTask: vi.fn(),
  confirmPointEstimates: vi.fn(),
  confirmMissingImages: vi.fn(),
  cancelAiVideoTask: vi.fn(),
  regenerateAiVideoTask: vi.fn(),
  replaceStoryboardAssetReferences: vi.fn(),
  createAssetImageBatch: vi.fn(),
  updateVisualVariant: vi.fn(),
  createStoryboard: vi.fn(),
  insertStoryboard: vi.fn(),
  updateStoryboard: vi.fn(),
  deleteStoryboard: vi.fn(),
  breakdownStoryboards: vi.fn(),
  createStoryboardBatch: vi.fn(),
  queryStoryboardBatch: vi.fn(),
  queryLatestStoryboardBatch: vi.fn(),
  pollExecution: vi.fn(),
  pollVideoTask: vi.fn(),
  successMessage: vi.fn(),
  errorMessage: vi.fn(),
  warningMessage: vi.fn(),
  cancelExecution: vi.fn(),
  retryExecution: vi.fn(),
}));

vi.mock('./video-continuation-run-service', () => ({ videoContinuationRunApi: () => ({
  latest: async () => ({ data: null }),
  availability: async () => ({ data: { available: true, canStart: true } }),
  preview: mocks.previewContinuation, start: mocks.startContinuation,
}) }));

async function startEpisode() {
  fireEvent.click(screen.getByRole('button', { name: /生.*本集分镜提示词/ }));
  await screen.findByText(/预计积分：8/);
  fireEvent.click(screen.getByRole('button', { name: '开始解析' }));
}

vi.mock('@umijs/max', () => ({
  useModel: () => ({ initialState: { currentUser: { userid: '1' }, currentTenantId: 1 } }),
  request: vi.fn(async (url: string, params?: any) => {
    if(url.endsWith('/storyboards/scope')) return {data:{scriptVersionId:1,episodes:[1,2,3].map(episodeNo=>({episodeNo,id:1000+episodeNo,existing:true}))}};
    if(url.endsWith('/storyboards/preview')) return {data:{...params.data,revision:'confirmed'}};
    if (url.endsWith('/video-continuation')) return { data: { enabled: false, sourceResultId: null, keepAudio: false, available: false } };
    if (url.endsWith('/video-continuation/sources')) return { data: [] };
    throw new Error(`Unexpected request: ${url}`);
  }),
  history: {
    push: vi.fn(),
  },
  useParams: () => ({ id: mocks.projectId }),
  useOutletContext: () => mocks.outletContext,
  useLocation: () => ({ search: mocks.locationSearch }),
}));

vi.mock('@/services/mediaUpload', () => ({ startMediaUpload: mocks.startUpload }));
vi.mock('./storyboard-image-upload', () => ({ bindStoryboardImageUpload: mocks.bindImageUpload }));

vi.mock('@/services/point-estimate', async (original) => ({
  ...await original<typeof import('@/services/point-estimate')>(),
  confirmPointEstimates: mocks.confirmPointEstimates,
  fetchPointEstimate: vi.fn(async()=>({estimatedPoints:8,sufficient:true})),
}));

vi.mock('@/services/account-team/project', () => ({
  queryProject: mocks.queryProject,
  queryProjectMetadata: mocks.queryProjectMetadata,
}));

vi.mock('./ai-config/service', () => ({
  personalAi: async()=>({data:{
    skills:[{code:'V2',name:'分镜技能2.0'}],effective:{skill:'V2',textModelId:9,videoModelId:10},
    models:{textModels:[{id:9,name:'文本模型9'}],videoModels:[{id:10,name:'视频模型10'}],imageModels:[],audioModels:[]},
  }}),
  queryProjectAiModels: mocks.queryProjectAiModels,
  queryProjectAiConfig: mocks.queryProjectAiConfig,
}));

vi.mock('./video-task-polling', () => ({ pollVideoTask: mocks.pollVideoTask }));

vi.mock('@/services/ai-execution/task', () => ({
  aiExecutionTaskService: {
    poll: mocks.pollExecution,
    cancel: mocks.cancelExecution,
    retry: mocks.retryExecution,
  },
}));

vi.mock('@/components/AiExecutionStatus', () => ({
  default: ({ task, onCancel, onRetry }: any) => (
    <span>
      execution:{task.status}
      {onCancel ? (
        <button
          type="button"
          aria-label={`execution-cancel-${task.id}`}
          onClick={onCancel}
        />
      ) : null}
      {onRetry ? (
        <button
          type="button"
          aria-label={`execution-retry-${task.id}`}
          onClick={onRetry}
        />
      ) : null}
    </span>
  ),
}));

vi.mock('./video-enhance-service', () => ({
  queryEnhancements: mocks.queryEnhancements,
  previewEnhancement: mocks.previewEnhancement,
  createEnhancement: mocks.createEnhancement,
  retryEnhancement: vi.fn(),
}));
vi.mock('./subtitle-erase-service', () => ({
  querySubtitleEraseTasks: mocks.querySubtitleEraseTasks,
  createSubtitleEraseTask: mocks.createSubtitleEraseTask,
  retrySubtitleEraseTask: mocks.retrySubtitleEraseTask,
  subtitleEraseSource: (project: number, result: number) => `/api/projects/${project}/ai-video-results/${result}/playback`,
  isEraseActive: (task: { status: string }) => ['PENDING', 'RUNNING'].includes(task.status),
}));

vi.mock('./service', () => ({
  queryScriptPageWorkspace: mocks.queryScriptPageWorkspace,
  queryAssetSettingsSummary: mocks.queryAssetSettingsSummary,
  queryAssetVisualWorkspace: mocks.queryAssetVisualWorkspace,
  queryAssetVisualStatuses: mocks.queryAssetVisualStatuses,
  queryStoryboardWorkspace: mocks.queryStoryboardWorkspace,
  queryStoryboardEditorPage: mocks.queryStoryboardEditorPage,
  queryStoryboardEpisodeDetails: mocks.queryStoryboardEpisodeDetails,
  queryStoryboardGenerationResult: mocks.queryStoryboardGenerationResult,
  queryStoryboardMedia: mocks.queryStoryboardMedia,
  queryAiImageTasks: mocks.queryAiImageTasks,
  queryAiImageTask: mocks.queryAiImageTask,
  queryAiImageResults: mocks.queryAiImageResults,
  selectAiImageResult: mocks.selectAiImageResult,
  createAiImageTask: mocks.createAiImageTask,
  regenerateAiImageTask: mocks.regenerateAiImageTask,
  cancelAiImageTask: mocks.cancelAiImageTask,
  queryAiVideoTasks: mocks.queryAiVideoTasks,
  queryAiVideoResults: mocks.queryAiVideoResults,
  bindAiVideoResultToStoryboard: mocks.bindAiVideoResultToStoryboard,
  queryAiVoiceTasks: mocks.queryAiVoiceTasks,
  createAiVoiceTask: mocks.createAiVoiceTask,
  saveStoryboardVideoSettings: mocks.saveStoryboardVideoSettings,
  createAiVideoTask: mocks.createAiVideoTask,
  cancelAiVideoTask: mocks.cancelAiVideoTask,
  regenerateAiVideoTask: mocks.regenerateAiVideoTask,
  replaceStoryboardAssetReferences: mocks.replaceStoryboardAssetReferences,
  createAssetImageBatch: mocks.createAssetImageBatch,
  updateVisualVariant: mocks.updateVisualVariant,
  createStoryboard: mocks.createStoryboard,
  insertStoryboard: mocks.insertStoryboard,
  updateStoryboard: mocks.updateStoryboard,
  deleteStoryboard: mocks.deleteStoryboard,
  breakdownStoryboards: mocks.breakdownStoryboards,
  createStoryboardBatch: mocks.createStoryboardBatch,
  queryStoryboardBatch: mocks.queryStoryboardBatch,
  queryLatestStoryboardBatch: mocks.queryLatestStoryboardBatch,
}));

vi.mock('@/pages/asset-library/audio-service', () => ({
  queryStoryboardCharacterVoice: vi.fn().mockResolvedValue({ success: true, data: { audio: null, overridden: false } }),
}));

vi.mock('./ShotProductionWorkspace', () => ({
  default: () => null,
}));

vi.mock('@ant-design/icons', () => ({
  PauseOutlined: () => <span aria-hidden>pause</span>,
  CalculatorOutlined: () => <span aria-hidden>calculator</span>,
  AppstoreOutlined: () => <span>appstore</span>,
  ArrowDownOutlined: () => <span>down</span>,
  ArrowUpOutlined: () => <span>up</span>,
  ArrowLeftOutlined: () => <span>back</span>,
  AudioOutlined: () => <span>audio</span>,
  BarsOutlined: () => <span>bars</span>,
  BulbOutlined: () => <span>bulb</span>,
  CheckCircleOutlined: () => <span>check</span>,
  CheckOutlined: () => <span>check</span>,
  CloseOutlined: () => <span>close</span>,
  CopyOutlined: () => <span>copy</span>,
  DeleteOutlined: () => <span>delete</span>,
  DownOutlined: () => <span>down</span>,
  EllipsisOutlined: () => <span>more</span>,
  EditOutlined: () => <span>edit</span>,
  ExpandOutlined: () => <span>expand</span>,
  FileTextOutlined: () => <span>file</span>,
  HolderOutlined: () => <span>holder</span>,
  InfoCircleOutlined: () => <span>info</span>,
  BookOutlined: () => <span>book</span>,
  MoreOutlined: () => <span>more</span>,
  PictureOutlined: () => <span>image</span>,
  PlusOutlined: () => <span>plus</span>,
  ReloadOutlined: () => <span>reload</span>,
  SettingOutlined: () => <span>setting</span>,
  SoundOutlined: () => <span>sound</span>,
  SearchOutlined: () => <span>search</span>,
  SplitCellsOutlined: () => <span>split</span>,
  PlayCircleOutlined: () => <span>play</span>,
  ThunderboltOutlined: () => <span>thunderbolt</span>,
  CommentOutlined: () => <span>comment</span>,
  LinkOutlined: () => <span>link</span>,
  DisconnectOutlined: () => <span>disconnect</span>,
  UploadOutlined: () => <span>upload</span>,
  VideoCameraOutlined: () => <span>video</span>,
}));

vi.mock('antd', async (original) => ({
  Radio: (await original<typeof import('antd')>()).Radio,
  Dropdown: (await original<typeof import('antd')>()).Dropdown,
  Segmented: (await original<typeof import('antd')>()).Segmented,
  App: {
    useApp: () => ({
      message: { error: mocks.errorMessage, success: mocks.successMessage, warning: mocks.warningMessage },
      modal: { confirm: mocks.confirmMissingImages },
    }),
  },
  Button: ({
    children,
    icon,
    onClick,
    block: _block,
    loading: _loading,
    ...rest
  }: any) => (
    <button type="button" onClick={onClick} {...rest}>
      {icon}
      {children}
    </button>
  ),
  Progress: ({ percent, 'aria-label': label }: any) => (
    <progress aria-label={label} value={percent} max={100} />
  ),
  Cascader: ({
    'aria-label': ariaLabel,
    options = [],
    value = [],
    onChange,
    allowClear: _allowClear,
    className: _className,
    classNames: _classNames,
    popupAlign: _popupAlign,
    popupRender: _popupRender,
    optionRender: _optionRender,
    displayRender: _displayRender,
    placeholder: _placeholder,
    showSearch: _showSearch,
    changeOnSelect = false,
    ...rest
  }: any) => {
    const flattened = options.flatMap((asset: any) => asset.children?.length
      ? [
          ...(changeOnSelect ? [{ label: asset.label, path: [asset.value] }] : []),
          ...asset.children.map((variant: any) => ({
          label: `${asset.label} / ${variant.label}`,
          path: [asset.value, variant.value],
          })),
        ]
      : [{ label: asset.label, path: [asset.value] }]);
    return (
      <select
        aria-label={ariaLabel}
        value={value.join(':')}
        onChange={(event) => {
          const selected = flattened.find((item: any) => item.path.join(':') === event.target.value);
          onChange?.(selected?.path || []);
        }}
        {...rest}
      >
        <option value="">请选择</option>
        {flattened.map((option: any) => (
          <option key={option.path.join(':')} value={option.path.join(':')}>
            {option.label}
          </option>
        ))}
      </select>
    );
  },
  Empty: ({ description }: any) => <div>{description || '暂无数据'}</div>,
  Flex: ({ children }: any) => <div>{children}</div>,
  Image: ({ alt, src }: any) => <img alt={alt} src={src} />,
  Checkbox: ({ children, checked, disabled, onChange, 'aria-label': ariaLabel }: any) => (
    <label><input type="checkbox" aria-label={ariaLabel} checked={checked} disabled={disabled} onChange={onChange} />{children}</label>
  ),
  Modal: ({ children, footer, onCancel, onOk, okText, open, title }: any) =>
    open ? (
      <div role="dialog" aria-label={title}>
        {children}
        {footer || <>
          <button type="button" onClick={onCancel}>取消</button>
          <button type="button" onClick={onOk}>{okText || '确定'}</button>
        </>}
      </div>
    ) : null,
  Popover: ({ children, content }: any) => (
    <div>
      {children}
      {createPortal(content, document.body)}
    </div>
  ),
  Pagination: ({ current, onChange }: any) => (
    <div>
      <button title="下一页" type="button" onClick={() => onChange(current + 1, 20)}>
        下一页
      </button>
      <button type="button" onClick={() => onChange(3, 20)}>跳到第3页</button>
    </div>
  ),
  Tooltip: ({ children }: any) => children,
  Input: {
    TextArea: ({ 'aria-label': ariaLabel, onBlur, onChange, readOnly, value }: any) => (
      <textarea
        aria-label={ariaLabel}
        readOnly={readOnly}
        onBlur={onBlur}
        onChange={onChange}
        value={value}
      />
    ),
  },
  InputNumber: ({ 'aria-label': ariaLabel, onChange, value, ...rest }: any) => (
    <input
      aria-label={ariaLabel}
      type="number"
      value={value}
      onChange={(event) => onChange?.(Number(event.target.value))}
      {...rest}
    />
  ),
  Select: ({
    'aria-label': ariaLabel,
    options = [],
    value,
    onChange,
    showSearch: _showSearch,
    allowClear: _allowClear,
    ...rest
  }: any) => (
    <select
      aria-label={ariaLabel}
      onChange={(event) => {
        const option = options.find((item: any) => String(item.value) === event.target.value);
        onChange?.(option?.value ?? event.target.value);
      }}
      value={value}
      {...rest}
    >
      {options.map((option: any) => (
        <option key={option.value} value={option.value}>
          {option.label}
        </option>
      ))}
    </select>
  ),
  Spin: ({ children }: any) => <div>{children}</div>,
  Switch: ({ 'aria-label': ariaLabel, checked, onChange }: any) => (
    <input
      aria-label={ariaLabel}
      checked={checked}
      type="checkbox"
      onChange={(event) => onChange?.(event.target.checked)}
    />
  ),
  Tag: ({ children }: any) => <span>{children}</span>,
  Tabs: ({ items = [] }: any) => (
    <div>
      {items.map((item: any) => (
        <section key={item.key}>{item.children}</section>
      ))}
    </div>
  ),
  Typography: {
    Paragraph: ({ children }: any) => <p>{children}</p>,
    Text: ({ children }: any) => <span>{children}</span>,
    Title: ({ children }: any) => <h2>{children}</h2>,
  },
}));

const setupWorkspaceResponse = (
  overrides?: Partial<{
    episodes: ScriptEpisode[];
    characters: any[];
    scenes: any[];
    props: any[];
    storyboards: any[];
    imageTasks: any[];
    videoTasks: any[];
    voiceTasks: any[];
  }>,
) => {
  const characters = Array.from({ length: 13 }, (_, index) => {
    const names = [
      '斌斌',
      '冯建业',
      '李慧',
      '刘凤英',
      '物业经理',
      '司机',
      '保安',
      '邻居阿姨',
      '护士',
      '保姆',
      '同学',
      '老师',
      '警察',
    ];
    const name = names[index];
    return {
      id: index + 1,
      name,
      roleType: index === 0 ? 'LEAD' : 'SUPPORTING',
      gender: index % 2 === 0 ? '男' : '女',
      ageRange: '常规',
      identity: `${name}身份`,
      personality: ['活泼', '好奇'],
      appearance: `${name}外观`,
      prompt: `${name}提示词`,
    };
  });
  const scenes = Array.from({ length: 21 }, (_, index) => ({
    id: index + 1,
    name:
      index === 0
        ? '停车场'
        : index === 1
          ? '小区广场'
          : `${['停车场', '后备箱内部', '小区广场', '新闻播音室'][index % 4]}${index + 1}`,
    sceneType: index % 2 === 0 ? '室外' : '室内',
    atmosphere: '日间',
    description: '场景描述',
    visualStyle: '写实',
    prompt: '场景提示词',
    visual:
      index === 0
        ? {
            variantCount: 2,
            variants: [],
            generationSummary: {},
            episodeBindings: [],
            resolvedImageUrl: '/episode-parking.png',
            resolvedImageSource: 'EPISODE_PREFERRED',
          }
        : undefined,
  }));
  const props = [
    {
      id: 1,
      name: '棒棒糖',
      propType: '食品',
      appearance: '棒棒糖',
      plotFunction: '道具',
      prompt: '棒棒糖提示词',
      visual: {
        variantCount: 1,
        variants: [],
        generationSummary: {},
        episodeBindings: [],
        resolvedImageUrl: '/legacy-candy.png',
        resolvedImageSource: 'LEGACY_FALLBACK',
      },
    },
    {
      id: 2,
      name: '灰色轿车后备箱',
      propType: '交通工具',
      appearance: '灰色轿车后备箱',
      plotFunction: '剧情道具',
      prompt: '后备箱提示词',
    },
    {
      id: 3,
      name: '拼图盒',
      propType: '玩具',
      appearance: '拼图盒',
      plotFunction: '玩具道具',
      prompt: '拼图盒提示词',
    },
    {
      id: 4,
      name: '玩具汽车',
      propType: '玩具',
      appearance: '玩具汽车',
      plotFunction: '玩具道具',
      prompt: '玩具汽车提示词',
    },
  ];
  const projectResponse = {
    data: {
      id: 1,
      name: '最危险的捉迷藏',
      code: 'DANGEROUS_HIDE_AND_SEEK',
      status: 'IN_PROGRESS',
      coverUrl: '/cover.png',
      aspectRatio: '16:9',
      videoResolution: '1080p',
      videoGenerateAudio: false,
      videoWatermark: true,
    },
  };
  mocks.queryProject.mockResolvedValue(projectResponse);
  mocks.queryProjectMetadata.mockResolvedValue(projectResponse);
  mocks.queryProjectAiModels.mockResolvedValue({
    data: {
      textModels: [],
      imageModels: [],
      videoModels: [
        {
          id: 10,
          name: 'Seedance 2.0 Standard',
          constraints: {
            duration: { min: 4, max: 15, intelligent: true },
            resolutions: ['480p', '720p', '1080p', '4k'],
          },
        },
        {
          id: 11,
          name: 'Seedance 2.0 Fast',
          constraints: {
            duration: { min: 4, max: 15, intelligent: true },
            resolutions: ['480p', '720p'],
          },
        },
      ],
      audioModels: [],
    },
  });
  mocks.queryProjectAiConfig.mockResolvedValue({
    data: { projectId: 1, videoModelId: 10 },
  });
  const workspaceData = {
      script: {
        id: 11,
        projectId: 1,
        title: '最危险的捉迷藏',
        sourceType: 'AI_GENERATE',
        content:
          '剧本正文\n\n1. 第一集\n2. 第二集\n人物：斌斌、冯建业、李慧、刘凤英、物业经理、司机',
        status: 'CONFIRMED',
      },
      characters: overrides?.characters ?? characters,
      scenes: overrides?.scenes ?? scenes,
      props: overrides?.props ?? props,
      episodes: overrides?.episodes ?? [
        { episodeId: 1001, episodeNo: 1, title: '致命捉迷藏', content: '第一集正文', summary: '第一集概要' },
        { episodeId: 1002, episodeNo: 2, title: '夜色警报', content: '第二集正文', summary: '第二集概要' },
      ],
      storyboards: overrides?.storyboards ?? [
        {
          id: 101,
          shotNo: 1,
          episodeNo: 1,
          shotType: '远景',
          visualDescription: '停车场内灰色轿车停在车位内，车主背影走远。',
          characters: '李慧',
          scene: '停车场',
          props: '灰色轿车后备箱',
          dialogue:
            '李慧VO: “停车场，灰色轿车的车主卸下货物，忘记关上后备箱。”',
          durationSeconds: 5,
          imagePrompt: '停车场首帧提示词',
          videoPrompt: '画风：写实都市。镜头1 1s 远景摇镜停车场内灰色轿车。',
          firstFrameUrl: 'https://example.com/shot-101-first.png',
          firstFrameThumbnailUrl: '/shot-101-first-thumb.png',
          currentVideoUrl: 'https://example.com/shot-101.mp4',
        },
        {
          id: 102,
          shotNo: 2,
          episodeNo: 1,
          shotType: '中景',
          visualDescription: '斌斌在小区寻找可以躲藏的地方。',
          characters: '斌斌',
          scene: '小区广场',
          props: '',
          dialogue: '斌斌VO: “这时，我儿子在找捉迷藏可以躲藏的地方。”',
          durationSeconds: 4,
          imagePrompt: '小区首帧提示词',
          videoPrompt: '镜头2 4s 中景固定镜头斌斌跑过。',
          firstFrameUrl: 'https://example.com/shot-102-first.png',
          firstFrameThumbnailUrl: '/shot-102-first-thumb.png',
          currentVideoUrl: null,
        },
        {
          id: 201,
          shotNo: 1,
          episodeNo: 2,
          shotType: '特写',
          visualDescription: '夜色中楼道灯忽明忽暗。',
          characters: '冯建业',
          scene: '楼道',
          props: '手机',
          dialogue: '冯建业: “别出声。”',
          durationSeconds: 4,
          imagePrompt: '楼道首帧提示词',
          videoPrompt: '镜头1 4s 夜色楼道压迫感。',
          firstFrameUrl: 'https://example.com/shot-201-first.png',
          firstFrameThumbnailUrl: '/shot-201-first-thumb.png',
          currentVideoUrl: null,
        },
      ],
  };
  mocks.queryScriptWorkspace.mockResolvedValue({ data: workspaceData });
  mocks.queryScriptPageWorkspace.mockResolvedValue({
    data: {
      script: workspaceData.script,
      versions: [],
      episodes: workspaceData.episodes,
      analysis: null,
      globalUnderstanding: null,
    },
  });
  mocks.queryAssetSettingsSummary.mockResolvedValue({
    data: { characters: workspaceData.characters, scenes: workspaceData.scenes, props: workspaceData.props },
  });
  mocks.queryStoryboardEpisodeDetails.mockImplementation(async (_projectId: number, episodeId: number) => ({
    data: { ...workspaceData.episodes.find((episode) => episode.episodeId === episodeId), content: null },
  }));
  mocks.queryStoryboardEditorPage.mockResolvedValue({
    data: {
      episodes: workspaceData.episodes.map((episode) => ({ ...episode, content: null, formalSummary: null, summary: null })),
      episodeNo: 1, current: 1, pageSize: 20, total: workspaceData.storyboards.length, storyboards: workspaceData.storyboards,
    },
  });
  mocks.queryStoryboardWorkspace.mockResolvedValue({
    data: { episodes: workspaceData.episodes, episodeNo: 1, current: 1, pageSize: 20, total: workspaceData.storyboards.length, storyboards: workspaceData.storyboards },
  });
  mocks.queryAiImageTasks.mockResolvedValue({
    data: overrides?.imageTasks ?? [
      {
        id: 101,
        projectId: 1,
        taskType: 'CHARACTER',
        targetType: 'CHARACTER',
        targetId: 1,
        modelId: 1,
        providerCode: 'mock',
        model: 'mock',
        prompt: 'child',
        referenceImages: [],
        aspectRatio: '3:4',
        imageCount: 4,
        status: 'SUCCESS',
        createdBy: 1,
        results: [
          {
            id: 11,
            taskId: 101,
            targetType: 'CHARACTER',
            targetId: 1,
            imageUrl: 'https://example.com/character-1.png',
            thumbnailUrl: 'https://example.com/character-1-thumb.png',
            selected: true,
            status: 'SUCCESS',
          },
        ],
      },
    ],
  });
  mocks.queryAiVideoTasks.mockResolvedValue({
    data: overrides?.videoTasks ?? [
      {
        id: 9001,
        projectId: 1,
        storyboardId: 101,
        modelId: 1,
        providerCode: 'doubao',
        model: 'Doubao-Seedance-2.5',
        prompt: '画风：写实都市。',
        firstFrameUrl: 'https://example.com/shot-101-first.png',
        durationSeconds: 5,
        aspectRatio: '9:16',
        resolution: '720p',
        status: 'SUCCEEDED',
        results: [
          {
            id: 9101,
            taskId: 9001,
            storyboardId: 101,
            videoUrl: 'https://example.com/shot-101.mp4',
            storagePath: 'shot-101.mp4',
            coverUrl: 'https://example.com/shot-101-cover.png',
            isSelected: true,
            status: 'SUCCEEDED',
          },
        ],
      },
    ],
  });
  mocks.queryAiVoiceTasks.mockResolvedValue({
    data: overrides?.voiceTasks ?? [],
  });
  mocks.queryStoryboardMedia.mockImplementation(async () => {
    const [images, videos, voices] = await Promise.all([
      mocks.queryAiImageTasks.getMockImplementation()?.(),
      mocks.queryAiVideoTasks.getMockImplementation()?.(),
      mocks.queryAiVoiceTasks.getMockImplementation()?.(),
    ]);
    const assetVisuals = await Promise.all([
      ...workspaceData.characters.map((asset: any) => ({ type: 'CHARACTER', asset })),
      ...workspaceData.scenes.map((asset: any) => ({ type: 'SCENE', asset })),
      ...workspaceData.props.map((asset: any) => ({ type: 'PROP', asset })),
    ].filter(({ asset }) => workspaceData.storyboards.some((shot: any) =>
      [shot.characters, shot.scene, shot.props].some((names) => names?.includes(asset.name))))
      .map(async ({ type, asset }) => ({ key: `${type}:${asset.id}`,
        visual: asset.visual?.variants.length ? asset.visual : (await mocks.queryAssetVisualWorkspace.getMockImplementation()?.(1, type, asset.id))?.data,
      })));
    return { data: { imageTasks: images?.data || [], videoTasks: videos?.data || [], voiceTasks: voices?.data || [], assetVisuals: assetVisuals.filter(({ visual }) => visual) } };
  });
  mocks.saveStoryboardVideoSettings.mockImplementation(async (_projectId, _storyboardId, values) => ({ data: values }));
  mocks.createAiVideoTask.mockResolvedValue({
    data: { id: 9002, storyboardId: 101, executionId: 7002, results: [] },
  });
  mocks.breakdownStoryboards.mockResolvedValue({
    data: { id: 7100, status: 'PENDING', progress: 0 },
  });
  mocks.queryLatestStoryboardBatch.mockResolvedValue({ data: null });
  mocks.createAiImageTask.mockResolvedValue({
    data: {
      id: 1200,
      projectId: 1,
      taskType: 'STORYBOARD_FIRST_FRAME',
      targetType: 'STORYBOARD',
      targetId: 101,
      prompt: '首帧提示词',
      aspectRatio: '9:16',
      imageCount: 1,
      status: 'PENDING',
      results: [],
    },
  });
  mocks.createStoryboard.mockImplementation((_projectId, values) =>
    Promise.resolve({
      data: {
        projectId: 1,
        script: null,
        versions: [],
        characters,
        scenes,
        props,
        storyboards: [
          ...((overrides?.storyboards ?? []) as any[]),
          {
            id: 999,
            shotNo: values.shotNo,
            episodeNo: values.episodeNo,
            shotType: values.shotType,
            visualDescription: values.visualDescription,
            characters: values.characters || '',
            scene: values.scene || '',
            props: values.props || '',
            dialogue: values.dialogue || '',
            durationSeconds: values.durationSeconds || 5,
            imagePrompt: values.imagePrompt || '',
            videoPrompt: values.videoPrompt || '',
            firstFrameUrl: null,
            currentVideoUrl: null,
          },
        ],
      },
    }),
  );
  mocks.updateStoryboard.mockImplementation(
    (_projectId, _storyboardId, values) =>
      Promise.resolve({
        data: {
          projectId: 1,
          script: null,
          versions: [],
          characters,
          scenes,
          props,
          storyboards: overrides?.storyboards ?? [],
          ...values,
        },
      }),
  );
  mocks.deleteStoryboard.mockResolvedValue({ data: {} });
};

const pendingImageStoryboard = () => ({
  id: 301, shotNo: 1, episodeNo: 1, visualDescription: '王大山在卧室', durationSeconds: 11,
  videoPrompt: '王大山在卧室',
  promptDocument: { version: 2, nodes: [
    { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 4422,
      variantId: 4422, assetType: 'CHARACTER', assetId: 810, displayName: '王大山', bindingSource: 'FORMAL' },
    { type: 'text', text: '在卧室' },
  ] },
  assetReferences: [{ assetType: 'CHARACTER', assetId: 810, variantId: 4422, sourceName: '王大山',
    referenceRole: 'VISIBLE', sortOrder: 0, resolutionStatus: 'ASSET_PENDING', sourceType: 'AI', lockedByUser: false }],
});

const blurAndSavePrompt = async (editor: HTMLElement) => {
  vi.useFakeTimers();
  try {
    fireEvent.blur(editor);
    await act(async () => { await vi.advanceTimersByTimeAsync(2500); });
  } finally {
    vi.useRealTimers();
  }
};

describe('ProductionWorkbench script page', () => {
  afterEach(async () => {
    await act(async () => { cleanup(); });
    vi.unstubAllGlobals();
  });
  it('keeps draft card identity stable after persistence and resolves default variant images', () => {
    const draft = {
      clientKey: 'draft-local-1',
      assetType: 'CHARACTER',
      assetId: 1,
      variantId: null,
      imageUrl: '/old.png',
      referenceRole: 'VISIBLE',
      sortOrder: 0,
      resolutionStatus: 'ASSET_PENDING',
      sourceType: 'MANUAL',
      lockedByUser: true,
    } as any;
    const persisted = { ...draft, id: 99 };
    const asset = {
      id: 1,
      visual: {
        variants: [{ id: 11, primary: true, usable: true, currentImageUrl: '/new.png', currentImageThumbnailUrl: '/new-display.png' }],
      },
    } as any;

    expect(sortableIdFor(draft, 'CHARACTER', 0)).toBe(
      sortableIdFor(persisted, 'CHARACTER', 2),
    );
    expect(imageFor(draft, [asset])).toBe('/new-display.png');
  });

  it('preserves draft card keys when saved references are reordered by asset type', () => {
    const scene = {
      id: 10, assetType: 'SCENE', assetId: 4, variantId: 40, sourceName: '夜景',
      referenceRole: 'MAIN', sortOrder: 0, resolutionStatus: 'RESOLVED',
      sourceType: 'MANUAL', lockedByUser: true,
    } as any;
    const character = {
      clientKey: 'draft-character-1', assetType: 'CHARACTER', assetId: 2,
      variantId: null, sourceName: 'Serena', referenceRole: 'VISIBLE', sortOrder: 0,
      resolutionStatus: 'ASSET_PENDING', sourceType: 'MANUAL', lockedByUser: true,
    } as any;
    const savedCharacter = {
      ...character,
      id: 11,
      variantId: 20,
      clientKey: undefined,
    };

    const merged = preserveReferenceClientKeys(
      [scene, character],
      [savedCharacter, scene],
    ) as any[];

    expect(merged[0].clientKey).toBe('draft-character-1');
    expect(merged[1].clientKey).toBeUndefined();
  });

  beforeEach(() => {
    localStorage.clear();
  mocks.querySubtitleEraseTasks.mockResolvedValue([]);
  mocks.queryEnhancements.mockResolvedValue([]);
    mocks.confirmPointEstimates.mockResolvedValue({ estimatedPoints: 10 });
    mocks.locationSearch = '';
    mocks.projectId = '1';
    mocks.outletContext = undefined;
    vi.stubGlobal('IntersectionObserver', class {
      constructor(private callback: IntersectionObserverCallback) {}
      observe() {
        this.callback(
          [{ isIntersecting: true }] as IntersectionObserverEntry[],
          this as unknown as IntersectionObserver,
        );
      }
      disconnect() {}
    });
    vi.clearAllMocks();
    mocks.confirmMissingImages.mockReset();
    mocks.confirmMissingImages.mockImplementation((options: any) => {
      if (String(options.title).startsWith('重新解析第')) options.onOk();
    });
    mocks.pollVideoTask.mockImplementation(async (id) => ({ id, status: 'SUCCEEDED' }));
    localStorage.setItem('currentTenantId', '1');
    mocks.queryAiImageResults.mockResolvedValue({
      data: { data: [], current: 1, pageSize: 20, total: 0 },
    });
    mocks.queryAiVideoResults.mockResolvedValue({
      data: { data: [], current: 1, pageSize: 20, total: 0 },
    });
    mocks.pollExecution.mockImplementation(
      async (
        _tenantId: number,
        executionId: number,
        onUpdate?: (task: any) => void,
      ) => {
        const task = { id: executionId, status: 'SUCCEEDED', progress: 100 };
        onUpdate?.(task);
        return task;
      },
    );
    mocks.queryStoryboardGenerationResult.mockResolvedValue({ data: null });
    mocks.cancelAiVideoTask.mockResolvedValue({
      data: { id: 9003, status: 'CANCELED' },
    });
    mocks.regenerateAiVideoTask.mockResolvedValue({
      data: { id: 9004, executionId: 7004 },
    });
    mocks.createAiVoiceTask.mockResolvedValue({
      data: { id: 9200, storyboardId: 101, status: 'PENDING', results: [] },
    });
    mocks.replaceStoryboardAssetReferences.mockImplementation(
      async (_projectId: number, _storyboardId: number, references: any[]) => ({
        data: references.map((reference, index) => ({
          ...reference,
          id: 5000 + index,
          resolutionStatus: reference.variantId ? 'RESOLVED' : 'ASSET_PENDING',
          sourceType: 'MANUAL',
          lockedByUser: true,
        })),
      }),
    );
    mocks.createAssetImageBatch.mockResolvedValue({ data: { id: 8800 } });
    setupWorkspaceResponse();
    mocks.queryAssetVisualWorkspace.mockResolvedValue({ data: { variants: [], episodeBindings: [] } });
    mocks.queryAssetVisualStatuses.mockImplementation(async (_project, ids: number[]) => ({ data: ids.map(variantId => ({
      variantId, available: true, generationStatus: 'GENERATING', displayReady: false,
    })) }));
  });

  it('uses parent project metadata without a duplicate project request, including while parent is pending', async () => {
    mocks.outletContext = { project: undefined };
    const { rerender } = render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    expect(mocks.queryProjectMetadata).not.toHaveBeenCalled();
    expect(mocks.queryProject).not.toHaveBeenCalled();
    mocks.outletContext = { project: { id: 1, aspectRatio: '16:9', videoResolution: '1080p' } };
    rerender(<ProductionWorkbench />);
    await waitFor(() => expect(screen.getAllByRole('button', { name: /视频参数/ })[0]).toHaveTextContent('1080p'));
    expect(mocks.queryProjectMetadata).not.toHaveBeenCalled();
  });

  it('loads standalone metadata and focused cards while episode details and AI config are pending', async () => {
    mocks.queryStoryboardEpisodeDetails.mockReturnValue(new Promise(() => {}));
    mocks.queryProjectAiConfig.mockReturnValue(new Promise(() => {}));
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    await waitFor(() => expect(mocks.queryStoryboardEpisodeDetails).toHaveBeenCalledWith(1, 1001, expect.any(AbortSignal)));
    expect(mocks.queryProjectMetadata).toHaveBeenCalledWith(1);
    expect(mocks.queryProject).not.toHaveBeenCalled();
    expect(screen.getAllByDisplayValue(/停车场，灰色轿车的车主卸下货物/).length).toBeGreaterThan(0);
    await waitFor(() => expect(screen.getAllByText('Seedance 2.0 Standard').length).toBeGreaterThan(0));
    expect(screen.getByText('暂无本集概要')).toBeInTheDocument();
  });

  it.each([11, undefined])('waits for config before selecting configured or fallback model %s', async (configuredModelId) => {
    let resolveConfig!: (value: any) => void;
    mocks.queryProjectAiConfig.mockReturnValue(new Promise((resolve) => { resolveConfig = resolve; }));
    render(<ProductionWorkbench />);
    await within(await screen.findByRole('combobox', { name: '分镜1视频生成模型' })).findByRole('option', { name: 'Seedance 2.0 Fast' });
    await screen.findByLabelText('分镜1视频提示词');
    expect(screen.getAllByText('未配置视频模型').length).toBeGreaterThan(0);
    await act(async () => fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' })));
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    await act(async () => resolveConfig({ data: { projectId: 1, videoModelId: configuredModelId } }));
    await waitFor(() => expect(screen.getByRole('combobox', { name: '分镜1视频生成模型' })).toHaveValue(String(configuredModelId || 10)));
    await act(async()=>fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' })));
    if(configuredModelId===11) expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    else await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1,
      expect.objectContaining({ modelId: 10 }), true));
  });

  it('waits for the model catalog when config resolves first', async () => {
    const catalog = await mocks.queryProjectAiModels();
    let resolveCatalog!: (value: any) => void;
    mocks.queryProjectAiModels.mockReturnValue(new Promise((resolve) => { resolveCatalog = resolve; }));
    mocks.queryProjectAiConfig.mockResolvedValue({ data: { projectId: 1, videoModelId: 11 } });
    render(<ProductionWorkbench />);
    await screen.findByLabelText('分镜1视频提示词');
    await act(async () => fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' })));
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    await act(async () => resolveCatalog(catalog));
    await waitFor(() => expect(screen.getByRole('combobox', { name: '分镜1视频生成模型' })).toHaveValue('11'));
  });

  it('switches models without changing shared settings when config arrives late', async () => {
    let resolveConfig!: (value: any) => void;
    mocks.queryProjectAiConfig.mockReturnValue(new Promise((resolve) => { resolveConfig = resolve; }));
    render(<ProductionWorkbench />);
    await within(await screen.findByRole('combobox', { name: '分镜1视频生成模型' })).findByRole('option', { name: 'Seedance 2.0 Fast' });
    await screen.findByLabelText('分镜1视频提示词');
    fireEvent.change(screen.getByRole('combobox', { name: '分镜1视频生成模型' }), { target: { value: '11' } });
    await waitFor(() => expect(screen.getAllByRole('button', { name: /视频参数/ })[0]).toHaveTextContent('1080p'));
    await act(async () => resolveConfig({ data: { projectId: 1, videoModelId: 10 } }));
    expect(screen.getByRole('combobox', { name: '分镜1视频生成模型' })).toHaveValue('11');
    await act(async()=>fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' })));
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
  });

  it('resets explicit model selection on project switch and ignores the old project config', async () => {
    let resolveOldConfig!: (value: any) => void;
    mocks.queryProjectAiConfig.mockImplementation((projectId: number) => projectId === 1
      ? new Promise((resolve) => { resolveOldConfig = resolve; })
      : Promise.resolve({ data: { projectId: 2, videoModelId: 10 } }));
    const { rerender } = render(<ProductionWorkbench />);
    await within(await screen.findByRole('combobox', { name: '分镜1视频生成模型' })).findByRole('option', { name: 'Seedance 2.0 Fast' });
    fireEvent.change(screen.getByRole('combobox', { name: '分镜1视频生成模型' }), { target: { value: '11' } });
    mocks.projectId = '2';
    rerender(<ProductionWorkbench />);
    await waitFor(() => expect(screen.getByRole('combobox', { name: '分镜1视频生成模型' })).toHaveValue('10'));
    await act(async () => resolveOldConfig({ data: { projectId: 1, videoModelId: 11 } }));
    expect(screen.getByRole('combobox', { name: '分镜1视频生成模型' })).toHaveValue('10');
    fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' }));
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledWith(2,
      expect.objectContaining({ modelId: 10 }), true));
  });

  it('updates card estimates when model IDs change despite identical model names', async () => {
    const catalog = await mocks.queryProjectAiModels();
    mocks.queryProjectAiModels.mockResolvedValue({ data: { ...catalog.data,
      videoModels: [10, 11].map(id => ({ ...catalog.data.videoModels[0], id, name: '同名模型' })),
    } });
    render(<ProductionWorkbench />);
    await screen.findByRole('button', { name: '生成分镜1视频' });
    await screen.findAllByRole('option', { name: '同名模型' });
    recordedPointEstimates().length = 0;
    fireEvent.change(screen.getByRole('combobox', { name: '分镜1视频生成模型' }), { target: { value: '11' } });
    const operations = recordedPointEstimates().flatMap(call => call.operations || []);
    expect(operations.filter(operation => operation.url === '/api/projects/1/ai-video-tasks').at(-1)?.data)
      .toEqual(expect.objectContaining({ modelId: 11 }));
  });

  it('updates card estimates when shared project aspect ratio changes', async () => {
    mocks.outletContext = { project: { id: 1, aspectRatio: '16:9' } };
    const view = render(<ProductionWorkbench />);
    await screen.findByRole('button', { name: '生成分镜1视频' });
    await act(async () => {});
    recordedPointEstimates().length = 0;
    mocks.outletContext = { project: { id: 1, aspectRatio: '9:16' } };
    view.rerender(<ProductionWorkbench />);
    const operations = recordedPointEstimates().flatMap(call => call.operations || []);
    expect(operations.filter(operation => operation.url === '/api/projects/1/ai-video-tasks').at(-1)?.data)
      .toEqual(expect.objectContaining({ aspectRatio: '9:16' }));
  });

  it('keeps editing available when current episode details fail', async () => {
    mocks.queryStoryboardEpisodeDetails.mockRejectedValue(new Error('summary unavailable'));
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    expect(screen.getByText('暂无本集概要')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重新加载分镜' })).not.toBeInTheDocument();
  });

  it('ignores episode details that finish after switching to another episode', async () => {
    let resolveFirst!: (value: any) => void;
    mocks.queryStoryboardEpisodeDetails.mockImplementation((_projectId: number, episodeId: number) => episodeId === 1001
      ? new Promise((resolve) => { resolveFirst = resolve; })
      : Promise.resolve({ data: { episodeId: 1002, episodeNo: 2, title: '夜色警报', summary: '当前第二集概要' } }));
    render(<ProductionWorkbench />);
    await waitFor(() => expect(resolveFirst).toBeDefined());
    fireEvent.click(screen.getByRole('button', { name: '2' }));
    await screen.findByText('当前第二集概要');
    await act(async () => resolveFirst({ data: { episodeId: 1001, episodeNo: 1, summary: '过期概要' } }));
    expect(screen.queryByText('过期概要')).not.toBeInTheDocument();
    expect(screen.getByText('当前第二集概要')).toBeInTheDocument();
  });

  it('ignores episode details that finish after navigating to another project', async () => {
    let resolveFirst!: (value: any) => void;
    mocks.queryStoryboardEpisodeDetails.mockImplementation((projectId: number) => projectId === 1
      ? new Promise((resolve) => { resolveFirst = resolve; })
      : Promise.resolve({ data: { episodeId: 1001, episodeNo: 1, title: '新项目第一集', summary: '新项目概要' } }));
    const { rerender } = render(<ProductionWorkbench />);
    await waitFor(() => expect(resolveFirst).toBeDefined());
    mocks.projectId = '2';
    rerender(<ProductionWorkbench />);
    await screen.findByText('新项目概要');
    await act(async () => resolveFirst({ data: { episodeId: 1001, episodeNo: 1, summary: '旧项目概要' } }));
    expect(screen.queryByText('旧项目概要')).not.toBeInTheDocument();
    expect(screen.getByText('新项目概要')).toBeInTheDocument();
  });

  it('initially mounts only the first two of twenty editors while keeping every jump target', async () => {
    vi.stubGlobal('IntersectionObserver', class {
      observe() {}
      disconnect() {}
    });
    const response = await mocks.queryStoryboardEditorPage();
    setupWorkspaceResponse({ storyboards: Array.from({ length: 20 }, (_, index) => ({
      ...response.data.storyboards[0], id: 301 + index, shotNo: index + 1,
    })) });
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    expect(screen.getByText('分镜2')).toBeInTheDocument();
    expect(screen.queryByText('分镜3')).not.toBeInTheDocument();
    expect(screen.getAllByLabelText(/分镜\d+视频提示词/)).toHaveLength(2);
    for (let index = 0; index < 20; index += 1) {
      expect(document.getElementById(`storyboard-${301 + index}`)).toBeInTheDocument();
    }
  });

  it('retains unsaved script drafts across episode navigation', async () => {
    render(<ProductionWorkbench />);
    const script = await screen.findByLabelText('分镜1剧本原文');
    fireEvent.change(script, { target: { value: '尚未保存的分镜原文' } });
    fireEvent.click(screen.getByRole('button', { name: '2' }));
    await screen.findByText('第二集概要');
    fireEvent.click(screen.getByRole('button', { name: '1' }));
    await screen.findByText('第一集概要');
    expect(await screen.findByLabelText('分镜1剧本原文')).toHaveValue('尚未保存的分镜原文');
  });

  it('refreshes generated cards without waiting for refreshed asset summaries', async () => {
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    const response = await mocks.queryStoryboardEditorPage();
    mocks.queryStoryboardEditorPage.mockResolvedValue({ data: { ...response.data, storyboards: [{
      ...response.data.storyboards[0], id: 301, visualDescription: '新生成的分镜正文',
    }] } });
    mocks.queryAssetSettingsSummary.mockReturnValue(new Promise(() => {}));
    await startEpisode();
    await waitFor(() => expect((screen.getByLabelText('分镜1剧本原文') as HTMLTextAreaElement).value).toContain('新生成的分镜正文'));
  });

  it('does not reparse until scope confirmation and submits only the confirmed episode', async () => {
    mocks.confirmMissingImages.mockImplementationOnce(() => undefined);
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    await startEpisode();
    expect(mocks.breakdownStoryboards).not.toHaveBeenCalled();
    const confirmation = mocks.confirmMissingImages.mock.calls[0]?.[0];
    expect(confirmation).toBeDefined();
    await act(async () => confirmation.onOk());
    expect(confirmation.content).toContain('覆盖已保存的人工修改');
    expect(confirmation.okButtonProps).toEqual({ danger: true });
    await waitFor(() => expect(mocks.breakdownStoryboards).toHaveBeenCalledWith(1, { episodeId: 1001, overwritePrompts: true, options:expect.objectContaining({revision:'confirmed'}) }));
  });

  it('cancels episode reparse without submitting a generation task', async () => {
    mocks.confirmMissingImages.mockImplementationOnce(() => undefined);
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    await startEpisode();
    const confirmation = mocks.confirmMissingImages.mock.calls[0]?.[0];
    expect(confirmation).toBeDefined();
    await act(async () => confirmation.onCancel());
    expect(mocks.breakdownStoryboards).not.toHaveBeenCalled();
  });

  it('does not submit a stale reparse confirmation after changing project', async () => {
    mocks.confirmMissingImages.mockImplementationOnce(() => undefined);
    const { rerender } = render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    await startEpisode();
    const confirmation = mocks.confirmMissingImages.mock.calls[0]?.[0];
    expect(confirmation).toBeDefined();
    mocks.projectId = '2';
    rerender(<ProductionWorkbench />);
    await act(async () => confirmation.onOk());
    expect(mocks.breakdownStoryboards).not.toHaveBeenCalled();
  });

  it('replaces saved prompt drafts with newly generated content', async () => {
    render(<ProductionWorkbench />);
    const editor = await screen.findByLabelText('分镜1视频提示词');
    editor.textContent = '已经保存的提示词';
    fireEvent.input(editor);
    await blurAndSavePrompt(editor);
    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101,
      expect.objectContaining({ videoPrompt: expect.stringContaining('已经保存的提示词') })));
    const response = await mocks.queryStoryboardEditorPage();
    mocks.queryStoryboardEditorPage.mockResolvedValue({ data: { ...response.data, storyboards: [{
      ...response.data.storyboards[0], videoPrompt: '重新生成的提示词',
      promptDocument: { version: 2, nodes: [{ type: 'text', text: '重新生成的提示词' }] },
    }] } });
    await startEpisode();
    await waitFor(() => expect(screen.getByLabelText('分镜1视频提示词')).toHaveTextContent('重新生成的提示词'));
  });

  it('opens and focuses the episode page targeted by the video workbench', async () => {
    mocks.locationSearch = '?episodeNo=2&current=2&storyboardId=201';
    const response = await mocks.queryStoryboardEditorPage();
    mocks.queryStoryboardEditorPage.mockResolvedValue({ data: {
      ...response.data, episodeNo: 2, current: 2, total: 21,
      storyboards: response.data.storyboards.filter((shot: any) => shot.id === 201),
    } });
    render(<ProductionWorkbench />);
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(1, { episodeNo: 2, current: 2, pageSize: 20, storyboardId: 201 }));
    await waitFor(() => expect(document.getElementById('storyboard-201')).toHaveFocus());
    expect(screen.getByText('第 2 / 2 页，共 21 个镜头')).toBeInTheDocument();
  });

  it('focuses a deep-link target after the backend resolves its reordered episode number', async () => {
    mocks.locationSearch = '?episodeNo=1&current=2&storyboardId=201';
    const response = await mocks.queryStoryboardEditorPage();
    mocks.queryStoryboardEditorPage.mockResolvedValue({ data: {
      ...response.data, episodeNo: 2, current: 1, total: 1,
      storyboards: response.data.storyboards.filter((shot: any) => shot.id === 201),
    } });
    render(<ProductionWorkbench />);
    await waitFor(() => expect(document.getElementById('storyboard-201')).toHaveFocus());
  });

  it('forwards a deep-link shot only initially and uses the resolved page for subsequent paging', async () => {
    mocks.locationSearch = '?episodeNo=2&current=4&storyboardId=201';
    const response = await mocks.queryStoryboardEditorPage();
    mocks.queryStoryboardEditorPage.mockClear();
    mocks.queryStoryboardEditorPage.mockResolvedValue({ data: {
      ...response.data, episodeNo: 2, current: 2, total: 61,
      storyboards: response.data.storyboards.filter((shot: any) => shot.id === 201),
    } });
    render(<ProductionWorkbench />);
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(1, {
      episodeNo: 2, current: 4, pageSize: 20, storyboardId: 201,
    }));
    expect(await screen.findByText('第 2 / 4 页，共 61 个镜头')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '下一页' }));
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1, {
      episodeNo: 2, current: 3, pageSize: 20,
    }));
    await startEpisode();
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(3));
    expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1, { episodeNo: 2, current: 2, pageSize: 20 });
    expect(mocks.queryStoryboardWorkspace).not.toHaveBeenCalled();
  });

  it('keeps all-shot navigation and inline video history while focused editors mount lazily', async () => {
    vi.stubGlobal('IntersectionObserver', class { observe() {} disconnect() {} });
    const response = await mocks.queryStoryboardEditorPage();
    const navigation = Array.from({ length: 41 }, (_, index) => ({ id: 501 + index, shotNo: index + 1, hasVideo: index === 40 }));
    const shots = Array.from({ length: 20 }, (_, index) => ({ ...response.data.storyboards[0], id: 501 + index, shotNo: index + 1 }));
    mocks.queryStoryboardEditorPage.mockImplementation(async (_project, params) => ({ data: {
      ...response.data, current: params?.current || 1, total: 41, storyboardNavigation: navigation,
      storyboards: params?.current === 3 ? [{ ...shots[0], id: 541, shotNo: 41 }] : shots,
    } }));
    mocks.queryStoryboardMedia.mockResolvedValue({ data: {
      imageTasks: [], videoTasks: [], voiceTasks: [], assetVisuals: [],
      videoHistory: [{ storyboardId: 501, current: 1, pageSize: 20, total: 2, data: [
        { id: 900, taskId: 90, storyboardId: 501, videoUrl: '/old.mp4', status: 'ACTIVE', createdAt: '2026-01-01' },
        { id: 902, taskId: 92, storyboardId: 501, videoUrl: '/new.mp4', status: 'ACTIVE', createdAt: '2026-03-01' },
      ] }],
    } });
    render(<ProductionWorkbench />);
    await screen.findByRole('button', { name: '预览分镜1视频版本900' });
    expect(screen.getByRole('button', { name: '预览分镜1视频版本902' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '跳转到分镜41' })).toHaveAttribute('title', '分镜41 · 已有视频');
    expect(screen.getAllByLabelText(/分镜\d+视频提示词/)).toHaveLength(2);
    expect(document.getElementById('storyboard-520')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '跳转到分镜3' }));
    expect(await screen.findByRole('textbox', { name: '分镜3视频提示词' })).toBeInTheDocument();
    expect(document.getElementById('storyboard-503')).toHaveFocus();
    expect(mocks.queryStoryboardWorkspace).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '跳转到分镜41' }));
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1, { episodeNo: 1, current: 3, pageSize: 20 }));
    await waitFor(() => expect(document.getElementById('storyboard-541')).toHaveFocus());
    expect(screen.getByRole('textbox', { name: '分镜41视频提示词' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '跳转到分镜1' })).toBeInTheDocument();
  });

  it('preserves all-shot navigation when generation reloads the focused editor page', async () => {
    const response = await mocks.queryStoryboardEditorPage();
    render(<ProductionWorkbench />);
    await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    mocks.queryStoryboardEditorPage.mockResolvedValue({ data: { ...response.data,
      storyboardNavigation: [{ id: 101, shotNo: 1, hasVideo: false }, { id: 141, shotNo: 41, hasVideo: true }],
    } });
    await startEpisode();
    expect(await screen.findByRole('button', { name: '跳转到分镜41' })).toHaveAttribute('title', '分镜41 · 已有视频');
    expect(mocks.queryStoryboardWorkspace).not.toHaveBeenCalled();
  });

  it('navigates between storyboard cards and updates the position marker while scrolling', async () => {
    render(<ProductionWorkbench />);
    const secondMarker = await screen.findByRole('button', { name: '跳转到分镜2' });
    const firstMarker = screen.getByRole('button', { name: '跳转到分镜1' });
    const firstCard = document.getElementById('storyboard-101');
    const secondCard = document.getElementById('storyboard-102');
    if (!firstCard || !secondCard) throw new Error('Expected storyboard cards');
    const scrollIntoView = vi.fn();
    secondCard.scrollIntoView = scrollIntoView;
    fireEvent.click(secondMarker);
    expect(scrollIntoView).toHaveBeenCalledWith({ block: 'start', behavior: 'smooth' });
    expect(secondCard).toHaveFocus();
    expect(secondMarker).toHaveAttribute('aria-current', 'location');
    expect(firstMarker).toHaveAttribute('title', '分镜1 · 已有视频');
    expect(secondMarker).toHaveAttribute('title', '分镜2 · 未生成视频');
    vi.spyOn(firstCard, 'getBoundingClientRect').mockReturnValue({ top: -800, bottom: -10 } as DOMRect);
    vi.spyOn(secondCard, 'getBoundingClientRect').mockReturnValue({ top: 10, bottom: 800 } as DOMRect);
    fireEvent.scroll(screen.getByTestId('storyboard-workbench'));
    expect(secondMarker).toHaveAttribute('aria-current', 'location');
    vi.mocked(firstCard.getBoundingClientRect).mockReturnValue({ top: 10, bottom: 800 } as DOMRect);
    fireEvent.scroll(screen.getByTestId('storyboard-workbench'));
    expect(firstMarker).toHaveAttribute('aria-current', 'location');
  });

  it('uses the episode navigation index to focus a storyboard on another page', async () => {
    const response = await mocks.queryStoryboardEditorPage();
    const navigation = Array.from({ length: 21 }, (_, index) => ({ id: 101 + index, shotNo: index + 1, hasVideo: index === 20 }));
    mocks.queryStoryboardEditorPage.mockImplementation(async (_project, params) => ({ data: {
      ...response.data, current: params?.current || 1, total: 21, storyboardNavigation: navigation,
      storyboards: params?.current === 2
        ? [{ ...response.data.storyboards[0], id: 121, shotNo: 21, storyboardNo: 21 }]
        : [response.data.storyboards[0]],
    } }));
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '跳转到分镜21' }));
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(1, { episodeNo: 1, current: 2, pageSize: 20 }));
    await waitFor(() => expect(document.getElementById('storyboard-121')).toHaveFocus());
    expect(screen.getByRole('button', { name: '跳转到分镜21' })).toHaveAttribute('aria-current', 'location');
    expect(screen.getByRole('textbox', { name: '分镜21视频提示词' })).toBeInTheDocument();
  });

  it('enhances the displayed historical version and preserves the selected original', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {});
    const old = { id: 900, taskId: 90, storyboardId: 101, videoUrl: '/old.mp4', status: 'ACTIVE', isSelected: true };
    const historical = { ...old, id: 902, videoUrl: '/historical.mp4', isSelected: false };
    const response = await mocks.queryStoryboardEditorPage();
    setupWorkspaceResponse({ storyboards: [{ ...response.data.storyboards[0], currentVideoResultId: 900, currentVideoUrl: '/old.mp4' }] });
    const media = (extra: object[] = []) => ({ data: { imageTasks: [], voiceTasks: [], assetVisuals: [],
      videoTasks: [{ id: 90, storyboardId: 101, status: 'SUCCEEDED', results: [old] }],
      videoHistory: [{ storyboardId: 101, data: [...extra, historical, old], current: 1, pageSize: 8, total: 2 + extra.length }],
    } });
    mocks.queryStoryboardMedia.mockResolvedValue(media());
    const pending = { id: 77, storyboardId: 101, sourceResultId: 902, status: 'PENDING' };
    mocks.previewEnhancement.mockResolvedValue({ width: 720, height: 1280, duration: 9, upscale: true });
    mocks.createEnhancement.mockImplementation(async () => { mocks.queryEnhancements.mockResolvedValue([pending]); return pending; });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '预览分镜1视频版本902' }));
    const enhance = screen.getByRole('button', { name: '画质增强' });
    expect(enhance.previousElementSibling).toHaveAttribute('aria-label', '取视频帧');
    expect(enhance.nextElementSibling).toHaveAttribute('aria-label', '提取音色');
    fireEvent.click(enhance);
    await screen.findByText('综合增强 + 超分辨率');
    expect(mocks.createEnhancement).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '开始增强' }));
    await screen.findByText('画质增强排队中');
    expect(mocks.createEnhancement).toHaveBeenCalledWith(1, 902, expect.any(String));
    const result = { ...historical, id: 903, processingType: 'VIDEO_ENHANCE', sourceResultId: 902, width: 1080, height: 1920, durationSeconds: 9, videoUrl: '/hd.mp4' };
    mocks.queryEnhancements.mockResolvedValue([{ ...pending, status: 'SUCCEEDED', result }]);
    mocks.queryStoryboardMedia.mockResolvedValue(media([result]));
    fireEvent.focus(window);
    const version = await screen.findByRole('button', { name: '预览分镜1视频版本903' });
    await waitFor(() => expect(version).toHaveAttribute('aria-pressed', 'true'));
    expect(screen.getByText('1080p · 9s')).toBeInTheDocument();
    expect(screen.getByText('当前分镜').closest('button')).toHaveAttribute('aria-label', '预览分镜1视频版本900');
    expect(mocks.bindAiVideoResultToStoryboard).not.toHaveBeenCalled();
  });

  it('erases the previewed historical version and previews its result without changing the selected video', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {});
    vi.spyOn(HTMLMediaElement.prototype, 'load').mockImplementation(() => {});
    const old = { id: 900, taskId: 90, storyboardId: 101, videoUrl: '/old.mp4', status: 'ACTIVE', createdAt: '2026-01-01', isSelected: true };
    const historical = { ...old, id: 902, videoUrl: '/historical.mp4', createdAt: '2026-02-01', isSelected: false };
    const response = await mocks.queryStoryboardEditorPage();
    setupWorkspaceResponse({ storyboards: [{ ...response.data.storyboards[0], currentVideoResultId: 900, currentVideoUrl: '/old.mp4' }] });
    const media = (extra: any[] = []) => ({ data: { imageTasks: [], voiceTasks: [], assetVisuals: [],
      videoTasks: [{ id: 90, storyboardId: 101, status: 'SUCCEEDED', results: [old] }],
      videoHistory: [{ storyboardId: 101, data: [...extra, historical, old], current: 1, pageSize: 8, total: 2 + extra.length }],
    } });
    mocks.queryStoryboardMedia.mockResolvedValue(media());
    const pending = { id: 77, executionId: 88, storyboardId: 101, sourceResultId: 902, method: 'AUTO', quality: 'PRO', status: 'PENDING', retryable: false };
    mocks.createSubtitleEraseTask.mockImplementation(async () => { mocks.querySubtitleEraseTasks.mockResolvedValue([pending]); return pending; });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '预览分镜1视频版本902' }));
    fireEvent.click(screen.getByRole('button', { name: '擦除字幕' }));
    const video = screen.getByLabelText('待擦除字幕的视频');
    Object.defineProperties(video, { videoWidth: { value: 720 }, videoHeight: { value: 1280 }, duration: { value: 4 } });
    fireEvent.loadedMetadata(video); fireEvent.loadedData(video);
    fireEvent.click(screen.getByRole('button', { name: '开始擦除' }));
    await waitFor(() => expect(mocks.createSubtitleEraseTask).toHaveBeenCalledWith(1, 902, { method: 'AUTO', quality: 'PRO' }, expect.any(String)));
    await screen.findByText('字幕擦除排队中');
    const clean = { ...old, id: 903, videoUrl: '/clean.mp4', createdAt: '2026-03-01', isSelected: false, processingType: 'SUBTITLE_ERASE', sourceResultId: 902 };
    mocks.querySubtitleEraseTasks.mockResolvedValue([{ ...pending, status: 'SUCCEEDED', result: clean }]);
    mocks.queryStoryboardMedia.mockResolvedValue(media([clean]));
    fireEvent.focus(window);
    await screen.findByRole('button', { name: '预览分镜1视频版本903' });
    await waitFor(() => expect(screen.getByRole('button', { name: '预览分镜1视频版本903' })).toHaveAttribute('aria-pressed', 'true'));
    expect(screen.getByText('当前分镜').closest('button')).toHaveAttribute('aria-label', '预览分镜1视频版本900');
    expect(mocks.bindAiVideoResultToStoryboard).not.toHaveBeenCalled();
  });

  it('previews chronological video versions and changes the current binding without reordering them', async () => {
    const versions = [
      { id: 902, taskId: 92, storyboardId: 101, videoUrl: '/new.mp4', coverUrl: '/new.jpg', status: 'ACTIVE', createdAt: '2026-03-01', isSelected: false },
      { id: 901, taskId: 91, storyboardId: 101, videoUrl: '/middle.mp4', coverUrl: '/middle.jpg', status: 'ACTIVE', createdAt: '2026-02-01', isSelected: false },
      { id: 900, taskId: 90, storyboardId: 101, videoUrl: '/old.mp4', coverUrl: '/old.jpg', status: 'ACTIVE', createdAt: '2026-01-01', isSelected: true },
    ];
    const response = await mocks.queryStoryboardEditorPage();
    setupWorkspaceResponse({ storyboards: [{ ...response.data.storyboards[0], currentVideoResultId: 900, currentVideoUrl: '/old.mp4' }] });
    mocks.queryStoryboardMedia.mockResolvedValue({ data: { imageTasks: [], voiceTasks: [], assetVisuals: [],
      videoTasks: [{ id: 90, storyboardId: 101, status: 'SUCCEEDED', results: [versions[2]] }],
      videoHistory: [{ storyboardId: 101, data: versions, current: 1, pageSize: 8, total: 3 }],
    } });
    mocks.bindAiVideoResultToStoryboard.mockResolvedValue({ data: { ...versions[0], isSelected: true } });
    render(<ProductionWorkbench />);
    const strip = await screen.findByRole('region', { name: '分镜1视频版本' });
    const versionOrder = () => within(strip).getAllByRole('button', { name: /预览分镜1视频版本/ })
      .map((button) => button.getAttribute('aria-label'));
    expect(versionOrder()).toEqual(['预览分镜1视频版本902', '预览分镜1视频版本901', '预览分镜1视频版本900']);
    expect(within(strip).getByText('当前分镜').closest('button')).toHaveAttribute('aria-label', '预览分镜1视频版本900');
    fireEvent.click(within(strip).getByRole('button', { name: '预览分镜1视频版本902' }));
    expect(mocks.bindAiVideoResultToStoryboard).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '播放分镜1成片预览' }));
    await waitFor(() => expect(screen.getByLabelText('分镜1成片预览')).toHaveAttribute('src', '/new.mp4'));
    fireEvent.click(screen.getByRole('button', { name: '设为当前分镜视频' }));
    await waitFor(() => expect(mocks.bindAiVideoResultToStoryboard).toHaveBeenCalledWith(1, 902));
    expect(within(strip).getByText('当前分镜').closest('button')).toHaveAttribute('aria-label', '预览分镜1视频版本902');
    expect(versionOrder()).toEqual(['预览分镜1视频版本902', '预览分镜1视频版本901', '预览分镜1视频版本900']);
  });

  it('uses batch current shot visuals without requesting asset candidate histories', async () => {
    setupWorkspaceResponse({ storyboards: [{
      id: 301, shotNo: 1, episodeNo: 1, scene: '停车场', characters: '', visualDescription: '镜头', durationSeconds: 5,
      videoPrompt: '【场景】\n<停车场>参考停车场。\n【道具】\n<手机>对应手机。',
      promptDocument: { version: 2, nodes: [{ type: 'text', text: '【场景】\n<停车场>参考停车场。\n【道具】\n<手机>对应手机。' }] },
    }] });
    mocks.queryAssetVisualWorkspace.mockResolvedValue({ data: {
      variants: [{ id: 33, assetType: 'SCENE', assetId: 1, name: '停车场主形象', currentImageResultId: 77, currentImageUrl: '/parking.png', usable: true, primary: true }],
      episodeBindings: [],
    } });
    render(<ProductionWorkbench />);

    const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    await waitFor(() => expect(editor.querySelector('[data-source-id="33"]')).not.toBeNull());
    expect(mocks.queryAssetVisualWorkspace).not.toHaveBeenCalled();
    expect(editor.querySelector('[data-unbound-reference="手机"]')).not.toBeNull();
    fireEvent.click(screen.getAllByRole('button', { name: '添加提示词引用' })[0]);
    expect(screen.getAllByRole('button', { name: '引用素材 停车场 / 停车场主形象' }).length).toBeGreaterThan(0);
  });

  it('loads another project asset from the prompt picker and inserts its named image reference', async () => {
    const variant = (assetId: number, id: number, usable = true) => ({
      id, assetId, assetType: 'CHARACTER', name: '默认形态', primary: true,
      generationStatus: usable ? 'COMPLETED' : 'NOT_STARTED', usable,
      currentImageResultId: usable ? id + 1000 : null,
      currentImageUrl: usable ? `/original-${id}.png` : null,
      currentImageThumbnailUrl: usable ? `/thumb-${id}.png` : null,
    });
    setupWorkspaceResponse({
      characters: [{ id: 11, name: '王大山' }, { id: 12, name: '黑猫' }],
      scenes: [{ id: 21, name: '王大山家' }],
      props: [{ id: 31, name: '床边的衣服' }],
      storyboards: [{ id: 301, shotNo: 1, episodeNo: 1, characters: '王大山',
        scene: '', props: '', visualDescription: '王大山看着黑猫', durationSeconds: 5,
        videoPrompt: '镜头', promptDocument: { version: 2, nodes: [{ type: 'text', text: '镜头' }] } }],
    });
    mocks.queryStoryboardMedia.mockResolvedValue({ data: {
      imageTasks: [], videoTasks: [], voiceTasks: [], assetVisuals: [{ key: 'CHARACTER:11',
        visual: { summaryOnly: true, variants: [variant(11, 111)], variantCount: 1,
          episodeBindings: [], generationSummary: {} } }],
    } });
    mocks.queryAssetVisualWorkspace.mockImplementation(async (_project, _type, assetId, params) => ({ data: {
      variants: params.current === 2 ? [variant(assetId, 123)] : [variant(assetId, 121), variant(assetId, 122, false)],
      variantCount: 21, total: 21, current: params.current, pageSize: 20,
      episodeBindings: [], generationSummary: {},
    } }));
    render(<ProductionWorkbench />);

    fireEvent.click((await screen.findAllByRole('button', { name: '添加提示词引用' }))[0]);
    await screen.findAllByRole('button', { name: '引用素材 王大山 / 默认形态' });
    expect(mocks.queryAssetVisualWorkspace).not.toHaveBeenCalled();
    const picker = screen.getAllByLabelText('分镜1参考图项目资产')[0];
    expect(within(picker).getByRole('option', { name: '角色 · 黑猫' })).toBeInTheDocument();
    expect(within(picker).getByRole('option', { name: '场景 · 王大山家' })).toBeInTheDocument();
    expect(within(picker).getByRole('option', { name: '道具 · 床边的衣服' })).toBeInTheDocument();
    fireEvent.change(picker, { target: { value: 'CHARACTER:12' } });

    await waitFor(() => expect(mocks.queryAssetVisualWorkspace).toHaveBeenCalledWith(
      1, 'CHARACTER', 12, { current: 1, pageSize: 20, selectedVariantId: undefined },
    ));
    const choices = await screen.findAllByRole('button', { name: '引用素材 黑猫 / 默认形态' });
    expect(choices.some((button) => button.hasAttribute('disabled'))).toBe(true);
    const ready = choices.find((button) => !button.hasAttribute('disabled'));
    if (!ready) throw new Error('Expected a usable reference image');
    await waitFor(() => expect(within(ready).getByRole('img')).toHaveAttribute('src', '/thumb-121.png'));
    fireEvent.click(screen.getAllByRole('button', { name: '加载更多形态' })[0]);
    await waitFor(() => expect(mocks.queryAssetVisualWorkspace).toHaveBeenCalledWith(
      1, 'CHARACTER', 12, { current: 2, pageSize: 20, selectedVariantId: undefined },
    ));
    fireEvent.click((await screen.findAllByRole('button', { name: '引用素材 黑猫 / 默认形态' }))
      .find(button => !button.hasAttribute('disabled')) as HTMLElement);
    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledWith(
      1, 301, expect.objectContaining({ promptDocument: expect.objectContaining({ nodes: expect.arrayContaining([
        expect.objectContaining({ type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT',
          sourceId: 121, assetType: 'CHARACTER', assetId: 12, variantId: 121, displayName: '黑猫 / 默认形态' }),
      ]) }) }),
    ));
    const editor = screen.getByRole('textbox', { name: '分镜1视频提示词' });
    const chip = editor.querySelector('[data-source-id="121"]');
    expect(chip).toHaveAttribute('contenteditable', 'false');
    expect(chip?.querySelector('img')).toHaveAttribute('src', '/thumb-121.png');
    expect(chip).toHaveTextContent('黑猫 / 默认形态');
    fireEvent.input(editor);
    fireEvent.blur(editor);
    await waitFor(() => {
      const saved = mocks.updateStoryboard.mock.calls.at(-1)?.[2].promptDocument;
      expect(saved.nodes).toContainEqual(expect.objectContaining({ sourceId: 121, displayName: '黑猫 / 默认形态' }));
      expect(JSON.stringify(saved)).not.toMatch(/thumb-121|original-121|<img/);
    });
    fireEvent.error(chip?.querySelector('img') as HTMLImageElement);
    expect(chip?.querySelector('img')).toBeNull();
    expect(chip).toHaveTextContent('黑猫 / 默认形态');
  });

  it('restores saved prompt image chips without rebuilding the editing text when metadata arrives', async () => {
    let resolveVisual!: (value: any) => void;
    const visualResponse = new Promise((resolve) => { resolveVisual = resolve; });
    setupWorkspaceResponse({
      scenes: [{ id: 21, name: '酒店后厨' }],
      storyboards: [{ id: 301, shotNo: 1, episodeNo: 1, characters: '', scene: '', props: '',
        visualDescription: '厨师做菜', durationSeconds: 5, videoPrompt: '参考酒店后厨-夜 大图，保持灯光一致。',
        promptDocument: { version: 2, nodes: [
          { type: 'text', text: '参考' },
          { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT',
            sourceId: 39, assetType: 'SCENE', assetId: 21, variantId: 39, displayName: '酒店后厨-夜 大图' },
          { type: 'text', text: '，保持灯光一致。' },
        ] } }],
    });
    mocks.queryStoryboardMedia.mockResolvedValue({ data: { imageTasks: [], videoTasks: [], voiceTasks: [], assetVisuals: [] } });
    mocks.queryAssetVisualWorkspace.mockReturnValue(visualResponse);
    render(<ProductionWorkbench />);
    const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    const originalText = editor.firstChild;
    const chip = editor.querySelector('[data-source-id="39"]');
    expect(chip?.querySelector('img')).toBeNull();
    await waitFor(() => expect(mocks.queryAssetVisualWorkspace).toHaveBeenCalledWith(
      1, 'SCENE', 21, { current: 1, pageSize: 1, selectedVariantId: 39 },
    ));
    await act(async () => resolveVisual({ data: {
      variantCount: 30, current: 1, pageSize: 1, total: 30, variants: [],
      selectedVariant: { id: 39, assetId: 21, assetType: 'SCENE', name: '夜 大图', usable: true,
        currentImageResultId: 139, currentImageUrl: '/kitchen-original.png', currentImageThumbnailUrl: '/kitchen-thumb.png' },
      episodeBindings: [], generationSummary: {},
    } }));
    await waitFor(() => expect(chip?.querySelector('img')).toHaveAttribute('src', '/kitchen-thumb.png'));
    expect(editor.firstChild).toBe(originalText);
    expect(editor.querySelector('[data-source-id="39"]')).toBe(chip);
    expect(editor).toHaveTextContent('参考酒店后厨-夜 大图，保持灯光一致。');
    chip?.remove();
    fireEvent.input(editor);
    await blurAndSavePrompt(editor);
    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenLastCalledWith(1, 301,
      expect.objectContaining({ promptDocument: { version: 2, nodes: [{ type: 'text', text: '参考，保持灯光一致。' }] } }),
    ));
  });

  it.each([false, true])('keeps explicit v3 prop references when the formal prop is scene-included (%s)', async (formal) => {
    setupWorkspaceResponse({
      props: [{ id: 31, name: 'Phone' }],
      storyboards: [{ id: 301, shotNo: 1, episodeNo: 1, visualDescription: 'Phone scene', durationSeconds: 5,
        videoPrompt: 'Saved phone', promptDocument: { version: 3, nodes: [
          { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 39, variantId: 39,
            assetId: 31, assetType: 'PROP', displayName: 'Saved phone', ...(formal ? { bindingSource: 'FORMAL' } : {}) },
        ] },
        assetReferences: [{ assetType: 'PROP', assetId: 31, variantId: 39, sourceName: 'Phone', assetName: 'Phone',
          referenceRole: 'VISIBLE', sortOrder: 0, resolutionStatus: 'SCENE_INCLUDED', sourceType: 'MANUAL', lockedByUser: true }],
      }],
    });
    render(<ProductionWorkbench />);
    const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    expect(editor.querySelector('[data-source-id="39"]') !== null).toBe(!formal);
    fireEvent.input(editor);
    await blurAndSavePrompt(editor);
    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 301, expect.objectContaining({
      promptDocument: { version: 3, nodes: formal ? [{ type: 'text', text: 'Saved phone' }] : [
        { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 39, variantId: 39,
          assetId: 31, assetType: 'PROP', displayName: 'Saved phone' },
      ] },
    })));
  });

  it('removes only the formal prompt tag when the asset binding is removed', async () => {
    setupWorkspaceResponse({
      props: [{ id: 31, name: 'Phone' }],
      storyboards: [{ id: 301, shotNo: 1, episodeNo: 1, visualDescription: 'Phone scene', durationSeconds: 5,
        videoPrompt: 'Formal phone and saved phone', promptDocument: { version: 3, nodes: [
          { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 39, variantId: 39,
            assetId: 31, assetType: 'PROP', displayName: 'Formal phone', bindingSource: 'FORMAL' },
          { type: 'text', text: ' and ' },
          { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 39, variantId: 39,
            assetId: 31, assetType: 'PROP', displayName: 'Saved phone' },
        ] },
        assetReferences: [{ assetType: 'PROP', assetId: 31, variantId: 39, sourceName: 'Phone', assetName: 'Phone',
          referenceRole: 'VISIBLE', sortOrder: 0, resolutionStatus: 'RESOLVED', sourceType: 'MANUAL', lockedByUser: true }],
      }],
    });
    render(<ProductionWorkbench />);
    const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    expect(editor.querySelector('[data-binding-source="FORMAL"]')).not.toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '分镜1道具1引用操作' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '移除分镜1道具1' }));
    await waitFor(() => expect(mocks.replaceStoryboardAssetReferences).toHaveBeenLastCalledWith(1, 301, []));
    await waitFor(() => expect(editor.querySelector('[data-binding-source="FORMAL"]')).toBeNull());
    expect(editor.querySelector('[data-source-id="39"]')).toHaveTextContent('Saved phone');
    expect(editor).toHaveTextContent('Formal phone and Saved phone');
    fireEvent.input(editor);
    await blurAndSavePrompt(editor);
    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 301, expect.objectContaining({
      promptDocument: { version: 3, nodes: [
        { type: 'text', text: 'Formal phone and ' },
        { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 39, variantId: 39,
          assetId: 31, assetType: 'PROP', displayName: 'Saved phone' },
      ] },
    })));
  });

  it.each(['@', '＠'])('opens the inline reference picker for %s and replaces it at the caret', async (trigger) => {
    setupWorkspaceResponse({
      scenes: [{ id: 21, name: '厨房', visual: { variantCount: 1, variants: [
        { id: 33, assetType: 'SCENE', assetId: 21, name: '夜景', primary: true, usable: true,
          currentImageResultId: 77, currentImageUrl: '/kitchen.png', currentImageThumbnailUrl: '/kitchen-thumb.png' },
      ], generationSummary: {}, episodeBindings: [] } }],
      storyboards: [{ id: 301, shotNo: 1, episodeNo: 1, characters: '', scene: '厨房', props: '',
        visualDescription: '做饭', durationSeconds: 5, videoPrompt: '前文后文',
        promptDocument: { version: 2, nodes: [{ type: 'text', text: '前文后文' }] } }],
    });
    render(<ProductionWorkbench />);
    const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    editor.focus();
    if (trigger === '＠') fireEvent.compositionStart(editor);
    editor.textContent = `前文${trigger}后文`;
    const range = document.createRange();
    range.setStart(editor.firstChild as Node, 3);
    range.collapse(true);
    window.getSelection()?.removeAllRanges();
    window.getSelection()?.addRange(range);
    fireEvent.input(editor, { data: trigger, inputType: 'insertText', isComposing: trigger === '＠' });
    if (trigger === '＠') {
      expect(screen.queryByRole('dialog', { name: '分镜1视频提示词引用素材' })).not.toBeInTheDocument();
      fireEvent.compositionEnd(editor, { data: trigger });
    }
    const picker = await screen.findByRole('dialog', { name: '分镜1视频提示词引用素材' });
    fireEvent.blur(editor);
    expect(mocks.updateStoryboard).not.toHaveBeenCalled();
    fireEvent.click(within(picker).getByRole('button', { name: '引用素材 厨房 / 夜景' }));
    expect(screen.queryByRole('dialog', { name: '分镜1视频提示词引用素材' })).not.toBeInTheDocument();
    expect(editor).toHaveTextContent('前文厨房 / 夜景后文');
    const chip = editor.querySelector('[data-source-id="33"]');
    expect(chip?.querySelector('img')).toHaveAttribute('src', '/kitchen-thumb.png');
    const caret = window.getSelection()?.getRangeAt(0);
    expect(caret?.startContainer).toBe(editor);
    expect(editor.childNodes[(caret?.startOffset || 0) - 1]).toBe(chip);
    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 301,
      expect.objectContaining({ promptDocument: { version: 2, nodes: [
        { type: 'text', text: '前文' },
        expect.objectContaining({ type: 'mention', sourceId: 33, assetId: 21, variantId: 33 }),
        { type: 'text', text: '后文' },
      ] } }),
    ));
  });

  it('dismisses the typed reference picker with Escape and preserves the literal at sign', async () => {
    setupWorkspaceResponse({ storyboards: [{ id: 301, shotNo: 1, episodeNo: 1,
      characters: '', scene: '', props: '', visualDescription: '镜头', durationSeconds: 5,
      videoPrompt: '原文', promptDocument: { version: 2, nodes: [{ type: 'text', text: '原文' }] },
    }] });
    render(<ProductionWorkbench />);
    const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    editor.textContent = '原文@';
    const range = document.createRange();
    range.setStart(editor.firstChild as Node, 3);
    range.collapse(true);
    window.getSelection()?.removeAllRanges();
    window.getSelection()?.addRange(range);
    fireEvent.input(editor, { data: '@', inputType: 'insertText' });
    const picker = await screen.findByRole('dialog', { name: '分镜1视频提示词引用素材' });
    fireEvent.keyDown(picker, { key: 'Escape' });
    expect(screen.queryByRole('dialog', { name: '分镜1视频提示词引用素材' })).not.toBeInTheDocument();
    expect(editor).toHaveTextContent('原文@');
    await blurAndSavePrompt(editor);
    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 301,
      expect.objectContaining({ promptDocument: { version: 2, nodes: [{ type: 'text', text: '原文@' }] } }),
    ));
  });

  it('adds and selects independent asset variants through one cascader', async () => {
    const variants = (assetId: number) => ({
      variants: [
        { id: assetId * 10 + 1, assetId, name: `形态${assetId}-1`, primary: true, usable: true, currentImageUrl: `/${assetId}-1.png` },
        { id: assetId * 10 + 2, assetId, name: `形态${assetId}-2`, primary: false, usable: true, currentImageUrl: `/${assetId}-2.png` },
      ],
      episodeBindings: [],
      variantCount: 2,
      generationSummary: {},
    });
    setupWorkspaceResponse({
      characters: [
        { id: 11, name: 'Serena', visual: variants(11) },
        { id: 12, name: 'Rowan', visual: variants(12) },
        { id: 13, name: 'Mirabel', visual: variants(13) },
      ],
      storyboards: [{
        id: 301, shotNo: 1, episodeNo: 1, visualDescription: '三人同框', durationSeconds: 12,
        characters: 'Serena、Rowan', scene: '', props: '', videoPrompt: '镜头',
        assetReferences: [
          { id: 1, assetType: 'CHARACTER', assetId: 11, assetName: 'Serena', variantId: 111, variantName: '形态11-1', referenceRole: 'VISIBLE', sortOrder: 0, resolutionStatus: 'RESOLVED', sourceType: 'MANUAL', lockedByUser: true },
          { id: 2, assetType: 'CHARACTER', assetId: 12, assetName: 'Rowan', variantId: 121, variantName: '形态12-1', referenceRole: 'VISIBLE', sortOrder: 1, resolutionStatus: 'RESOLVED', sourceType: 'MANUAL', lockedByUser: true },
        ],
      }],
    });
    render(<ProductionWorkbench />);

    fireEvent.click(await screen.findByRole('button', { name: '添加分镜1角色' }));
    await waitFor(() => expect(mocks.replaceStoryboardAssetReferences).toHaveBeenLastCalledWith(
      1, 301, expect.arrayContaining([expect.objectContaining({ assetId: 13, variantId: 131 })]),
    ));

    fireEvent.change(screen.getByLabelText('分镜1角色3资产形态'), {
      target: { value: '13:132' },
    });
    await waitFor(() => expect(mocks.replaceStoryboardAssetReferences).toHaveBeenLastCalledWith(
      1, 301, expect.arrayContaining([expect.objectContaining({ assetId: 13, variantId: 132 })]),
    ));

    fireEvent.change(screen.getByLabelText('分镜1角色3资产形态'), {
      target: { value: '13' },
    });
    await waitFor(() => expect(mocks.replaceStoryboardAssetReferences).toHaveBeenLastCalledWith(
      1, 301, expect.arrayContaining([expect.objectContaining({ assetId: 13, variantId: null })]),
    ));

    expect(screen.getAllByRole('button', { name: /拖拽分镜1角色\d排序/ })).toHaveLength(3);
    expect(screen.queryByRole('button', { name: /上移分镜1角色/ })).not.toBeInTheDocument();
    expect(screen.queryByLabelText('分镜1角色1作用')).not.toBeInTheDocument();
    expect(screen.getByRole('list', { name: '分镜1角色资产' })).toBeInTheDocument();
  });

  it('keeps storyboard cards in normal flow when nested content reaches a scroll boundary', async () => {
    render(<ProductionWorkbench />);
    const prompt = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    const card = prompt.closest('.storyboard-card');

    expect(card).not.toBeNull();
    Object.defineProperties(prompt, {
      clientHeight: { configurable: true, value: 400 },
      scrollHeight: { configurable: true, value: 1000 },
      scrollTop: { configurable: true, writable: true, value: 600 },
    });

    fireEvent.wheel(prompt, { deltaY: 120 });
    expect(card).not.toHaveClass('is-scroll-released');
  });

  it('keeps default roles while hiding role controls', async () => {
    setupWorkspaceResponse({
      scenes: [{ id: 21, name: '走廊' }, { id: 22, name: '卧室' }],
      props: [{ id: 31, name: '手机' }, { id: 32, name: '钥匙' }],
      storyboards: [{
        id: 302, shotNo: 1, episodeNo: 1, visualDescription: '转场', durationSeconds: 12,
        characters: '', scene: '走廊', props: '手机', videoPrompt: '镜头',
        assetReferences: [
          { id: 1, assetType: 'SCENE', assetId: 21, assetName: '走廊', referenceRole: 'MAIN', sortOrder: 0, resolutionStatus: 'ASSET_PENDING', sourceType: 'MANUAL', lockedByUser: true },
          { id: 2, assetType: 'PROP', assetId: 31, assetName: '手机', referenceRole: 'VISIBLE', sortOrder: 0, resolutionStatus: 'ASSET_PENDING', sourceType: 'MANUAL', lockedByUser: true },
        ],
      }],
    });
    render(<ProductionWorkbench />);

    fireEvent.click(await screen.findByRole('button', { name: '添加分镜1场景' }));
    await waitFor(() => expect(screen.getByLabelText('分镜1场景2资产形态')).toBeInTheDocument());
    fireEvent.click(screen.getByRole('button', { name: '添加分镜1道具' }));
    await waitFor(() => expect(mocks.replaceStoryboardAssetReferences).toHaveBeenCalled());
    expect(screen.queryByLabelText(/作用/)).not.toBeInTheDocument();
    expect(screen.getByLabelText('分镜1道具2资产形态')).toBeInTheDocument();
    expect(mocks.replaceStoryboardAssetReferences).toHaveBeenCalledWith(
      1,
      302,
      expect.arrayContaining([expect.objectContaining({ assetId: 22, referenceRole: 'MAIN' })]),
    );
    fireEvent.click(screen.getByRole('button', { name: '分镜1道具1引用操作' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '移除分镜1道具1' }));
    await waitFor(() => {
      const references = mocks.replaceStoryboardAssetReferences.mock.calls.at(-1)?.[2];
      expect(references.filter((reference: any) => reference.assetType === 'PROP')).toHaveLength(1);
    });
  });

  it('reorders references only within the dragged asset group', () => {
    const references: any[] = [
      { id: 1, assetType: 'CHARACTER', assetId: 11, sortOrder: 0 },
      { id: 2, assetType: 'SCENE', assetId: 21, sortOrder: 0 },
      { id: 3, assetType: 'CHARACTER', assetId: 12, sortOrder: 1 },
      { id: 4, assetType: 'PROP', assetId: 31, sortOrder: 0 },
    ];

    const reordered = reorderReferencesWithinType(references, 'CHARACTER', 1, 0);

    expect(reordered.map((reference) => reference.assetId)).toEqual([12, 21, 11, 31]);
    expect(reordered.filter((reference) => reference.assetType === 'CHARACTER')
      .map((reference) => reference.sortOrder)).toEqual([0, 1]);
  });

  it('serializes reference saves and keeps the latest optimistic selection', async () => {
    let resolveFirst!: (value: any) => void;
    let resolveSecond!: (value: any) => void;
    const firstSave = new Promise((resolve) => { resolveFirst = resolve; });
    const secondSave = new Promise((resolve) => { resolveSecond = resolve; });
    mocks.replaceStoryboardAssetReferences
      .mockReturnValueOnce(firstSave)
      .mockReturnValueOnce(secondSave);
    setupWorkspaceResponse({
      characters: [{
        id: 1,
        name: 'Serena',
        visual: {
          variants: [
            { id: 11, assetId: 1, name: '正面', primary: true, usable: true },
            { id: 12, assetId: 1, name: '侧面', primary: false, usable: true },
            { id: 13, assetId: 1, name: '背面', primary: false, usable: true },
          ],
          episodeBindings: [],
        },
      }],
      storyboards: [{
        id: 307, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 12,
        characters: 'Serena', scene: '', props: '', videoPrompt: '镜头',
        assetReferences: [{ id: 1, assetType: 'CHARACTER', assetId: 1, assetName: 'Serena',
          variantId: 11, variantName: '正面', referenceRole: 'VISIBLE', sortOrder: 0,
          resolutionStatus: 'RESOLVED', sourceType: 'MANUAL', lockedByUser: true }],
      }],
    });
    render(<ProductionWorkbench />);
    const selector = await screen.findByLabelText('分镜1角色1资产形态');

    fireEvent.change(selector, { target: { value: '1:12' } });
    await waitFor(() => expect(mocks.replaceStoryboardAssetReferences).toHaveBeenCalledTimes(1));
    fireEvent.change(screen.getByLabelText('分镜1角色1资产形态'), {
      target: { value: '1:13' },
    });

    expect(mocks.replaceStoryboardAssetReferences).toHaveBeenCalledTimes(1);
    expect(screen.getByLabelText('分镜1角色1资产形态')).toHaveValue('1:13');

    const firstReferences = mocks.replaceStoryboardAssetReferences.mock.calls[0][2];
    await act(async () => resolveFirst({ data: firstReferences }));
    await waitFor(() => expect(mocks.replaceStoryboardAssetReferences).toHaveBeenCalledTimes(2));
    expect(screen.getByLabelText('分镜1角色1资产形态')).toHaveValue('1:13');

    const secondReferences = mocks.replaceStoryboardAssetReferences.mock.calls[1][2];
    await act(async () => resolveSecond({ data: secondReferences }));
    await waitFor(() => expect(screen.getByLabelText('分镜1角色1资产形态')).toHaveValue('1:13'));
  });

  it('rolls back only the affected card when focused reference saving fails', async () => {
    setupWorkspaceResponse({ storyboards: [{
      id: 303, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 12,
      characters: 'Serena', scene: '', props: '', videoPrompt: '镜头',
      assetReferences: [{ id: 1, assetType: 'CHARACTER', assetId: 1, assetName: '斌斌',
        referenceRole: 'VISIBLE', sortOrder: 0, resolutionStatus: 'ASSET_PENDING',
        sourceType: 'MANUAL', lockedByUser: true }],
    }] });
    mocks.replaceStoryboardAssetReferences.mockRejectedValueOnce(new Error('save failed'));
    render(<ProductionWorkbench />);
    await screen.findByLabelText('分镜1角色1资产形态');
    const pageCalls = mocks.queryStoryboardEditorPage.mock.calls.length;

    fireEvent.click(screen.getByRole('button', { name: '分镜1角色1引用操作' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '移除分镜1角色1' }));

    await waitFor(() => expect(screen.getByLabelText('分镜1角色1资产形态')).toBeInTheDocument());
    expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(pageCalls);
  });

  it.each(['complete', 'unmount', 'project-return', 'legacy-unmount'])('follows reference generation through %s', async (ending) => {
    const character = {
      id: 1, name: 'Serena', roleType: 'LEAD', gender: '女', ageRange: '成年',
      identity: '女主角', personality: [], appearance: '黑色长发', prompt: '人物主体提示词',
      visual: {
        variantCount: 2,
        primaryVariant: { id: 11, assetType: 'CHARACTER', assetId: 1, name: '默认形态',
          prompt: '人物主体提示词', sourceType: 'USER', generationStatus: 'COMPLETED',
          currentImageUrl: '/serena-primary.png', currentImageThumbnailUrl: '/serena-primary-display.png', primary: true, usable: true },
        variants: [
          { id: 11, assetType: 'CHARACTER', assetId: 1, name: '默认形态',
            prompt: '人物主体提示词', sourceType: 'USER', generationStatus: 'COMPLETED',
            currentImageUrl: '/serena-primary.png', currentImageThumbnailUrl: '/serena-primary-display.png', primary: true, usable: true },
          { id: 12, assetType: 'CHARACTER', assetId: 1, name: '晚宴礼服',
            prompt: '白色晚宴礼服', sourceType: 'USER', generationStatus: 'NOT_STARTED',
            currentImageUrl: '/old-dress.png', currentImageThumbnailUrl: '/old-dress-display.png', primary: false, usable: false },
        ],
        generationSummary: {}, episodeBindings: [], resolvedImageUrl: '/serena-primary.png',
      },
    };
    setupWorkspaceResponse({
      characters: [character],
      storyboards: [304, 305].map((id, index) => ({
        id, shotNo: index + 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 12,
        characters: 'Serena', scene: '', props: '', videoPrompt: '镜头',
        assetReferences: [{ id: index + 1, assetType: 'CHARACTER', assetId: 1, assetName: 'Serena',
          variantId: 12, variantName: '晚宴礼服', imageUrl: '/old-reference.png',
          referenceRole: 'VISIBLE', sortOrder: 0, resolutionStatus: 'ASSET_PENDING',
          sourceType: 'MANUAL', lockedByUser: true }],
      })),
    });
    mocks.queryProjectAiModels.mockResolvedValue({ data: {
      textModels: [], imageModels: [{ id: 8, name: 'GPT Image 2' }], videoModels: [], audioModels: [],
    } });
    mocks.queryProjectAiConfig.mockResolvedValue({ data: { projectId: 1, imageModelId: 8 } });
    mocks.createAiImageTask.mockResolvedValueOnce({ data: {
      id: 1201, executionId: ending === 'legacy-unmount' ? undefined : 7201, taskType: 'CHARACTER', targetType: 'VISUAL_VARIANT',
      targetId: 12, status: 'PENDING', results: [],
    } });
    mocks.queryAssetVisualWorkspace.mockResolvedValue({ data: {
      ...character.visual,
      variants: character.visual.variants.map((variant) =>
        variant.id === 12 ? { ...variant, generationStatus: 'GENERATING' } : variant),
    } });
    let resolveStatus!: (value: unknown) => void;
    mocks.queryAssetVisualStatuses.mockReturnValueOnce(new Promise(resolve => { resolveStatus = resolve; }));
    const view = render(<ProductionWorkbench />);

    fireEvent.click(await screen.findByRole('button', { name: '分镜1角色1引用操作' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '生成分镜1角色1资产图' }));
    expect(screen.getByLabelText('晚宴礼服引用图')).toHaveAttribute('src', '/serena-primary-display.png');
    expect(screen.getByAltText('晚宴礼服当前图')).toHaveAttribute('src', '/old-dress-display.png');
    fireEvent.change(screen.getByLabelText('晚宴礼服生成提示词'), {
      target: { value: '白色晚宴礼服，电影感' },
    });
    fireEvent.click(screen.getByRole('button', { name: '提交晚宴礼服生成' }));

    await waitFor(() => {
      expect(mocks.updateVisualVariant).toHaveBeenCalledWith(
        1, 12, expect.objectContaining({ prompt: '白色晚宴礼服，电影感' }),
      );
      expect(mocks.createAiImageTask).toHaveBeenCalledWith(1, expect.objectContaining({
        taskType: 'CHARACTER', targetType: 'VISUAL_VARIANT', targetId: 12,
        modelId: 8, prompt: '白色晚宴礼服，电影感',
        referenceImages: ['/serena-primary.png'], aspectRatio: '16:9', imageCount: 1,
      }));
      expect(screen.getByRole('status', { name: '分镜1角色1资产图生成中' })).toBeInTheDocument();
      expect(screen.queryByRole('status', { name: '分镜2角色1资产图生成中' })).not.toBeInTheDocument();
    });
    await waitFor(() => expect(mocks.queryAssetVisualStatuses).toHaveBeenCalledWith(1, [12], expect.any(AbortSignal)));
    expect(mocks.pollExecution).not.toHaveBeenCalled();
    expect(mocks.queryAiImageTask).not.toHaveBeenCalled();
    if (ending !== 'complete') {
      const signal = mocks.queryAssetVisualStatuses.mock.calls.at(-1)?.[2] as AbortSignal;
      if (ending === 'unmount' || ending === 'legacy-unmount') view.unmount();
      else {
        mocks.projectId = '2';
        view.rerender(<ProductionWorkbench />);
        await screen.findByRole('textbox', { name: '分镜1视频提示词' });
        mocks.projectId = '1';
        view.rerender(<ProductionWorkbench />);
        await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      }
      const calls = mocks.queryAssetVisualWorkspace.mock.calls.length;
      await act(async () => {
        resolveStatus({ data: [{ variantId: 12, available: true, generationStatus: 'COMPLETED', displayReady: true }] });
      });
      expect(signal?.aborted).toBe(true);
      expect(mocks.queryAssetVisualWorkspace).toHaveBeenCalledTimes(calls);
      expect(mocks.cancelAiImageTask).not.toHaveBeenCalled();
      expect(mocks.cancelExecution).not.toHaveBeenCalled();
      return;
    }
    mocks.queryAssetVisualWorkspace.mockResolvedValueOnce({ data: {
      ...character.visual,
      variants: character.visual.variants.map((variant) =>
        variant.id === 12
          ? { ...variant, generationStatus: 'COMPLETED', currentImageUrl: '/new-dress.png', currentImageThumbnailUrl: '/new-dress-display.png', usable: true }
          : variant),
    } });
    await act(async () => {
      resolveStatus({ data: [{ variantId: 12, available: true, generationStatus: 'COMPLETED', displayReady: true }] });
    });
    await waitFor(() => {
      expect(screen.queryByRole('status', { name: '分镜1角色1资产图生成中' })).not.toBeInTheDocument();
      expect(screen.getAllByAltText('Serena参考图')).toEqual(
        expect.arrayContaining([
          expect.objectContaining({ src: expect.stringContaining('/new-dress-display.png') }),
        ]),
      );
    });
  });

  it('restores thumbnail loading from a generating visual variant after page reload', async () => {
    const character = {
      id: 1, name: 'Serena', roleType: 'LEAD', gender: '女', ageRange: '成年',
      identity: '女主角', personality: [], appearance: '黑色长发', prompt: '人物主体提示词',
      visual: {
        variantCount: 1,
        primaryVariant: { id: 11, assetType: 'CHARACTER', assetId: 1, name: '默认形态',
          prompt: '人物主体提示词', sourceType: 'USER', generationStatus: 'GENERATING',
          primary: true, usable: false },
        variants: [{ id: 11, assetType: 'CHARACTER', assetId: 1, name: '默认形态',
          prompt: '人物主体提示词', sourceType: 'USER', generationStatus: 'GENERATING',
          primary: true, usable: false }],
        generationSummary: { GENERATING: 1 }, episodeBindings: [], resolvedImageUrl: null,
      },
    };
    setupWorkspaceResponse({ characters: [character], storyboards: [{
      id: 308, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 12,
      characters: 'Serena', scene: '', props: '', videoPrompt: '镜头',
      assetReferences: [{ id: 1, assetType: 'CHARACTER', assetId: 1, assetName: 'Serena',
        variantId: 11, variantName: '默认形态', referenceRole: 'VISIBLE', sortOrder: 0,
        resolutionStatus: 'ASSET_PENDING', sourceType: 'MANUAL', lockedByUser: true }],
    }] });

    render(<ProductionWorkbench />);

    expect(await screen.findByRole('status', {
      name: '分镜1角色1资产图生成中',
    })).toBeInTheDocument();
  });

  it('keeps refreshing a generating visual variant after page reload', async () => {
    let resolveStatus!: (value: unknown) => void;
    mocks.queryAssetVisualStatuses.mockReturnValueOnce(new Promise(resolve => { resolveStatus = resolve; }));
    const generatingVariant = {
      id: 11, assetType: 'CHARACTER' as const, assetId: 1, name: '默认形态',
      prompt: '人物主体提示词', sourceType: 'USER', generationStatus: 'GENERATING',
      primary: true, usable: false,
    };
    const character = {
      id: 1, name: 'Serena', roleType: 'LEAD', gender: '女', ageRange: '成年',
      identity: '女主角', personality: [], appearance: '黑色长发', prompt: '人物主体提示词',
      visual: {
        variantCount: 1, primaryVariant: generatingVariant, variants: [generatingVariant],
        generationSummary: { GENERATING: 1 }, episodeBindings: [], resolvedImageUrl: null,
      },
    };
    setupWorkspaceResponse({ characters: [character], storyboards: [{
      id: 308, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 12,
      characters: 'Serena', scene: '', props: '', videoPrompt: '镜头',
      assetReferences: [{ id: 1, assetType: 'CHARACTER', assetId: 1, assetName: 'Serena',
        variantId: 11, variantName: '默认形态', referenceRole: 'VISIBLE', sortOrder: 0,
        resolutionStatus: 'ASSET_PENDING', sourceType: 'MANUAL', lockedByUser: true }],
    }] });
    mocks.queryAssetVisualWorkspace.mockResolvedValueOnce({ data: {
      ...character.visual,
      primaryVariant: { ...generatingVariant, generationStatus: 'COMPLETED',
        currentImageUrl: '/serena-completed.png', currentImageThumbnailUrl: '/serena-completed-display.png', usable: true },
      variants: [{ ...generatingVariant, generationStatus: 'COMPLETED',
        currentImageUrl: '/serena-completed.png', currentImageThumbnailUrl: '/serena-completed-display.png', usable: true }],
      generationSummary: { COMPLETED: 1 }, resolvedImageUrl: '/serena-completed.png',
    } });

    render(<ProductionWorkbench />);

    expect(await screen.findByRole('status', {
      name: '分镜1角色1资产图生成中',
    })).toBeInTheDocument();
    await waitFor(() => expect(mocks.queryAssetVisualStatuses).toHaveBeenCalled());
    await act(async () => resolveStatus({ data: [
      { variantId: 11, available: true, generationStatus: 'COMPLETED', displayReady: true },
    ] }));
    await waitFor(() => expect(mocks.queryAssetVisualWorkspace)
      .toHaveBeenCalledWith(1, 'CHARACTER', 1, { selectedVariantId: 11 }, expect.any(AbortSignal)), { timeout: 2500 });
    await waitFor(() => {
      expect(screen.queryByRole('status', {
        name: '分镜1角色1资产图生成中',
      })).not.toBeInTheDocument();
      expect(screen.getAllByAltText('Serena参考图')).toEqual(
        expect.arrayContaining([
          expect.objectContaining({ src: expect.stringContaining('/serena-completed-display.png') }),
        ]),
      );
    });
  });

  it('does not fall back when the explicitly selected visual variant is stale', async () => {
    const character = {
      id: 1, name: 'Serena', roleType: 'LEAD', gender: '女', ageRange: '成年',
      identity: '女主角', personality: [], appearance: '黑色长发', prompt: '人物主体提示词',
      visual: {
        variantCount: 1,
        primaryVariant: { id: 11, assetType: 'CHARACTER', assetId: 1, name: '默认形态',
          prompt: '人物主体提示词', sourceType: 'USER', generationStatus: 'COMPLETED',
          currentImageUrl: '/serena-primary.png', primary: true, usable: true },
        variants: [{ id: 11, assetType: 'CHARACTER', assetId: 1, name: '默认形态',
          prompt: '人物主体提示词', sourceType: 'USER', generationStatus: 'COMPLETED',
          currentImageUrl: '/serena-primary.png', primary: true, usable: true }],
        generationSummary: {}, episodeBindings: [], resolvedImageUrl: '/serena-primary.png',
      },
    };
    setupWorkspaceResponse({ characters: [character], storyboards: [{
      id: 307, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 12,
      characters: 'Serena', scene: '', props: '', videoPrompt: '镜头',
      assetReferences: [{ id: 1, assetType: 'CHARACTER', assetId: 1, assetName: 'Serena',
        variantId: 999, variantName: '已删除形态', referenceRole: 'VISIBLE', sortOrder: 0,
        resolutionStatus: 'ASSET_PENDING', sourceType: 'MANUAL', lockedByUser: true }],
    }] });
    render(<ProductionWorkbench />);

    fireEvent.click(await screen.findByRole('button', { name: '分镜1角色1引用操作' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '生成分镜1角色1资产图' }));

    expect(screen.queryByLabelText('默认形态生成提示词')).not.toBeInTheDocument();
    expect(mocks.createAiImageTask).not.toHaveBeenCalled();
  });

  it('blocks a non-primary character variant when the primary image is missing', async () => {
    const character = {
      id: 1, name: 'Serena', roleType: 'LEAD', gender: '女', ageRange: '成年',
      identity: '女主角', personality: [], appearance: '黑色长发', prompt: '人物主体提示词',
      visual: {
        variantCount: 2,
        variants: [
          { id: 11, assetType: 'CHARACTER', assetId: 1, name: '默认形态',
            prompt: '人物主体提示词', sourceType: 'USER', generationStatus: 'NOT_STARTED',
            primary: true, usable: false },
          { id: 12, assetType: 'CHARACTER', assetId: 1, name: '晚宴礼服',
            prompt: '白色晚宴礼服', sourceType: 'USER', generationStatus: 'NOT_STARTED',
            primary: false, usable: false },
        ],
        generationSummary: {}, episodeBindings: [], resolvedImageUrl: null,
      },
    };
    setupWorkspaceResponse({ characters: [character], storyboards: [{
      id: 306, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 12,
      characters: 'Serena', scene: '', props: '', videoPrompt: '镜头',
      assetReferences: [{ id: 1, assetType: 'CHARACTER', assetId: 1, assetName: 'Serena',
        variantId: 12, variantName: '晚宴礼服', referenceRole: 'VISIBLE', sortOrder: 0,
        resolutionStatus: 'ASSET_PENDING', sourceType: 'MANUAL', lockedByUser: true }],
    }] });
    render(<ProductionWorkbench />);

    fireEvent.click(await screen.findByRole('button', { name: '分镜1角色1引用操作' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '生成分镜1角色1资产图' }));

    expect(screen.queryByLabelText('晚宴礼服生成提示词')).not.toBeInTheDocument();
    expect(mocks.createAiImageTask).not.toHaveBeenCalled();
    expect(mocks.createAssetImageBatch).not.toHaveBeenCalled();
  });

  it('shows model media limits and omitted provider references without removing bindings', async () => {
    setupWorkspaceResponse({
      storyboards: [{
        id: 305, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 12,
        characters: 'Serena', scene: '', props: '', videoPrompt: '镜头',
        assetReferences: [{ id: 1, assetType: 'CHARACTER', assetId: 1, assetName: 'Serena',
          referenceRole: 'VISIBLE', sortOrder: 0, resolutionStatus: 'RESOLVED',
          sourceType: 'MANUAL', lockedByUser: true }],
      }],
      videoTasks: [{
        id: 9005, storyboardId: 305, status: 'SUCCEEDED', results: [],
        referenceDiagnostics: {
          limits: { image: 2, video: 1, audio: 1 },
          kept: [],
          omitted: [{ assetType: 'CHARACTER', assetId: 1, displayName: 'Serena', reason: 'MODEL_COUNT_LIMIT' }],
        },
      }],
    });
    mocks.queryProjectAiModels.mockResolvedValue({ data: {
      textModels: [], imageModels: [], audioModels: [],
      videoModels: [{ id: 10, name: 'Seedance', constraints: {
        duration: { min: 4, max: 15 }, resolutions: ['720p'],
        image: { maxCount: 2 }, video: { maxCount: 1 }, audio: { maxCount: 1 },
      } }],
    } });

    render(<ProductionWorkbench />);

    expect(await screen.findByText('2 图 · 1 视频 · 1 音频')).toBeInTheDocument();
    expect(await screen.findByText('已省略 Serena：MODEL_COUNT_LIMIT')).toBeInTheDocument();
    expect(screen.getByLabelText('分镜1角色1资产形态')).toBeInTheDocument();
  });

  it('shows the rejected images from the task snapshot with their names and preview sources', async () => {
    setupWorkspaceResponse({
      storyboards: [{
        id: 305, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 5,
        characters: '', scene: '', props: '', videoPrompt: '镜头',
      }],
      videoTasks: [{
        id: 9005, storyboardId: 305, status: 'FAILED', results: [],
        errorMessage: '图片3（Serena / 晚宴礼服）、图片1（Rowan）可能包含真人',
        referenceDiagnostics: {
          failedImages: [
            { contentIndex: 1, label: '图片3', displayName: 'Serena / 晚宴礼服', imageUrl: '/submitted-serena.png' },
            { contentIndex: 3, label: '图片1', displayName: 'Rowan', imageUrl: '/submitted-rowan.png' },
          ],
        },
      }],
    });
    render(<ProductionWorkbench />);

    expect(await screen.findByRole('alert')).toHaveTextContent('视频生成失败');
    fireEvent.click(screen.getByRole('button', { name: '查看分镜1错误详情' }));
    expect(await screen.findByAltText('图片3：Serena / 晚宴礼服')).toHaveAttribute('src', '/submitted-serena.png');
    expect(await screen.findByAltText('图片1：Rowan')).toHaveAttribute('src', '/submitted-rowan.png');
    expect(screen.getByText('图片3：Serena / 晚宴礼服')).toBeInTheDocument();
    expect(screen.getByText('图片1：Rowan')).toBeInTheDocument();
  });

  it('suggests one visible character and uses available asset thumbnails', async () => {
    setupWorkspaceResponse({
      characters: [
        { id: 11, name: 'Serena', mainImageThumbnailUrl: '/serena.png' },
        { id: 12, name: 'Rowan' },
      ],
      scenes: [{ id: 21, name: '封印深渊', mainImageThumbnailUrl: '/scene.png' }],
      props: [{ id: 31, name: 'Serena的手机', mainImageThumbnailUrl: '/phone.png' }],
      storyboards: [{
        id: 301, shotNo: 1, episodeNo: 1, characters: '', scene: '封印深渊', props: 'Serena的手机',
        visualDescription: 'Serena站在门外，双手握着手机。', durationSeconds: 5, videoPrompt: '镜头提示',
      }],
    });
    render(<ProductionWorkbench />);

    const role = await screen.findByRole('combobox', { name: '分镜1出镜角色' });
    expect(role).toHaveValue('Serena');
    await waitFor(() => expect(screen.getByAltText('Serena参考图')).toHaveAttribute('src', '/serena.png'));
    await waitFor(() => expect(screen.getAllByAltText('封印深渊参考图')[0]).toHaveAttribute('src', '/scene.png'));
    await waitFor(() => expect(screen.getByAltText('Serena的手机')).toHaveAttribute('src', '/phone.png'));
    expect(mocks.updateStoryboard).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('button', { name: '确认分镜1出镜角色' }));
    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 301, expect.objectContaining({ characters: 'Serena' })));
  });

  it('does not guess among multiple characters and marks a missing scene image', async () => {
    setupWorkspaceResponse({
      characters: [{ id: 11, name: 'Serena' }, { id: 12, name: 'Rowan' }],
      scenes: [{ id: 21, name: '走廊' }],
      storyboards: [{
        id: 301, shotNo: 1, episodeNo: 1, characters: '', scene: '走廊', visualDescription: 'Serena和Rowan站在走廊。', durationSeconds: 5, videoPrompt: '镜头提示',
      }],
    });
    render(<ProductionWorkbench />);

    await screen.findByRole('combobox', { name: '分镜1出镜角色' });
    expect(screen.queryByText('按画面推断，待确认')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '确认分镜1出镜角色' })).not.toBeInTheDocument();
    expect(screen.getByText('未生成场景参考图')).toBeInTheDocument();
  });

  describe('isolated storyboard editing', () => {
    it.each([2, 20])('only assembles the edited card prompt once per input with %s mounted cards', async (count) => {
      if (count === 20) {
        const response = await mocks.queryStoryboardEditorPage();
        setupWorkspaceResponse({ storyboards: Array.from({ length: count }, (_, index) => ({
          ...response.data.storyboards[0], id: 101 + index, shotNo: 1 + index,
        })) });
      }
      render(<ProductionWorkbench />);
      const first = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      const second = await screen.findByRole('textbox', { name: '分镜2视频提示词' });
      const secondText = second.textContent;
      await act(async () => {});
      vi.mocked(hydratePromptDocument).mockClear();
      for (const value of ['新', '新的', '新的提示词']) {
        first.textContent = value;
        fireEvent.input(first);
      }
      expect(hydratePromptDocument).toHaveBeenCalledTimes(3);
      expect(second.textContent).toBe(secondText);
      await blurAndSavePrompt(first);
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101,
        expect.objectContaining({ videoPrompt: '新的提示词' }));
    });

    it('does not assemble prompts for cards that have not entered the viewport', async () => {
      vi.stubGlobal('IntersectionObserver', class { observe() {} disconnect() {} });
      const response = await mocks.queryStoryboardEditorPage();
      setupWorkspaceResponse({ storyboards: Array.from({ length: 20 }, (_, index) => ({
        ...response.data.storyboards[0], id: 301 + index, shotNo: index + 1,
        videoPrompt: `卡片${index + 1}`, promptDocument: undefined,
      })) });
      vi.mocked(hydratePromptDocument).mockClear();
      render(<ProductionWorkbench />);
      await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      expect(screen.queryByRole('textbox', { name: '分镜3视频提示词' })).not.toBeInTheDocument();
      expect(vi.mocked(hydratePromptDocument).mock.calls.some(([, text]) => text === '卡片3')).toBe(false);
    });
  });

  describe('delayed prompt save', () => {
    afterEach(() => vi.useRealTimers());

    it('saves the edited prompt 2.5 seconds after blur', async () => {
      render(<ProductionWorkbench />);
      const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      vi.useFakeTimers();
      fireEvent.focus(editor);
      editor.textContent = '延迟保存的提示词';
      fireEvent.input(editor);
      fireEvent.blur(editor);

      await act(async () => { await vi.advanceTimersByTimeAsync(2499); });
      expect(mocks.updateStoryboard).not.toHaveBeenCalled();
      await act(async () => { await vi.advanceTimersByTimeAsync(1); });
      expect(mocks.updateStoryboard).toHaveBeenCalledTimes(1);
      expect(mocks.updateStoryboard).toHaveBeenLastCalledWith(1, 101, expect.objectContaining({
        videoPrompt: '延迟保存的提示词',
      }));
    });

    it('pauses on refocus and saves only the latest edit after the next blur', async () => {
      render(<ProductionWorkbench />);
      const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      vi.useFakeTimers();
      editor.textContent = '第一次编辑';
      fireEvent.input(editor);
      fireEvent.blur(editor);
      await act(async () => { await vi.advanceTimersByTimeAsync(1000); });
      fireEvent.focus(editor);
      await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
      expect(mocks.updateStoryboard).not.toHaveBeenCalled();

      editor.textContent = '第二次编辑';
      fireEvent.input(editor);
      fireEvent.blur(editor);
      await act(async () => { await vi.advanceTimersByTimeAsync(2499); });
      expect(mocks.updateStoryboard).not.toHaveBeenCalled();
      await act(async () => { await vi.advanceTimersByTimeAsync(1); });
      expect(mocks.updateStoryboard).toHaveBeenCalledTimes(1);
      expect(mocks.updateStoryboard).toHaveBeenLastCalledWith(1, 101, expect.objectContaining({
        videoPrompt: '第二次编辑',
      }));
    });

    it('keeps a failed prompt visible and retries only its own card', async () => {
      render(<ProductionWorkbench />);
      const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      const second = await screen.findByRole('textbox', { name: '分镜2视频提示词' });
      const secondText = second.textContent;
      mocks.updateStoryboard.mockRejectedValueOnce(new Error('offline'));
      vi.useFakeTimers();
      editor.textContent = '失败后仍保留的提示词';
      fireEvent.input(editor);
      fireEvent.blur(editor);
      await act(async () => { await vi.advanceTimersByTimeAsync(2500); });
      expect(editor).toHaveTextContent('失败后仍保留的提示词');
      expect(screen.queryByRole('button', { name: '重试保存分镜2' })).not.toBeInTheDocument();
      await act(async () => { fireEvent.click(screen.getByRole('button', { name: '重试保存分镜1' })); });
      expect(mocks.updateStoryboard).toHaveBeenCalledTimes(2);
      expect(mocks.updateStoryboard).toHaveBeenLastCalledWith(1, 101,
        expect.objectContaining({ videoPrompt: '失败后仍保留的提示词' }));
      expect(screen.queryByRole('button', { name: '重试保存分镜1' })).not.toBeInTheDocument();
      expect(editor).toHaveTextContent('失败后仍保留的提示词');
      expect(second.textContent).toBe(secondText);
    });

    it('does not save an untouched prompt on blur', async () => {
      render(<ProductionWorkbench />);
      const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      vi.useFakeTimers();
      fireEvent.focus(editor);
      fireEvent.blur(editor);
      await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
      expect(mocks.updateStoryboard).not.toHaveBeenCalled();
    });

    it('flushes a pending prompt when the card unmounts without a later timer save', async () => {
      const view = render(<ProductionWorkbench />);
      const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      vi.useFakeTimers();
      editor.textContent = '离开前的提示词';
      fireEvent.input(editor);
      fireEvent.blur(editor);
      expect(mocks.updateStoryboard).not.toHaveBeenCalled();
      await act(async () => { view.unmount(); });
      expect(mocks.updateStoryboard).toHaveBeenCalledTimes(1);
      expect(mocks.updateStoryboard).toHaveBeenLastCalledWith(1, 101, expect.objectContaining({
        videoPrompt: '离开前的提示词',
      }));
      await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
      expect(mocks.updateStoryboard).toHaveBeenCalledTimes(1);
    });

    it('flushes pending edits when switching episodes', async () => {
      render(<ProductionWorkbench />);
      const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      vi.useFakeTimers();
      editor.textContent = '第一集尚未保存的提示词';
      fireEvent.input(editor);
      fireEvent.blur(editor);
      await act(async () => { fireEvent.click(screen.getByRole('button', { name: '2' })); });
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101, expect.objectContaining({
        videoPrompt: '第一集尚未保存的提示词',
      }));
      expect(screen.getByText('夜色警报')).toBeInTheDocument();
    });

    it('does not save a pending prompt after deleting its storyboard', async () => {
      render(<ProductionWorkbench />);
      const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      vi.useFakeTimers();
      editor.textContent = '准备删除的分镜提示词';
      fireEvent.input(editor);
      fireEvent.blur(editor);
      await act(async () => { fireEvent.click(screen.getByRole('button', { name: '删除分镜1' })); });
      await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
      expect(mocks.deleteStoryboard).toHaveBeenCalledWith(1, 101);
      expect(mocks.updateStoryboard).not.toHaveBeenCalled();
    });

    it('resumes the pending prompt save if deletion fails', async () => {
      render(<ProductionWorkbench />);
      const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      mocks.deleteStoryboard.mockRejectedValueOnce(new Error('offline'));
      vi.useFakeTimers();
      editor.textContent = '删除失败后保留的提示词';
      fireEvent.input(editor);
      fireEvent.blur(editor);
      await act(async () => { fireEvent.click(screen.getByRole('button', { name: '删除分镜1' })); });
      expect(mocks.updateStoryboard).not.toHaveBeenCalled();
      await act(async () => { await vi.advanceTimersByTimeAsync(2500); });
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101, expect.objectContaining({
        videoPrompt: '删除失败后保留的提示词',
      }));
    });

    it('uses the latest prompt when generating before the delay expires', async () => {
      render(<ProductionWorkbench />);
      const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      vi.useFakeTimers();
      editor.textContent = '立即生成使用的最新提示词';
      fireEvent.input(editor);
      fireEvent.blur(editor);
      await act(async () => {
        fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' }));
      });
      expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1, expect.objectContaining({
        prompt: expect.stringContaining('立即生成使用的最新提示词'),
      }), true);
      const saveCount = mocks.updateStoryboard.mock.calls.length;
      await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
      expect(mocks.updateStoryboard).toHaveBeenCalledTimes(saveCount);
    });
  });

  it.each(['saving', 'creating'] as const)('discards the old project video result while %s after navigation', async (phase) => {
    let finish!: (value: unknown) => void;
    const pending = new Promise(resolve => { finish = resolve; });
    if (phase === 'saving') mocks.updateStoryboard.mockReturnValueOnce(pending);
    else mocks.createAiVideoTask.mockReturnValueOnce(pending);
    const view = render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '生成分镜1视频' }));
    await waitFor(() => expect(phase === 'saving' ? mocks.updateStoryboard : mocks.createAiVideoTask).toHaveBeenCalledTimes(1));
    mocks.projectId = '2';
    view.rerender(<ProductionWorkbench />);
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(2));
    await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    await act(async () => {});
    const currentPrompt = screen.getByRole('textbox', { name: '分镜1视频提示词' }).textContent;
    mocks.successMessage.mockClear();
    mocks.pollVideoTask.mockClear();
    await act(async () => finish({ data: phase === 'saving' ? {} : {
      id: 98001, storyboardId: 101, status: 'GENERATING', results: [],
    } }));
    expect(mocks.createAiVideoTask).toHaveBeenCalledTimes(phase === 'saving' ? 0 : 1);
    expect(mocks.pollVideoTask).not.toHaveBeenCalled();
    expect(mocks.successMessage).not.toHaveBeenCalledWith('视频任务已创建');
    expect(screen.getByRole('textbox', { name: '分镜1视频提示词' }).textContent).toBe(currentPrompt);
    expect(screen.queryByRole('region', { name: '分镜1视频生成进度' })).not.toBeInTheDocument();
  });

  it('waits for the latest prompt document to save before creating a video task', async () => {
    let resolveSave: (value: unknown) => void = () => undefined;
    mocks.updateStoryboard.mockImplementationOnce(() => new Promise((resolve) => { resolveSave = resolve; }));
    render(<ProductionWorkbench />);
    const generate = await screen.findByRole('button', { name: '生成分镜1视频' });
    fireEvent.click(generate);

    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101, expect.objectContaining({
      promptDocument: expect.objectContaining({ nodes: expect.arrayContaining([expect.objectContaining({ sourceType: 'STORYBOARD_FIRST_FRAME', sourceId: 101 })]) }),
    })));
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    resolveSave({ data: {} });
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalled());
  });

  it('keeps the original excerpt separate from the editable storyboard description and prompt', async () => {
    const sourceText = '52-1 日 内 客厅\n▲他推开门。\n夏：是谁？';
    setupWorkspaceResponse({ storyboards: [{
      id: 301, shotNo: 1, episodeNo: 1, durationSeconds: 5,
      visualDescription: '[机位] 特写', videoPrompt: '缓慢推进',
      shotPlan: { sourceText, freeform: true, shots: [] },
    }] });
    render(<ProductionWorkbench />);
    const source = await screen.findByLabelText('分镜1剧本原文');
    expect(source).toHaveValue(sourceText);
    expect(source).toHaveAttribute('readonly');
    fireEvent.blur(source);
    expect(mocks.updateStoryboard).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '编辑分镜描述' }));
    expect(screen.getByLabelText('分镜1分镜描述')).toHaveValue('[机位] 特写');
    fireEvent.click(screen.getByRole('button', { name: '查看原文' }));
    expect(screen.getByLabelText('分镜1剧本原文')).toHaveValue(sourceText);
    expect(screen.getByLabelText('分镜1视频提示词')).toHaveTextContent('缓慢推进');
  });

  it('does not overwrite a just-edited script while saving the video prompt', async () => {
    let finishScriptSave: (value: unknown) => void = () => undefined;
    mocks.updateStoryboard.mockImplementationOnce(() => new Promise((resolve) => { finishScriptSave = resolve; }));
    render(<ProductionWorkbench />);
    const script = await screen.findByRole('textbox', { name: '分镜1剧本原文' });
    fireEvent.change(script, { target: { value: '▲停车场\n最新画面描述' } });
    fireEvent.blur(script);
    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledTimes(1));
    fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' }));
    finishScriptSave({ data: {} });

    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledTimes(2));
    expect(mocks.updateStoryboard).toHaveBeenLastCalledWith(1, 101, expect.objectContaining({
      visualDescription: '最新画面描述',
    }));
  });

  it('allows text-only video creation without any image reference', async () => {
    setupWorkspaceResponse({ storyboards: [{
      id: 301, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 5,
      videoPrompt: '没有图片', promptDocument: { version: 2, nodes: [{ type: 'text', text: '没有图片' }] },
    }] });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '生成分镜1视频' }));
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1,
      expect.objectContaining({ storyboardId: 301, prompt: '没有图片' }), true));
    expect(mocks.confirmPointEstimates).toHaveBeenCalledTimes(1);
    expect(mocks.confirmMissingImages).not.toHaveBeenCalled();
  });

  it.each([[4422, 'ASSET_PENDING'], [null, 'ASSET_PENDING'], [4422, 'RESOLVED']] as const)('asks before skipping unavailable image variant %s (%s) and keeps the bindings', async (variantId, resolutionStatus) => {
    const original = pendingImageStoryboard();
    const shot = { ...original,
      assetReferences: [{ ...original.assetReferences[0], variantId, resolutionStatus, imageUrl: null }],
      promptDocument: variantId && resolutionStatus === 'ASSET_PENDING' ? original.promptDocument
        : { version: 2, nodes: [{ type: 'text', text: '王大山在卧室' }] },
    };
    setupWorkspaceResponse({ storyboards: [shot] });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '生成分镜1视频' }));
    await waitFor(() => expect(mocks.confirmMissingImages).toHaveBeenCalledTimes(1));
    expect(mocks.confirmPointEstimates).not.toHaveBeenCalled();
    expect(mocks.updateStoryboard).not.toHaveBeenCalled();
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    const dialog = mocks.confirmMissingImages.mock.calls[0][0];
    expect(dialog.okText).toBe('跳过缺图继续生成');
    await act(async () => dialog.onOk());
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1,
      expect.objectContaining({ storyboardId: 301, skipUnavailableImages: true }), true));
    const operation = mocks.confirmPointEstimates.mock.calls[0][0][0];
    expect(operation.data).toEqual({ ...mocks.createAiVideoTask.mock.calls[0][1], promptDocument: shot.promptDocument });
    expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 301,
      expect.objectContaining({ promptDocument: shot.promptDocument }));
    expect(mocks.replaceStoryboardAssetReferences).not.toHaveBeenCalled();
  });

  it('keeps the valid first frame and image bindings when skipping one missing image', async () => {
    const pending = pendingImageStoryboard();
    const shot = { ...pending, firstFrameUrl: '/existing-frame.png', assetReferences: [
      ...pending.assetReferences,
      { assetType: 'SCENE', assetId: 811, variantId: 4423, sourceName: '卧室',
        referenceRole: 'MAIN', sortOrder: 1, resolutionStatus: 'RESOLVED', imageUrl: '/bedroom.png',
        sourceType: 'AI', lockedByUser: false },
    ] };
    setupWorkspaceResponse({ storyboards: [shot] });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '生成分镜1视频' }));
    await waitFor(() => expect(mocks.confirmMissingImages).toHaveBeenCalledTimes(1));
    const dialog = mocks.confirmMissingImages.mock.calls[0][0];
    expect(dialog.okText).toBe('跳过缺图继续生成');
    await act(async () => dialog.onOk());
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1,
      expect.objectContaining({ storyboardId: 301, skipUnavailableImages: true, firstFrameUrl: '/existing-frame.png' }), true));
    expect(mocks.createAiVideoTask.mock.calls[0][1].textOnly).not.toBe(true);
    expect(mocks.replaceStoryboardAssetReferences).not.toHaveBeenCalled();
  });

  it('cancels the pending-image choice without estimating or submitting a video', async () => {
    setupWorkspaceResponse({ storyboards: [pendingImageStoryboard()] });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '生成分镜1视频' }));
    await waitFor(() => expect(mocks.confirmMissingImages).toHaveBeenCalledTimes(1));
    await act(async () => mocks.confirmMissingImages.mock.calls[0][0].onCancel());
    expect(mocks.confirmPointEstimates).not.toHaveBeenCalled();
    expect(mocks.updateStoryboard).not.toHaveBeenCalled();
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
  });

  it('estimates a mixed batch once and skips missing images only in affected storyboards', async () => {
    const pending = pendingImageStoryboard();
    const ready = { ...pendingImageStoryboard(), id: 302, shotNo: 2, assetReferences: [],
      firstFrameUrl: '/ready.png', promptDocument: { version: 2, nodes: [{ type: 'text', text: '已有首帧' }] } };
    setupWorkspaceResponse({ storyboards: [pending, ready] });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: /批量生成视频/ }));
    const picker = await screen.findByRole('dialog', { name: '批量生成视频' });
    await within(picker).findByRole('checkbox', { name: '选择分镜1' });
    fireEvent.click(within(picker).getByRole('button', { name: '全选' }));
    fireEvent.click(within(picker).getByRole('button', { name: '生成所选视频' }));
    await waitFor(() => expect(mocks.confirmMissingImages).toHaveBeenCalledTimes(1));
    expect(mocks.confirmPointEstimates).not.toHaveBeenCalled();
    await act(async () => mocks.confirmMissingImages.mock.calls[0][0].onOk());
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledTimes(2));
    expect(mocks.confirmPointEstimates).toHaveBeenCalledTimes(1);
    const operations = mocks.confirmPointEstimates.mock.calls[0][0];
    for (const [, values] of mocks.createAiVideoTask.mock.calls) {
      expect(operations.find((op: any) => op.data.storyboardId === values.storyboardId).data)
        .toEqual(expect.objectContaining(values));
    }
    expect(operations.find((op: any) => op.data.storyboardId === 301).data.skipUnavailableImages).toBe(true);
    expect(operations.find((op: any) => op.data.storyboardId === 302).data.skipUnavailableImages).not.toBe(true);
  });

  it('shows a newly created video task in the right preview before polling returns, updates progress, and displays the result', async () => {
    let updateExecution!: (task: AiVideoTask) => void;
    let finishExecution!: (task: AiVideoTask) => void;
    mocks.pollVideoTask.mockImplementation((_id, _read, onUpdate) => {
      updateExecution = onUpdate;
      return new Promise((resolve) => { finishExecution = resolve; });
    });
    render(<ProductionWorkbench />);
    const generate = await screen.findByRole('button', { name: '生成分镜1视频' });
    fireEvent.click(generate);
    const progress = await screen.findByRole('region', { name: '分镜1视频生成进度' });
    const preview = screen.getByRole('region', { name: '分镜1视频预览区' });
    expect(preview).toContainElement(progress);
    expect(generate.closest('.storyboard-prompt-panel')).not.toContainElement(progress);
    expect(within(progress).getByText('正在生成')).toBeInTheDocument();
    expect(within(progress).getByText('0%')).toBeInTheDocument();
    expect(within(progress).getByText('任务已创建，正在排队')).toBeInTheDocument();
    expect(generate).toBeDisabled();
    expect(within(screen.getByRole('region', { name: '分镜2视频预览区' })).queryByText('正在生成')).not.toBeInTheDocument();

    act(() => updateExecution({ id: 9002, storyboardId: 101, status: 'GENERATING', executionPhase: 'VIDEO_QUERY', progress: 42 } as AiVideoTask));
    expect(within(progress).getByText('42%')).toBeInTheDocument();
    expect(within(progress).getByText('视频正在生成，请稍候')).toBeInTheDocument();
    expect(within(progress).getByRole('progressbar')).toHaveAttribute('value', '42');
    expect(generate.closest('.storyboard-prompt-panel')).not.toHaveTextContent('execution:RUNNING');
    mocks.queryAiVideoTasks.mockResolvedValue({ data: [{
      id: 9002, projectId: 1, storyboardId: 101, status: 'SUCCEEDED', results: [{
        id: 9102, taskId: 9002, storyboardId: 101, videoUrl: '/ready-video.mp4',
        coverUrl: '/ready-cover.png', isSelected: true, status: 'SUCCEEDED',
      }],
    }] });
    await act(async () => { finishExecution({ id: 9002, storyboardId: 101, status: 'SUCCEEDED', progress: 100 } as AiVideoTask); });
    await waitFor(() => expect(screen.queryByRole('region', { name: '分镜1视频生成进度' })).not.toBeInTheDocument());
    expect(await screen.findByAltText('分镜1成片预览')).toHaveAttribute('src', '/ready-cover.png');
    expect(await screen.findByAltText('分镜1视频版本9102缩略图')).toHaveAttribute('src', '/ready-cover.png');
    fireEvent.click(await screen.findByRole('button', { name: '播放分镜1成片预览' }));
    expect(await screen.findByLabelText('分镜1成片预览')).toHaveAttribute('src', '/ready-video.mp4');
    expect(generate).not.toBeDisabled();
  });

  it.each(['PENDING', 'SUBMITTING', 'GENERATING'])('restores the %s video task in its right preview without an execution snapshot', async (status) => {
    mocks.pollExecution.mockReturnValue(new Promise(() => {}));
    setupWorkspaceResponse({ videoTasks: [{
      id: 9003, projectId: 1, storyboardId: 101, status, executionId: 7003, results: [],
    }] });
    render(<ProductionWorkbench />);
    const progress = await screen.findByRole('region', { name: '分镜1视频生成进度' });
    expect(screen.getByRole('region', { name: '分镜1视频预览区' })).toContainElement(progress);
    expect(within(progress).getByText('正在生成')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '生成分镜1视频' })).toBeDisabled();
  });

  it('keeps the same preview generating through intelligent avatar preparation without flashing a failure', async () => {
    let update!: (task: AiVideoTask) => void;
    mocks.pollVideoTask.mockImplementation((_id, _read, onUpdate) => { update=onUpdate;return new Promise(() => {}); });
    const task={ id: 9003, projectId: 1, storyboardId: 101, modelId: 10, providerCode: 'VOLCENGINE_ARK', model: 'video-model', prompt: 'Video prompt', firstFrameUrl: null, durationSeconds: 5, aspectRatio: '16:9', status: 'GENERATING', results: [] } satisfies AiVideoTask;
    setupWorkspaceResponse({ videoTasks: [task] });
    render(<ProductionWorkbench />);
    await screen.findByRole('region', { name: '分镜1视频生成进度' });
    act(() => update({ ...task, executionPhase: 'AVATAR_PREPARING' }));
    expect(screen.getByText('智能虚拟化中')).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: '分镜1视频生成错误' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '生成分镜1视频' })).toBeDisabled();
    act(() => update({ ...task, executionId: 7004, executionPhase: 'VIDEO_QUERY' }));
    expect(screen.getByText('正在生成')).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: '分镜1视频生成错误' })).not.toBeInTheDocument();
  });

  it('shows final failure from the logical video task after recovery has stopped', async () => {
    let updateExecution!: (task: AiVideoTask) => void;
    mocks.pollVideoTask.mockImplementation((_id, _read, onUpdate) => {
      updateExecution = onUpdate;
      return new Promise(() => {});
    });
    setupWorkspaceResponse({ videoTasks: [{
      id: 9003, projectId: 1, storyboardId: 101, status: 'GENERATING', executionId: 7003, results: [],
    }] });
    render(<ProductionWorkbench />);
    await screen.findByRole('region', { name: '分镜1视频生成进度' });
    act(() => updateExecution({ id: 9003, storyboardId: 101, status: 'FAILED', errorMessage: '视频生成失败' } as AiVideoTask));
    expect(screen.queryByRole('region', { name: '分镜1视频生成进度' })).not.toBeInTheDocument();
    expect(within(screen.getByRole('region', { name: '分镜1视频预览区' })).getByRole('alert')).toHaveTextContent('视频生成失败');
    expect(screen.queryByText('execution:FAILED')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '生成分镜1视频' })).not.toBeDisabled();
  });

  it('shows the detailed video failure only in the right preview and lets the user close it', async () => {
    const failure = '服务商提交失败：HTTP 400，参考图片未通过检测。Request id: failed-video-9003';
    setupWorkspaceResponse({ videoTasks: [{
      id: 9003, storyboardId: 101, status: 'FAILED', errorMessage: failure, results: [],
      execution: { id: 7003, status: 'FAILED', errorMessage: '本次任务未完成', retryable: true },
    }] });
    render(<ProductionWorkbench />);
    const error = await screen.findByRole('region', { name: '分镜1视频生成错误' });
    const preview = screen.getByRole('region', { name: '分镜1视频预览区' });
    const generate = screen.getByRole('button', { name: '生成分镜1视频' });
    expect(preview).toContainElement(error);
    expect(within(error).getByRole('alert')).toHaveTextContent('视频生成失败');
    expect(screen.queryByText(failure)).not.toBeInTheDocument();
    fireEvent.click(within(error).getByRole('button', { name: '查看分镜1错误详情' }));
    expect(screen.getByRole('dialog', { name: '分镜1 · 错误详情' })).toHaveTextContent(failure);
    fireEvent.click(within(screen.getByRole('dialog', { name: '分镜1 · 错误详情' })).getByRole('button', { name: '取消' }));
    expect(generate.closest('.storyboard-prompt-panel')).not.toHaveTextContent(failure);
    expect(screen.queryByText('本次任务未完成')).not.toBeInTheDocument();
    expect(within(error).getByRole('button', { name: '重新生成分镜1视频' })).toBeInTheDocument();
    expect(generate).not.toBeDisabled();

    fireEvent.click(within(error).getByRole('button', { name: '关闭分镜1视频错误' }));
    expect(error).not.toBeInTheDocument();
    expect(screen.queryByText(failure)).not.toBeInTheDocument();
    expect(within(preview).getByRole('button', { name: '播放分镜1成片预览' })).toBeInTheDocument();
    expect(generate).not.toBeDisabled();
    expect(mocks.cancelAiVideoTask).not.toHaveBeenCalled();
    expect(mocks.regenerateAiVideoTask).not.toHaveBeenCalled();
  });

  it('keeps a closed failure hidden during polling but shows the same error for a new video task', async () => {
    const updates = new Map<number, (task: AiVideoTask) => void>();
    const failure = '服务商提交失败：HTTP 400';
    mocks.pollVideoTask.mockImplementation((id, _read, onUpdate) => {
      updates.set(id, onUpdate);
      return new Promise(() => {});
    });
    setupWorkspaceResponse({ videoTasks: [{
      id: 9003, storyboardId: 101, status: 'GENERATING', executionId: 7003, results: [],
    }] });
    render(<ProductionWorkbench />);
    await screen.findByRole('region', { name: '分镜1视频生成进度' });
    act(() => updates.get(9003)?.({ id: 9003, storyboardId: 101, status: 'FAILED', errorMessage: failure } as AiVideoTask));
    fireEvent.click(await screen.findByRole('button', { name: '关闭分镜1视频错误' }));
    act(() => updates.get(9003)?.({ id: 9003, storyboardId: 101, status: 'FAILED', errorMessage: failure } as AiVideoTask));
    expect(screen.queryByRole('region', { name: '分镜1视频生成错误' })).not.toBeInTheDocument();

    mocks.createAiVideoTask.mockResolvedValueOnce({ data: {
      id: 9004, storyboardId: 101, status: 'PENDING', executionId: 7004, results: [],
    } });
    fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' }));
    await screen.findByRole('region', { name: '分镜1视频生成进度' });
    act(() => updates.get(9004)?.({ id: 9004, storyboardId: 101, status: 'FAILED', errorMessage: failure } as AiVideoTask));
    expect(await screen.findByRole('region', { name: '分镜1视频生成错误' })).toHaveTextContent('视频生成失败');
    fireEvent.click(screen.getByRole('button', { name: '查看分镜1错误详情' }));
    expect(screen.getByRole('dialog', { name: '分镜1 · 错误详情' })).toHaveTextContent(failure);
  });

  it('closes only the corresponding storyboard error and restores its empty preview', async () => {
    setupWorkspaceResponse({ videoTasks: [
      { id: 9003, storyboardId: 101, status: 'FAILED', errorMessage: '分镜1失败原因', results: [] },
      { id: 9004, storyboardId: 102, status: 'FAILED', errorMessage: '分镜2失败原因', results: [] },
    ] });
    render(<ProductionWorkbench />);
    await screen.findByRole('region', { name: '分镜1视频生成错误' });
    const secondError = await screen.findByRole('region', { name: '分镜2视频生成错误' });
    fireEvent.click(within(secondError).getByRole('button', { name: '关闭分镜2视频错误' }));
    expect(secondError).not.toBeInTheDocument();
    expect(screen.getByRole('region', { name: '分镜1视频生成错误' })).toHaveTextContent('视频生成失败');
    fireEvent.click(screen.getByRole('button', { name: '查看分镜1错误详情' }));
    expect(screen.getByRole('dialog', { name: '分镜1 · 错误详情' })).toHaveTextContent('分镜1失败原因');
    expect(within(screen.getByRole('region', { name: '分镜2视频预览区' })).getByText('请先完成分镜视频生成')).toBeInTheDocument();
  });

  it('uses a newly selected first-frame result without reloading the storyboard page', async () => {
    setupWorkspaceResponse({
      storyboards: [{ id: 301, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 5, videoPrompt: '镜头提示', promptDocument: { version: 2, nodes: [{ type: 'text', text: '镜头提示' }] }, firstFrameUrl: null }],
      imageTasks: [{ id: 801, targetType: 'STORYBOARD', targetId: 301, status: 'SUCCESS', results: [{ id: 811, selected: true, status: 'ACTIVE', imageUrl: '/first-frame.png', thumbnailUrl: '/first-frame-thumb.png' }] }],
    });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '查看分镜1首帧' }));
    await screen.findByAltText('分镜1主预览');
    fireEvent.click(await screen.findByRole('button', { name: '生成分镜1视频' }));

    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 301, expect.objectContaining({
      promptDocument: expect.objectContaining({ nodes: expect.arrayContaining([expect.objectContaining({ sourceType: 'STORYBOARD_FIRST_FRAME', sourceId: 301 })]) }),
    })));
    expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1, expect.objectContaining({ firstFrameUrl: '/first-frame.png' }), true);
  });

  it('selects a completed image result as the storyboard first frame', async () => {
    setupWorkspaceResponse({
      storyboards: [{ id: 301, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 5, videoPrompt: '镜头提示', firstFrameUrl: null }],
      imageTasks: [
        { id: 802, targetType: 'STORYBOARD', targetId: 301, status: 'PENDING', createdAt: '2026-09-24', results: [] },
        { id: 801, targetType: 'STORYBOARD', targetId: 301, status: 'SUCCESS', createdAt: '2026-09-23', results: [{ id: 811, selected: false, status: 'ACTIVE', imageUrl: '/first-frame.png', thumbnailUrl: '/first-frame-thumb.png' }] },
      ],
    });
    mocks.selectAiImageResult.mockResolvedValue({ data: { id: 811, selected: true, status: 'ACTIVE', targetId: 301, imageUrl: '/first-frame.png' } });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '设为分镜1首帧' }));

    await waitFor(() => expect(mocks.selectAiImageResult).toHaveBeenCalledWith(1, 811));
    const editor = screen.getByRole('textbox', { name: '分镜1视频提示词' });
    await waitFor(() => expect(editor.querySelector('[data-source-type="STORYBOARD_FIRST_FRAME"]')).not.toBeNull());
  });

  it('binds a generated video result as the current storyboard video', async () => {
    setupWorkspaceResponse({ videoTasks: [{
      id: 9001, storyboardId: 101, status: 'SUCCEEDED', results: [{ id: 9101, taskId: 9001, storyboardId: 101, videoUrl: '/video.mp4', isSelected: false }],
    }] });
    mocks.bindAiVideoResultToStoryboard.mockResolvedValue({ data: { id: 9101, storyboardId: 101, videoUrl: '/video.mp4', isSelected: true } });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '设为当前分镜视频' }));
    await waitFor(() => expect(mocks.bindAiVideoResultToStoryboard).toHaveBeenCalledWith(1, 9101));
    expect(await screen.findByText('当前分镜视频')).toBeInTheDocument();
  });

  it('loads storyboard image history only when opened and pages to an old candidate', async () => {
    mocks.queryAiImageResults.mockImplementation((_projectId, params) => Promise.resolve({
      data: params.current === 2
        ? { data: [{ id: 825, taskId: 80, targetType: 'STORYBOARD', targetId: 101,
          imageUrl: '/old-display.png', thumbnailUrl: '/old-display.png', selected: false, status: 'ACTIVE' }],
          current: 2, pageSize: 20, total: 21 }
        : { data: [], current: 1, pageSize: 20, total: 21 },
    }));
    mocks.selectAiImageResult.mockResolvedValue({ data: { id: 825, selected: true } });
    render(<ProductionWorkbench />);
    expect(mocks.queryAiImageResults).not.toHaveBeenCalled();

    fireEvent.click((await screen.findAllByRole('button', { name: '选择历史首帧' }))[0]);
    await waitFor(() => expect(mocks.queryAiImageResults).toHaveBeenCalledWith(
      1, { targetType: 'STORYBOARD', targetId: 101, current: 1, pageSize: 20 },
      expect.anything(),
    ));
    fireEvent.click(await screen.findByTitle('下一页'));
    fireEvent.click(await screen.findByRole('button', { name: '设为首帧' }));
    await waitFor(() => expect(mocks.selectAiImageResult).toHaveBeenCalledWith(1, 825));
  });

  it('loads storyboard video history only when its selector opens', async () => {
    mocks.queryAiVideoResults.mockResolvedValue({
      data: { data: [{ id: 925, taskId: 90, storyboardId: 101,
        videoUrl: '/api/projects/1/ai-video-results/925/playback',
        coverUrl: '/api/projects/1/ai-video-results/925/cover', isSelected: false, status: 'ACTIVE' }],
        current: 1, pageSize: 20, total: 1 },
    });
    mocks.bindAiVideoResultToStoryboard.mockResolvedValue({ data: { id: 925, isSelected: true } });
    render(<ProductionWorkbench />);
    expect(mocks.queryAiVideoResults).not.toHaveBeenCalled();

    fireEvent.click((await screen.findAllByRole('button', { name: '选择历史视频' }))[0]);
    await waitFor(() => expect(mocks.queryAiVideoResults).toHaveBeenCalledWith(
      1, { storyboardId: 101, current: 1, pageSize: 20 },
      expect.anything(),
    ));
    fireEvent.click(await screen.findByRole('button', { name: '设为当前视频' }));
    await waitFor(() => expect(mocks.bindAiVideoResultToStoryboard).toHaveBeenCalledWith(1, 925));
  });

  it('loads later asset-variant pages from the storyboard selector', async () => {
    const primary = { id: 11, assetType: 'CHARACTER', assetId: 1, name: '主形象',
      generationStatus: 'COMPLETED', currentImageResultId: 81,
      currentImageThumbnailUrl: '/primary.png', primary: true, usable: true };
    setupWorkspaceResponse({
      characters: [{ id: 1, name: 'Serena', visual: {
        summaryOnly: false, variantCount: 25, total: 25, current: 1, pageSize: 20,
        primaryVariant: primary, variants: [primary], generationSummary: {}, episodeBindings: [],
      } }],
      storyboards: [{ id: 301, shotNo: 1, episodeNo: 1, characters: 'Serena', scene: '',
        visualDescription: '镜头', durationSeconds: 5, videoPrompt: '镜头提示',
        assetReferences: [{ id: 1, assetType: 'CHARACTER', assetId: 1, assetName: 'Serena',
          variantId: 11, variantName: '主形象', referenceRole: 'VISIBLE', sortOrder: 0,
          resolutionStatus: 'RESOLVED', sourceType: 'MANUAL', lockedByUser: true }],
      }],
    });
    mocks.queryAssetVisualWorkspace.mockResolvedValue({ data: {
      variantCount: 25, total: 25, current: 2, pageSize: 20, primaryVariant: primary,
      variants: [{ ...primary, id: 25, name: '第25形象', primary: false }],
      generationSummary: {}, episodeBindings: [],
    } });
    render(<ProductionWorkbench />);

    fireEvent.click(await screen.findByRole('button', { name: '加载更多角色形态' }));
    await waitFor(() => expect(mocks.queryAssetVisualWorkspace).toHaveBeenCalledWith(
      1, 'CHARACTER', 1,
      { current: 2, pageSize: 20, selectedVariantId: 11 },
    ));
  });

  it('ignores a stale candidate page response after a newer page wins', async () => {
    let resolveSecond!: (value: unknown) => void;
    const second = new Promise((resolve) => { resolveSecond = resolve; });
    mocks.queryAiImageResults.mockImplementation((_projectId, params) => {
      if (params.current === 2) return second;
      return Promise.resolve({ data: {
        data: params.current === 3
          ? [{ id: 830, taskId: 83, targetType: 'STORYBOARD', targetId: 101,
            imageUrl: '/page-3.png', thumbnailUrl: '/page-3.png', selected: false, status: 'ACTIVE' }]
          : [],
        current: params.current || 1, pageSize: 20, total: 60,
      } });
    });
    render(<ProductionWorkbench />);
    fireEvent.click((await screen.findAllByRole('button', { name: '选择历史首帧' }))[0]);
    await screen.findByTitle('下一页');
    fireEvent.click(screen.getByTitle('下一页'));
    fireEvent.click(screen.getByRole('button', { name: '跳到第3页' }));
    expect(await screen.findByAltText('首帧候选830')).toBeInTheDocument();

    await act(async () => resolveSecond({ data: {
      data: [{ id: 820, thumbnailUrl: '/page-2.png', selected: false, status: 'ACTIVE' }],
      current: 2, pageSize: 20, total: 60,
    } }));
    expect(screen.queryByAltText('首帧候选820')).not.toBeInTheDocument();
    expect(screen.getByAltText('首帧候选830')).toBeInTheDocument();
  });

  it('renders the storyboard section from the screenshot and switches episodes', async () => {
    render(<ProductionWorkbench />);

    await waitFor(() => {
      expect(mocks.queryScriptPageWorkspace).not.toHaveBeenCalled();
      expect(mocks.queryAssetSettingsSummary).toHaveBeenCalledWith(1);
      expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(1);
      expect(mocks.queryScriptWorkspace).not.toHaveBeenCalled();
      expect(mocks.queryStoryboardMedia).toHaveBeenCalledWith(1, [101, 102, 201], expect.anything());
    });

    expect(screen.getByText('分镜表')).toBeInTheDocument();
    expect(screen.getByText('批量生成视频')).toBeInTheDocument();
    expect(screen.getByText('致命捉迷藏')).toBeInTheDocument();
    expect(await screen.findByText('第一集概要')).toBeInTheDocument();
    expect(screen.getByText('分镜1')).toBeInTheDocument();
    expect(screen.getByText('分镜2')).toBeInTheDocument();
    expect(screen.getAllByText('全能参考生视频').length).toBeGreaterThan(0);
    expect(screen.queryByText('首尾帧生视频')).not.toBeInTheDocument();
    expect(
      screen.getAllByDisplayValue(/停车场，灰色轿车的车主卸下货物/).length,
    ).toBeGreaterThan(0);
    expect(screen.getAllByText('李慧 - 李慧').length).toBeGreaterThan(0);
    expect(screen.getAllByText('停车场 - 停车场').length).toBeGreaterThan(0);
    expect(
      screen.getAllByText('场景参考来源：剧集首选形象').length,
    ).toBeGreaterThan(0);
    expect(
      screen.getAllByText('灰色轿车后备箱 - 灰色轿车后备箱').length,
    ).toBeGreaterThan(0);
    expect(screen.getAllByText('3D导演台').length).toBeGreaterThan(0);
    expect(
      screen.getAllByRole('textbox', { name: /视频提示词/ })[0],
    ).toHaveTextContent(/停车场首帧提示词|写实都市|镜头1/);
    expect(screen.getAllByText('当前预览').length).toBeGreaterThan(0);

    fireEvent.click(screen.getByRole('button', { name: '2' }));

    await waitFor(() => {
      expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(1, {
        episodeNo: 2,
        current: 1,
        pageSize: 20,
      });
    });
    expect(screen.getByText('夜色警报')).toBeInTheDocument();
    expect(await screen.findByText('第二集概要')).toBeInTheDocument();
    expect(screen.queryByText('第一集概要')).not.toBeInTheDocument();
    expect(screen.getByText('分镜1')).toBeInTheDocument();
    expect(screen.getAllByDisplayValue(/别出声/).length).toBeGreaterThan(0);
    expect(screen.queryByText('分镜2')).not.toBeInTheDocument();
  });

  it('exposes only working controls and copies the persisted prompt', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: { writeText },
    });
    render(<ProductionWorkbench />);

    const copyPrompt = await screen.findByRole('button', { name: '复制分镜1提示词' });
    const toolbar = copyPrompt.parentElement as HTMLElement;
    expect(within(toolbar).getAllByRole('button').map((button) => button.getAttribute('aria-label'))
      .filter((label) => !label?.startsWith('引用素材 ')))
      .toEqual(['上传分镜1参考图片', '添加提示词引用', '复制分镜1提示词']);
    expect(within(toolbar).getByRole('button', { name: '添加提示词引用' })).toHaveTextContent('@');
    expect(copyPrompt).toHaveTextContent('copy');
    expect(screen.queryByRole('button', { name: '分镜表' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '详情' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '更多角色操作' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '更多场景操作' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '更多道具操作' })).not.toBeInTheDocument();
    expect(screen.queryByText('首尾帧生视频')).not.toBeInTheDocument();

    fireEvent.click(copyPrompt);

    await waitFor(() => expect(writeText).toHaveBeenCalledWith(expect.stringContaining('停车场')));
  });

  it('inserts uploaded images into the latest prompt and persists a reusable image reference', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    mocks.startUpload.mockResolvedValue({ attempt: Promise.resolve({ sessionToken: 'token' }), cancel: vi.fn() });
    mocks.bindImageUpload.mockResolvedValue({ success: true, data: { materialId: 550, name: '构图.png' } });
    const view = render(<ProductionWorkbench />);
    const editor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    editor.textContent = '上传时编辑的提示词';
    fireEvent.input(editor);
    fireEvent.change(screen.getByLabelText('选择分镜1本地图片'), {
      target: { files: [new File(['image'], '构图.png', { type: 'image/png' })] },
    });
    await waitFor(() => expect(mocks.bindImageUpload).toHaveBeenCalledWith(1, 101, 'token', '构图.png'));
    await waitFor(() => expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101, expect.objectContaining({
      promptDocument: { version: 2, nodes: expect.arrayContaining([
        { type: 'text', text: '上传时编辑的提示词' },
        { type: 'text', text: ' ' },
        { type: 'mention', mediaType: 'IMAGE', sourceType: 'IMAGE_MATERIAL', sourceId: 550, displayName: '构图.png' },
      ]) },
    })));
    expect(within(editor).getByAltText('构图.png参考图')).toHaveAttribute('src', '/api/projects/1/image-materials/550/thumbnail');
    fireEvent.click(screen.getAllByRole('button', { name: '添加提示词引用' })[0]);
    expect(await screen.findAllByRole('button', { name: '引用素材 构图.png' })).not.toHaveLength(0);
    const saved = mocks.updateStoryboard.mock.calls.at(-1)?.[2];
    const response = await mocks.queryStoryboardEditorPage();
    view.unmount();
    setupWorkspaceResponse({ storyboards: [{ ...response.data.storyboards[0], ...saved }] });
    render(<ProductionWorkbench />);
    const restored = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    expect(within(restored).getByAltText('构图.png参考图')).toHaveAttribute('src', '/api/projects/1/image-materials/550/thumbnail');
    expect(restored).toHaveTextContent('上传时编辑的提示词');
  });

  it('creates a real voice task from the storyboard dialogue', async () => {
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '分镜1自定义音色' }));
    fireEvent.change(screen.getByRole('textbox', { name: '分镜1音色ID' }), {
      target: { value: 'female-cn-01' },
    });
    fireEvent.click(screen.getByRole('button', { name: '生成语音' }));

    await waitFor(() => expect(mocks.createAiVoiceTask).toHaveBeenCalledWith(1, {
      storyboardId: 101,
      voiceType: 'DIALOGUE',
      speakerName: '李慧',
      voiceId: 'female-cn-01',
      textContent: expect.stringContaining('停车场'),
      speed: 1,
      pitch: 1,
      volume: 1,
    }));
  });

  it('persists clearing storyboard asset selections', async () => {
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '清空分镜1出镜角色' }));
    fireEvent.click(screen.getByRole('button', { name: '清空分镜1场景' }));
    fireEvent.click(screen.getByRole('button', { name: '清空分镜1场景道具' }));

    await waitFor(() => {
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101, expect.objectContaining({ characters: '' }));
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101, expect.objectContaining({ scene: '' }));
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101, expect.objectContaining({ props: '' }));
    });
  });

  it('opens the complete episode summary, highlights and ending hook in a details modal', async () => {
    setupWorkspaceResponse({ episodes: [{
      episodeId: 1001,
      episodeNo: 1,
      title: '致命捉迷藏',
      formalSummary: {
        id: 1,
        schemaVersion: 1,
        source: 'AI',
        content: {
          summary: '第一集概要',
          highlights: ['后备箱成为关键线索'],
          endingHook: '车内传来异响',
        },
      },
    }] });
    render(<ProductionWorkbench />);
    await screen.findByText('第一集概要');
    expect(screen.queryByRole('dialog', { name: '本集详情' })).not.toBeInTheDocument();
    expect(screen.queryByText('后备箱成为关键线索')).not.toBeInTheDocument();
    expect(screen.queryByText('车内传来异响')).not.toBeInTheDocument();
    fireEvent.click(await screen.findByRole('button', { name: '查看本集详情' }));

    const details = screen.getByRole('dialog', { name: '本集详情' });
    expect(within(details).getByText('第一集概要')).toBeInTheDocument();
    expect(within(details).getByText('关键剧情节点')).toBeInTheDocument();
    expect(within(details).getByText('后备箱成为关键线索')).toBeInTheDocument();
    expect(within(details).getByText('车内传来异响')).toBeInTheDocument();
    fireEvent.click(within(details).getByRole('button', { name: '取消' }));
    expect(screen.queryByRole('dialog', { name: '本集详情' })).not.toBeInTheDocument();
    expect(screen.queryByText('后备箱成为关键线索')).not.toBeInTheDocument();
    expect(await screen.findByText('第一集概要')).toBeInTheDocument();
  });

  it('switches the main preview from video to the selected reference image', async () => {
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '查看分镜1首帧' }));

    await waitFor(() => expect(screen.getByRole('img', { name: '分镜1主预览' })).toHaveAttribute(
      'src',
      '/shot-101-first-thumb.png',
    ));
  });

  it('shows the video empty state by default while keeping explicit first-frame preview available', async () => {
    setupWorkspaceResponse({ videoTasks: [], storyboards: [{
      id: 301, shotNo: 1, episodeNo: 1, visualDescription: '镜头', durationSeconds: 5,
      characters: '', scene: '', props: '', videoPrompt: '镜头',
      firstFrameUrl: '/first-frame.png', firstFrameThumbnailUrl: '/first-frame-thumb.png',
    }] });
    render(<ProductionWorkbench />);
    expect(await screen.findByText('请先完成分镜视频生成')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '播放分镜1成片预览' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '查看分镜1首帧' }));
    expect(await screen.findByRole('img', { name: '分镜1主预览' })).toHaveAttribute('src', '/first-frame-thumb.png');
    expect(screen.queryByText('请先完成分镜视频生成')).not.toBeInTheDocument();
  });

  it('uses the selected episode formal summary instead of demo or legacy content', async () => {
    setupWorkspaceResponse({
      episodes: [
        {
          episodeId: 1001,
          episodeNo: 1,
          title: '门缝里的阴谋',
          summary: '旧概要',
          formalSummary: {
            id: 1,
            schemaVersion: 1,
            source: 'MANUAL',
            content: { summary: 'Serena在门外听见阴谋。', highlights: [] },
          },
        },
        {
          episodeId: 1002,
          episodeNo: 2,
          title: '暴雨追杀',
          formalSummary: {
            id: 2,
            schemaVersion: 1,
            source: 'AI',
            content: { summary: 'Serena带着证据逃向露台。', highlights: [] },
          },
        },
      ],
      storyboards: [],
    });
    render(<ProductionWorkbench />);

    expect(await screen.findByText('Serena在门外听见阴谋。')).toBeInTheDocument();
    expect(screen.getByText('门缝里的阴谋')).toBeInTheDocument();
    expect(screen.queryByText('旧概要')).not.toBeInTheDocument();
    expect(screen.queryByText(/斌斌独自下楼玩耍/)).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '2' }));

    expect(await screen.findByText('Serena带着证据逃向露台。')).toBeInTheDocument();
    expect(screen.getByText('暴雨追杀')).toBeInTheDocument();
    expect(screen.queryByText('Serena在门外听见阴谋。')).not.toBeInTheDocument();
    expect(screen.queryByText(/夜幕压低小区楼影/)).not.toBeInTheDocument();
  });

  it('shows the first episode before optional media requests finish', async () => {
    const pending = new Promise<never>(() => undefined);
    mocks.queryAiImageTasks.mockReturnValue(pending);
    mocks.queryAiVideoTasks.mockReturnValue(pending);
    mocks.queryAiVoiceTasks.mockReturnValue(pending);
    render(<ProductionWorkbench />);

    expect(await screen.findByText('致命捉迷藏')).toBeInTheDocument();
    expect(screen.getByText('分镜1')).toBeInTheDocument();
    expect(mocks.queryScriptPageWorkspace).not.toHaveBeenCalled();
  });

  it('shows the selected episode while asset and model requests are still pending', async () => {
    const pending = new Promise<never>(() => undefined);
    mocks.queryAssetSettingsSummary.mockReturnValue(pending);
    mocks.queryProjectAiModels.mockReturnValue(pending);
    render(<ProductionWorkbench />);

    expect(await screen.findByText('致命捉迷藏')).toBeInTheDocument();
    expect(screen.getByText('分镜1')).toBeInTheDocument();
  });

  it('keeps episode navigation and the workbench in separate viewport scroll areas', async () => {
    render(<ProductionWorkbench />);
    const episodeButton = await screen.findByRole('button', { name: '1' });
    const navigation = episodeButton.closest('aside');
    const workbench = screen.getByText('分镜表').closest('[data-testid="storyboard-workbench"]');

    expect(navigation).toHaveStyle({ overflowY: 'auto' });
    expect(workbench).toHaveStyle({ overflowY: 'auto' });
  });
  it('shows an honest empty summary and episode number when episode metadata is missing', async () => {
    setupWorkspaceResponse({
      episodes: [
        { episodeNo: 1, title: '  ', summary: '  ' },
        { episodeNo: 2, title: '' },
      ],
      storyboards: [],
    });
    render(<ProductionWorkbench />);

    await screen.findByRole('button', { name: '2' });
    expect(screen.getByRole('heading', { name: '第1集' })).toBeInTheDocument();
    expect(screen.getByText('暂无本集概要')).toBeInTheDocument();
    expect(screen.queryByText(/致命捉迷藏|斌斌独自下楼玩耍/)).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '2' }));

    expect(screen.getByRole('heading', { name: '第2集' })).toBeInTheDocument();
    expect(screen.getByText('暂无本集概要')).toBeInTheDocument();
    expect(screen.queryByText(/夜色警报|夜幕压低小区楼影/)).not.toBeInTheDocument();
  });

  it('loads the requested shot page independently from the selected episode', async () => {
    mocks.queryStoryboardEditorPage.mockResolvedValue({
      data: {
        current: 1,
        pageSize: 20,
        total: 21,
        storyboards: [
          {
            id: 101,
            shotNo: 1,
            episodeNo: 1,
            visualDescription: '第一页镜头',
            durationSeconds: 5,
          },
        ],
      },
    });
    render(<ProductionWorkbench />);

    await screen.findByRole('button', { name: '下一页' });
    fireEvent.click(screen.getByRole('button', { name: '下一页' }));

    await waitFor(() => {
      expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(1, {
        episodeNo: 1,
        current: 2,
        pageSize: 20,
      });
      expect(mocks.queryScriptPageWorkspace).not.toHaveBeenCalled();
      expect(mocks.queryAssetSettingsSummary).toHaveBeenCalledTimes(1);
    });
  });

  it('keeps storyboards visible when optional media requests fail', async () => {
    mocks.queryAiImageTasks.mockRejectedValue(new Error('image unavailable'));
    mocks.queryAiVideoTasks.mockRejectedValue(new Error('video unavailable'));
    render(<ProductionWorkbench />);
    expect(await screen.findByLabelText('分镜1剧本原文')).toBeInTheDocument();
    expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(1);
    expect(mocks.queryScriptWorkspace).not.toHaveBeenCalled();
  });

  it('ignores a stale episode page response after switching back', async () => {
    let resolveEpisodeTwo: (value: unknown) => void = () => undefined;
    let resolveEpisodeOne: (value: unknown) => void = () => undefined;
    const episodeTwo = new Promise((resolve) => {
      resolveEpisodeTwo = resolve;
    });
    const episodeOne = new Promise((resolve) => {
      resolveEpisodeOne = resolve;
    });
    render(<ProductionWorkbench />);
    await screen.findByRole('button', { name: '2' });
    mocks.queryStoryboardEditorPage
      .mockImplementationOnce(() => episodeTwo)
      .mockImplementationOnce(() => episodeOne);

    fireEvent.click(screen.getByRole('button', { name: '2' }));
    fireEvent.click(screen.getByRole('button', { name: '1' }));
    await waitFor(() => {
      expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(3);
    });
    resolveEpisodeOne({
      data: {
        current: 1,
        pageSize: 20,
        total: 1,
        storyboards: [{ id: 301, shotNo: 1, episodeNo: 1, visualDescription: '最新第一集镜头', durationSeconds: 5 }],
      },
    });
    expect(await screen.findByText('最新第一集镜头')).toBeInTheDocument();
    resolveEpisodeTwo({
      data: {
        current: 1,
        pageSize: 20,
        total: 1,
        storyboards: [{ id: 302, shotNo: 1, episodeNo: 2, visualDescription: '过期第二集镜头', durationSeconds: 5 }],
      },
    });
    await new Promise((resolve) => setTimeout(resolve, 0));

    await waitFor(() => {
      expect(screen.getByText('最新第一集镜头')).toBeInTheDocument();
      expect(screen.queryByText('过期第二集镜头')).not.toBeInTheDocument();
    });
  });

  it('creates an AI video task from the edited storyboard prompt', async () => {
    render(<ProductionWorkbench />);

    await waitFor(() => {
      expect(screen.getByLabelText('分镜1视频提示词')).toBeInTheDocument();
    });

    const editor = screen.getByLabelText('分镜1视频提示词');
    editor.textContent = '新的分镜视频提示词';
    fireEvent.input(editor);
    fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' }));

    await waitFor(() => {
      expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1, {
        storyboardId: 101,
        modelId: 10,
        prompt: expect.stringContaining('新的分镜视频提示词'),
        firstFrameUrl: 'https://example.com/shot-101-first.png',
        durationSeconds: 5,
        aspectRatio: '16:9',
        resolution: '1080p',
        generateAudio: false,
        watermark: true,
      }, true);
      expect(mocks.pollVideoTask).toHaveBeenCalledWith(
        9002, expect.any(Function), expect.any(Function), expect.anything(),
      );
    });
  });

  it('submits only the selected active episode and refreshes after completion', async () => {
    render(<ProductionWorkbench />);
    await screen.findByRole('textbox', { name: '分镜1视频提示词' });

    await startEpisode();

    await waitFor(() => {
      expect(mocks.breakdownStoryboards).toHaveBeenCalledWith(1, {
        episodeId: 1001,
        overwritePrompts: true,
        options:expect.objectContaining({revision:'confirmed'}),
      });
      expect(mocks.pollExecution).toHaveBeenCalledWith(
        1,
        7100,
        expect.any(Function),
        1500,
        expect.any(AbortSignal),
      );
      expect(mocks.queryStoryboardEditorPage.mock.calls.length).toBeGreaterThanOrEqual(2);
    });
  });

  it('does not submit reparse before episode data is available', async () => {
    const page = await mocks.queryStoryboardEditorPage();
    let resolvePage!: (value: typeof page) => void;
    mocks.queryStoryboardEditorPage.mockReturnValueOnce(new Promise((resolve) => { resolvePage = resolve; }));
    render(<ProductionWorkbench />);
    await waitFor(() => expect(screen.getByRole('button', { name: /生.*本集分镜提示词/ })).toBeDisabled());
    expect(mocks.breakdownStoryboards).not.toHaveBeenCalled();
    expect(mocks.confirmMissingImages).not.toHaveBeenCalled();

    await act(async () => resolvePage(page));
    await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    await startEpisode();
    await waitFor(() => expect(mocks.breakdownStoryboards).toHaveBeenCalledWith(1, { episodeId: 1001, overwritePrompts: true,options:expect.objectContaining({revision:'confirmed'}) }));
    await waitFor(() => expect(mocks.successMessage).toHaveBeenCalledWith('第1集分镜已生成'));
  });

  it.each([0, 2])('reports the saved manual storyboard count after reparse (%s)', async (preserved) => {
    mocks.queryStoryboardGenerationResult.mockResolvedValue({ data: {
      episodeId: 1001, storyboardCount: 4, preservedStoryboardCount: preserved,
    } });
    render(<ProductionWorkbench />);
    await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    await startEpisode();
    await waitFor(() => expect(mocks.successMessage).toHaveBeenCalledWith(preserved > 0
      ? `第1集分镜已生成，保留 ${preserved} 个人工修改分镜` : '第1集全部分镜提示词已重新生成'));
    expect(mocks.queryStoryboardGenerationResult).toHaveBeenCalledWith(1, 7100, expect.any(AbortSignal));
  });

  it.each(['unavailable', 'other-episode', 'unsuccessful'])('keeps generation success without guessing a preservation count when the summary is %s', async (scenario) => {
    if (scenario === 'unavailable') mocks.queryStoryboardGenerationResult.mockRejectedValue(new Error('offline'));
    else if (scenario === 'unsuccessful') mocks.queryStoryboardGenerationResult.mockResolvedValue({ success: false, data: { episodeId: 1001, storyboardCount: 4, preservedStoryboardCount: 2 } });
    else mocks.queryStoryboardGenerationResult.mockResolvedValue({ data: { episodeId: 1002, storyboardCount: 4, preservedStoryboardCount: 2 } });
    render(<ProductionWorkbench />);
    await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    await startEpisode();
    await waitFor(() => expect(mocks.successMessage).toHaveBeenCalledWith('第1集分镜已生成'));
    expect(mocks.errorMessage).not.toHaveBeenCalled();
  });

  describe('generation refresh scope', () => {
    const deferred = <T,>() => {
      let resolve!: (value: T) => void;
      let reject!: (error: Error) => void;
      const promise = new Promise<T>((yes, no) => { resolve = yes; reject = no; });
      return { promise, resolve, reject };
    };

    const setupPages = async () => {
      const original = await mocks.queryStoryboardEditorPage();
      const page = (episodeNo = 1, current = 1) => ({ data: {
        ...original.data, episodeNo, current, total: 21,
        storyboards: [{ ...original.data.storyboards[0],
          id: episodeNo * 100 + (current - 1) * 20 + 1, episodeNo,
          shotNo: (current - 1) * 20 + 1, storyboardNo: (current - 1) * 20 + 1,
          videoPrompt: `第${episodeNo}集第${current}页`,
          promptDocument: { version: 2, nodes: [{ type: 'text', text: `第${episodeNo}集第${current}页` }] },
        }],
      } });
      mocks.queryStoryboardEditorPage.mockImplementation(async (_project, params) => page(params?.episodeNo, params?.current));
      mocks.queryStoryboardEditorPage.mockClear();
      return page;
    };

    const startGeneration = async () => {
      const task = deferred<API.AiExecutionResponse>();
      mocks.pollExecution.mockReturnValueOnce(task.promise);
      const view = render(<ProductionWorkbench />);
      await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      await startEpisode();
      await waitFor(() => expect(mocks.pollExecution).toHaveBeenCalled());
      return { task, view };
    };

    it('ignores a preservation result arriving after changing projects', async () => {
      const summary = deferred<{ data: { episodeId: number; storyboardCount: number; preservedStoryboardCount: number } }>();
      mocks.queryStoryboardGenerationResult.mockReturnValueOnce(summary.promise);
      const { rerender } = render(<ProductionWorkbench />);
      await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      await startEpisode();
      await waitFor(() => expect(mocks.queryStoryboardGenerationResult).toHaveBeenCalled());
      const signal = mocks.queryStoryboardGenerationResult.mock.calls.at(-1)?.[2] as AbortSignal;
      mocks.projectId = '2';
      rerender(<ProductionWorkbench />);
      expect(signal.aborted).toBe(true);
      await act(async () => summary.resolve({ data: { episodeId: 1001, storyboardCount: 4, preservedStoryboardCount: 2 } }));
      expect(mocks.successMessage).not.toHaveBeenCalled();
      expect(mocks.errorMessage).not.toHaveBeenCalled();
    });

    it('keeps project polling on episode changes and aborts it on unmount', async () => {
      await setupPages();
      const { task, view } = await startGeneration();
      const signal = mocks.pollExecution.mock.calls.at(-1)?.[4] as AbortSignal;
      fireEvent.click(screen.getByRole('button', { name: '2' }));
      await screen.findByText('第2集第1页');
      expect(signal?.aborted).toBe(false);
      view.unmount();
      expect(signal.aborted).toBe(true);
      await act(async () => task.resolve({ id: 7100, status: 'SUCCEEDED' }));
      expect(mocks.cancelExecution).not.toHaveBeenCalled();
      expect(mocks.errorMessage).not.toHaveBeenCalled();
    });

    it('cancels an in-flight batch query when the page unmounts', async () => {
      await setupPages();
      const batch = { id: 88, projectId: 1, status: 'RUNNING', items: [], succeeded: 0, warning: 0, failed: 0 };
      mocks.queryLatestStoryboardBatch.mockResolvedValue({ data: batch });
      const pending = deferred<{ data: typeof batch }>();
      mocks.queryStoryboardBatch.mockReturnValueOnce(pending.promise);
      const view = render(<ProductionWorkbench />);
      await waitFor(() => expect(mocks.queryStoryboardBatch).toHaveBeenCalled());
      const signal = mocks.queryStoryboardBatch.mock.calls.at(-1)?.[2] as AbortSignal;
      view.unmount();
      await act(async () => pending.resolve({ data: { ...batch, status: 'SUCCEEDED' } }));
      expect(signal?.aborted).toBe(true);
      expect(mocks.queryStoryboardBatch).toHaveBeenCalledTimes(1);
      expect(mocks.errorMessage).not.toHaveBeenCalled();
    });

    it('keeps another episode visible when the original generation completes', async () => {
      await setupPages();
      const { task } = await startGeneration();
      fireEvent.click(screen.getByRole('button', { name: '2' }));
      await screen.findByText('第2集第1页');
      const calls = mocks.queryStoryboardEditorPage.mock.calls.length;
      await act(async () => task.resolve({ id: 7100, status: 'SUCCEEDED' }));
      expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(calls);
      expect(screen.getByRole('textbox', { name: '分镜1视频提示词' })).toHaveTextContent('第2集第1页');
      expect(mocks.successMessage).toHaveBeenCalledWith('第1集分镜已生成');
      fireEvent.click(screen.getByRole('button', { name: '1' }));
      await screen.findByText('第1集第1页');
      expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1, { episodeNo: 1, current: 1, pageSize: 20 });
    });

    it('refreshes the latest page after navigating within the generating episode', async () => {
      await setupPages();
      const { task } = await startGeneration();
      fireEvent.click(screen.getByRole('button', { name: '下一页' }));
      await screen.findByText('第1集第2页');
      await act(async () => task.resolve({ id: 7100, status: 'SUCCEEDED' }));
      expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1, { episodeNo: 1, current: 2, pageSize: 20 });
      expect(screen.getByRole('textbox', { name: '分镜21视频提示词' })).toHaveTextContent('第1集第2页');
    });

    it('refreshes the navigation target if generation completes while a page is loading', async () => {
      const page = await setupPages();
      const { task } = await startGeneration();
      const navigation = deferred<ReturnType<typeof page>>();
      mocks.queryStoryboardEditorPage.mockReturnValueOnce(navigation.promise);
      fireEvent.click(screen.getByRole('button', { name: '下一页' }));
      await act(async () => task.resolve({ id: 7100, status: 'SUCCEEDED' }));
      expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1, { episodeNo: 1, current: 2, pageSize: 20 });
      expect(screen.getByRole('textbox', { name: '分镜21视频提示词' })).toHaveTextContent('第1集第2页');
      await act(async () => navigation.resolve(page(1, 2)));
    });

    it('refreshes after leaving and returning to the generating episode', async () => {
      await setupPages();
      const { task } = await startGeneration();
      fireEvent.click(screen.getByRole('button', { name: '2' }));
      await screen.findByText('第2集第1页');
      fireEvent.click(screen.getByRole('button', { name: '1' }));
      await screen.findByText('第1集第1页');
      const calls = mocks.queryStoryboardEditorPage.mock.calls.length;
      await act(async () => task.resolve({ id: 7100, status: 'SUCCEEDED' }));
      expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(calls + 1);
      expect(screen.getByRole('textbox', { name: '分镜1视频提示词' })).toHaveTextContent('第1集第1页');
    });

    it.each(['response', 'error'])('ignores a refresh %s after switching episodes', async (outcome) => {
      const page = await setupPages();
      const { task } = await startGeneration();
      const refresh = deferred<ReturnType<typeof page>>();
      mocks.queryStoryboardEditorPage.mockReturnValueOnce(refresh.promise);
      await act(async () => task.resolve({ id: 7100, status: 'SUCCEEDED' }));
      fireEvent.click(screen.getByRole('button', { name: '2' }));
      await screen.findByText('第2集第1页');
      await act(async () => {
        if (outcome === 'response') refresh.resolve(page(1));
        else refresh.reject(new Error('old refresh failed'));
      });
      expect(screen.getByRole('textbox', { name: '分镜1视频提示词' })).toHaveTextContent('第2集第1页');
      expect(mocks.errorMessage).not.toHaveBeenCalled();
    });

    it.each(['unmount', 'project', 'project-return'])('ignores generation callbacks after %s', async (destination) => {
      await setupPages();
      const { task, view } = await startGeneration();
      if (destination === 'unmount') view.unmount();
      else {
        mocks.projectId = '2';
        view.rerender(<ProductionWorkbench />);
        await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(2));
        await screen.findByRole('textbox', { name: '分镜1视频提示词' });
        if (destination === 'project-return') {
          mocks.projectId = '1';
          view.rerender(<ProductionWorkbench />);
          await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1));
          await screen.findByRole('textbox', { name: '分镜1视频提示词' });
        }
      }
      const calls = mocks.queryStoryboardEditorPage.mock.calls.length;
      await act(async () => task.resolve({ id: 7100, status: 'SUCCEEDED' }));
      expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(calls);
      expect(mocks.successMessage).not.toHaveBeenCalled();
    });

    it('preserves unsaved prompts and their delayed save during generation refresh', async () => {
      const page = await setupPages();
      const { task } = await startGeneration();
      const editor = screen.getByRole('textbox', { name: '分镜1视频提示词' });
      editor.textContent = '我正在编辑的提示词';
      fireEvent.input(editor);
      vi.useFakeTimers();
      try {
        fireEvent.blur(editor);
        const refreshed = page();
        refreshed.data.storyboards[0].videoPrompt = '生成后的提示词';
        refreshed.data.storyboards[0].promptDocument.nodes[0].text = '生成后的提示词';
        mocks.queryStoryboardEditorPage.mockResolvedValueOnce(refreshed);
        await act(async () => task.resolve({ id: 7100, status: 'SUCCEEDED' }));
        expect(screen.getByRole('textbox', { name: '分镜1视频提示词' })).toBe(editor);
        expect(editor).toHaveTextContent('我正在编辑的提示词');
        expect(mocks.updateStoryboard).not.toHaveBeenCalled();
        await act(async () => { await vi.advanceTimersByTimeAsync(2500); });
        expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101, expect.objectContaining({ videoPrompt: '我正在编辑的提示词' }));
      } finally { vi.useRealTimers(); }
    });

    it('reports a refresh failure separately from successful generation and allows reloading', async () => {
      await setupPages();
      const { task } = await startGeneration();
      mocks.queryStoryboardEditorPage.mockRejectedValueOnce(new Error('offline'));
      await act(async () => task.resolve({ id: 7100, status: 'SUCCEEDED' }));
      expect(mocks.successMessage).toHaveBeenCalledWith('第1集分镜已生成');
      expect(mocks.errorMessage).toHaveBeenCalledWith('分镜生成已结束，但页面刷新失败，请重试加载');
      expect(screen.getByRole('textbox', { name: '分镜1视频提示词' })).toHaveTextContent('第1集第1页');
      fireEvent.click(screen.getByRole('button', { name: '重试加载分镜' }));
      await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      expect(screen.queryByRole('button', { name: '重试加载分镜' })).not.toBeInTheDocument();
      expect(mocks.breakdownStoryboards).toHaveBeenCalledTimes(1);
    });

    it.each([
      ['background', false], ['background', true], ['retry', false], ['retry', true],
    ] as const)('scopes %s batch completion to affected episodes (current affected: %s)', async (source, affectsCurrent) => {
      await setupPages();
      const batch = {
        id: 88, projectId: 1, status: source === 'background' ? 'RUNNING' : 'COMPLETED_WITH_FAILURES',
        total: 1, pending: 0, running: 0, succeeded: 0, warning: 0, failed: 1,
        items: [{ id: 1, episodeId: 1001, episodeNo: 1, status: 'FAILED', errorMessage: '原分集失败' }],
      };
      if (affectsCurrent) batch.items.push({ id: 2, episodeId: 1002, episodeNo: 2, status: 'FAILED', errorMessage: '第二集失败' });
      mocks.queryLatestStoryboardBatch.mockResolvedValue({ data: batch });
      mocks.createStoryboardBatch.mockResolvedValue({ data: { ...batch, status: 'RUNNING' } });
      const polling = deferred<{ data: typeof batch }>();
      mocks.queryStoryboardBatch.mockReturnValueOnce(polling.promise);
      render(<ProductionWorkbench />);
      await screen.findByRole('textbox', { name: '分镜1视频提示词' });
      if (source === 'retry') fireEvent.click(await screen.findByRole('button', { name: '重试失败分镜' }));
      await waitFor(() => expect(mocks.queryStoryboardBatch).toHaveBeenCalledWith(1, 88, expect.any(AbortSignal)));
      fireEvent.click(screen.getByRole('button', { name: '2' }));
      await screen.findByText('第2集第1页');
      const calls = mocks.queryStoryboardEditorPage.mock.calls.length;
      await act(async () => polling.resolve({ data: { ...batch, status: 'SUCCEEDED',
        items: batch.items.map((item) => ({ ...item, status: 'SUCCESS' })),
      } }));
      expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(calls + (affectsCurrent ? 1 : 0));
      expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1, { episodeNo: 2, current: 1, pageSize: 20 });
      expect(screen.getByRole('textbox', { name: '分镜1视频提示词' })).toHaveTextContent('第2集第1页');
    });
  });

  it('shows existing storyboard batch totals without exposing the removed batch generation button', async () => {
    const batch = {
      id: 88,
      projectId: 1,
      name: '分镜批次-88',
      status: 'COMPLETED_WITH_FAILURES',
      total: 3,
      pending: 0,
      running: 0,
      succeeded: 1,
      warning: 1,
      failed: 1,
      businessCallCount: 3,
      technicalRetryCount: 2,
      settledPoints: 30,
      items: [],
      createdAt: '2026-09-05T19:00:00',
    };
    mocks.queryLatestStoryboardBatch.mockResolvedValue({ data: batch });
    render(<ProductionWorkbench />);

    expect(await screen.findByText('成功 1 集')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /批量生成分镜/ })).not.toBeInTheDocument();
    expect(mocks.createStoryboardBatch).not.toHaveBeenCalled();
    expect(screen.getByText('有告警 1 集')).toBeInTheDocument();
    expect(screen.getByText('失败 1 集')).toBeInTheDocument();
    expect(screen.getByText('业务调用 3 次')).toBeInTheDocument();
    expect(screen.getByText('技术重试 2 次')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /重试告警|修复告警/ })).not.toBeInTheDocument();
  });

  it('shows failed episode reasons and retries only failed episodes', async () => {
    const batch = {
      id: 89, projectId: 1, name: '分镜批次-89', status: 'COMPLETED_WITH_FAILURES',
      total: 2, pending: 0, running: 0, succeeded: 1, warning: 0, failed: 1,
      businessCallCount: 2, technicalRetryCount: 0, settledPoints: 10,
      items: [
        { id: 1, episodeId: 1001, episodeNo: 1, status: 'SUCCESS' },
        { id: 2, episodeId: 1002, episodeNo: 2, status: 'FAILED', errorMessage: '模型服务超时' },
      ],
      createdAt: '2026-09-05T19:00:00',
    };
    mocks.queryLatestStoryboardBatch.mockResolvedValue({ data: batch });
    mocks.createStoryboardBatch.mockResolvedValue({ data: { ...batch, id: 90, status: 'PENDING' } });
    render(<ProductionWorkbench />);

    expect(await screen.findByText('第2集：模型服务超时')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重试失败分镜' }));
    await waitFor(() => expect(mocks.createStoryboardBatch).toHaveBeenCalledWith(1, {
      episodeIds: [1002],
    }));
  });

  it('retries only failed videos from the visible episode', async () => {
    mocks.queryStoryboardMedia.mockResolvedValue({ data: {
      imageTasks: [], voiceTasks: [], assetVisuals: [], videoTasks: [
        { id: 71, storyboardId: 101, status: 'SUCCEEDED', createdAt: '2026-09-05T10:00:00', results: [] },
        { id: 72, storyboardId: 102, status: 'FAILED', createdAt: '2026-09-05T11:00:00', errorMessage: '素材拉取超时', execution: { id: 702, status: 'FAILED' }, results: [] },
        { id: 73, storyboardId: 201, status: 'FAILED', createdAt: '2026-09-05T12:00:00', results: [] },
      ],
    } });
    mocks.regenerateAiVideoTask.mockResolvedValue({ data: {
      id: 74, storyboardId: 102, status: 'PENDING', results: [],
    } });
    render(<ProductionWorkbench />);

    expect(await screen.findByRole('region', { name: '分镜2视频生成错误' })).toBeInTheDocument();
    fireEvent.click(await screen.findByRole('button', { name: '重试失败视频' }));
    await waitFor(() => {
      expect(mocks.regenerateAiVideoTask).toHaveBeenCalledTimes(1);
      expect(mocks.regenerateAiVideoTask).toHaveBeenCalledWith(1, 72, true);
    });
  });

  it('shows successful storyboard warnings without offering a paid warning retry', async () => {
    setupWorkspaceResponse({
      storyboards: [
        {
          id: 401,
          shotNo: 1,
          storyboardNo: 1,
          episodeId: 1001,
          episodeNo: 1,
          shotType: '中景',
          visualDescription: '人物转身走向门口。',
          characters: '李慧',
          scene: '停车场',
          props: '',
          dialogue: '',
          durationSeconds: 12,
          imagePrompt: '',
          videoPrompt: '镜头提示',
          shotPlan: {
            storyboardNo: 1,
            durationSeconds: 12,
            diagnostics: {
              normalizationCount: 5,
              derivedSoundCount: 3,
              classificationWarnings: [
                { code: 'SOURCE_SPEAKER_UNCONFIRMED', segmentId: 'S0004' },
              ],
              actionWarnings: [],
              businessCallCount: 1,
              technicalRetryCount: 2,
            },
            warnings: [
              {
                code: 'ACTION_DENSITY',
                storyboardNo: 1,
                shotNo: 2,
                message: '动作描述可能包含多个连续节拍，请按需人工检查。',
              },
            ],
            shots: [],
          },
        },
      ],
    });
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');

    await startEpisode();

    expect(await screen.findByText('生成成功，有 1 条质量告警')).toBeInTheDocument();
    expect(screen.queryByText('后端规范化 5 项')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '查看本集详情' }));
    expect(screen.getByText('后端规范化 5 项')).toBeInTheDocument();
    expect(screen.getByText('派生声音 3 条')).toBeInTheDocument();
    expect(screen.getByText('来源分类告警 1 条')).toBeInTheDocument();
    expect(screen.getByText('业务调用 1 次')).toBeInTheDocument();
    expect(screen.getByText('技术重试 2 次')).toBeInTheDocument();
    expect(screen.getByText('镜头2：动作描述可能包含多个连续节拍，请按需人工检查。'))
      .toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /重试告警|修复告警/ })).not.toBeInTheDocument();
  });

  it('keeps one rich prompt editor and does not rebind deleted material text', async () => {
    const storyboard = {
      id: 301,
      shotNo: 1,
      storyboardNo: 1,
      episodeId: 1001,
      episodeNo: 1,
      shotType: '中景',
      visualDescription: '李慧站在停车场。',
      characters: '李慧',
      scene: '停车场',
      props: '',
      dialogue: '',
      durationSeconds: 13,
      imagePrompt: '',
      videoPrompt: '画风: 现代都市通用\n李慧\n镜头1 3s\n镜头2 3s',
      promptDocument: {
        version: 2,
        nodes: [
          { type: 'text', text: '画风: 现代都市通用\n' },
          {
            type: 'mention',
            mediaType: 'IMAGE',
            sourceType: 'ASSET_VISUAL_VARIANT',
            sourceId: 33,
            assetType: 'CHARACTER',
            assetId: 3,
            variantId: 33,
            displayName: '李慧',
          },
          { type: 'text', text: '\n镜头1 3s\n镜头2 3s' },
        ],
      },
      firstFrameUrl: null,
      currentVideoUrl: null,
    };
    setupWorkspaceResponse({ storyboards: [storyboard] });
    render(<ProductionWorkbench />);

    const editor = await screen.findByRole('textbox', {
      name: '分镜1视频提示词',
    });
    expect(screen.getAllByRole('textbox', { name: /视频提示词/ })).toHaveLength(1);
    expect(editor.querySelector('[data-asset-id="3"]')).not.toBeNull();
    expect(editor).toHaveTextContent('镜头1 3s');
    expect(editor).toHaveTextContent('镜头2 3s');

    editor.textContent = '李慧';
    fireEvent.input(editor);
    await waitFor(() => expect(editor).toHaveTextContent('李慧'));
    await blurAndSavePrompt(editor);

    await waitFor(() => {
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(
        1,
        301,
        expect.objectContaining({
          videoPrompt: '李慧',
          promptDocument: {
            version: 2,
            nodes: [{ type: 'text', text: '李慧' }],
          },
        }),
      );
    });
  });

  it('recovers logical video task polling after a page reload', async () => {
    setupWorkspaceResponse({
      videoTasks: [
        {
          id: 9003,
          projectId: 1,
          storyboardId: 101,
          executionId: 7003,
          status: 'GENERATING',
          results: [],
        },
      ],
    });

    render(<ProductionWorkbench />);

    await waitFor(() => {
      expect(mocks.pollVideoTask).toHaveBeenCalledWith(
        9003, expect.any(Function), expect.any(Function), expect.anything(),
      );
    });
  });

  it('uses the video domain control to cancel a shared execution', async () => {
    mocks.pollExecution.mockImplementation(
      async (
        _tenantId: number,
        executionId: number,
        onUpdate?: (task: any) => void,
      ) => {
        const task = { id: executionId, status: 'RUNNING', progress: 40 };
        onUpdate?.(task);
        return task;
      },
    );
    setupWorkspaceResponse({
      videoTasks: [
        {
          id: 9003,
          projectId: 1,
          storyboardId: 101,
          executionId: 7003,
          status: 'GENERATING',
          results: [],
        },
      ],
    });

    render(<ProductionWorkbench />);
    fireEvent.click(
      await screen.findByRole('button', { name: '取消分镜1视频生成' }),
    );

    await waitFor(() => {
      expect(mocks.cancelAiVideoTask).toHaveBeenCalledWith(1, 9003);
    });
  });

  it('creates a durable storyboard image task from the first-frame action', async () => {
    render(<ProductionWorkbench />);

    await waitFor(() => {
      expect(
        screen.getAllByRole('button', { name: '生成首帧' }).length,
      ).toBeGreaterThan(0);
    });

    fireEvent.click(screen.getAllByRole('button', { name: '生成首帧' })[0]);

    await waitFor(() => {
      expect(mocks.createAiImageTask).toHaveBeenCalledWith(1, {
        taskType: 'STORYBOARD_FIRST_FRAME',
        targetType: 'STORYBOARD',
        targetId: 101,
        prompt: expect.any(String),
        aspectRatio: '9:16',
        imageCount: 1,
        quality: 'STANDARD',
      });
      expect(mocks.queryStoryboardMedia).toHaveBeenCalledWith(1, [101], expect.anything());
    });
  });

  it('inherits project settings and submits the real video model id', async () => {
    render(<ProductionWorkbench />);

    await waitFor(() => {
      expect(screen.getByLabelText('分镜2视频提示词')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: '生成分镜2视频' }));

    await waitFor(() => {
      expect(mocks.createAiVideoTask).toHaveBeenCalledWith(
        1,
        expect.objectContaining({
          storyboardId: 102,
          modelId: 10,
          durationSeconds: 4,
          aspectRatio: '16:9',
          resolution: '1080p',
          generateAudio: false,
          watermark: true,
        }), true,
      );
    });
  });

  it('saves edited storyboard script fields without persisting display scaffolding', async () => {
    render(<ProductionWorkbench />);

    await waitFor(() => {
      expect(screen.getByLabelText('分镜1剧本原文')).toBeInTheDocument();
    });

    fireEvent.change(screen.getByLabelText('分镜1剧本原文'), {
      target: {
        value: '▲停车场\n新的画面描述。\n李慧VO: “新的对白。”',
      },
    });
    fireEvent.blur(screen.getByLabelText('分镜1剧本原文'));

    await waitFor(() => {
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(1, 101, {
        visualDescription: '新的画面描述。',
        scene: '停车场',
        dialogue: '李慧VO: “新的对白。”',
        characters: '李慧',
        props: '灰色轿车后备箱',
        durationSeconds: 5,
        imagePrompt: '停车场首帧提示词',
        videoPrompt: '画风：写实都市。镜头1 1s 远景摇镜停车场内灰色轿车。',
      });
      expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1, { episodeNo: 1, current: 1, pageSize: 20 });
      expect(mocks.queryScriptPageWorkspace).not.toHaveBeenCalled();
      expect(mocks.queryAssetSettingsSummary).toHaveBeenCalledTimes(1);
    });
  });

  it('updates storyboard references through the left panel selectors', async () => {
    render(<ProductionWorkbench />);

    await waitFor(() => {
      expect(screen.getByLabelText('分镜1出镜角色')).toBeInTheDocument();
    });
    mocks.queryStoryboardEditorPage.mockClear();

    fireEvent.change(screen.getByLabelText('分镜1出镜角色'), {
      target: { value: '斌斌' },
    });

    await waitFor(() => {
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(
        1,
        101,
        expect.objectContaining({
          characters: '斌斌',
          scene: '停车场',
          props: '灰色轿车后备箱',
          visualDescription: '停车场内灰色轿车停在车位内，车主背影走远。',
        }),
      );
    });

    fireEvent.change(screen.getByLabelText('分镜1场景'), {
      target: { value: '小区广场' },
    });
    fireEvent.change(screen.getByLabelText('分镜1场景道具'), {
      target: { value: '棒棒糖' },
    });

    await waitFor(() => {
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(
        1,
        101,
        expect.objectContaining({ scene: '小区广场' }),
      );
      expect(mocks.updateStoryboard).toHaveBeenCalledWith(
        1,
        101,
        expect.objectContaining({ props: '棒棒糖' }),
      );
      expect(mocks.queryStoryboardEditorPage).not.toHaveBeenCalled();
    });
  });

  it('retries only the page read after a successful creation cannot refresh', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    mocks.insertStoryboard.mockResolvedValueOnce({ data: { id: 999, episodeNo: 1, shotNo: 2, position: 1 } });
    mocks.queryStoryboardEditorPage.mockRejectedValueOnce(new Error('offline'));
    fireEvent.click(screen.getAllByRole('button', { name: '新增分镜' })[0]);
    fireEvent.click(await screen.findByRole('menuitem', { name: '在当前分镜后新增' }));
    fireEvent.click(await screen.findByRole('button', { name: '重试加载分镜' }));
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(3));
    expect(mocks.insertStoryboard).toHaveBeenCalledTimes(1);
  });

  it('preserves shared 4k settings and blocks submission to an incompatible model', async () => {
    mocks.queryProjectMetadata.mockResolvedValue({
      data: {
        id: 1,
        name: '4k 项目',
        aspectRatio: '16:9',
        videoResolution: '4k',
        videoGenerateAudio: true,
        videoWatermark: false,
      },
    });
    render(<ProductionWorkbench />);

    const selector = await screen.findByRole('combobox', {
      name: '分镜1视频生成模型',
    });
    await waitFor(() => expect(selector).toHaveValue('10'));
    fireEvent.change(selector, { target: { value: '11' } });

    await waitFor(() => expect(selector).toHaveValue('11'));
    expect(screen.getAllByRole('button', { name: /视频参数/ })[0]).toHaveTextContent('4k');
    await act(async () => fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' })));
    expect(mocks.saveStoryboardVideoSettings).not.toHaveBeenCalled();
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
  });

  it('automatically saves all video parameters per shot and restores them after a fresh page mount', async () => {
    const response = await mocks.queryScriptWorkspace();
    let stored = { durationSeconds: 5, resolution: '1080p', generateAudio: false, watermark: true };
    mocks.saveStoryboardVideoSettings.mockImplementation(async (_projectId, _shotId, values) => {
      stored = { ...values }; return { data: stored };
    });
    const view = render(<ProductionWorkbench />);
    const duration = await screen.findByRole('spinbutton', { name: '分镜1视频时长' });
    const second = screen.getByRole('spinbutton', { name: '分镜2视频时长' });
    const secondValue = second.getAttribute('value');
    fireEvent.change(duration, { target: { value: '15' } });
    fireEvent.change(screen.getByRole('combobox', { name: '分镜1视频分辨率' }), { target: { value: '720p' } });
    fireEvent.click(screen.getByRole('checkbox', { name: '分镜1生成音频' }));
    fireEvent.click(screen.getByRole('checkbox', { name: '分镜1视频水印' }));
    await waitFor(() => expect(stored).toEqual({ durationSeconds: 15, resolution: '720p', generateAudio: true, watermark: false }));
    expect(await screen.findByText('视频参数已保存')).toBeInTheDocument();
    expect(second).toHaveAttribute('value', secondValue);
    expect(mocks.saveStoryboardVideoSettings.mock.calls.every((call) => call[0] === 1 && call[1] === 101)).toBe(true);
    expect(mocks.updateStoryboard).not.toHaveBeenCalled();
    view.unmount();
    setupWorkspaceResponse({ storyboards: response.data.storyboards.map((shot: any) => shot.id === 101
      ? { ...shot, videoGenerationSettings: stored } : shot) });
    mocks.saveStoryboardVideoSettings.mockClear();
    render(<ProductionWorkbench />);
    expect(await screen.findByRole('spinbutton', { name: '分镜1视频时长' })).toHaveValue(15);
    expect(screen.getByRole('combobox', { name: '分镜1视频分辨率' })).toHaveValue('720p');
    expect(screen.getByRole('checkbox', { name: '分镜1生成音频' })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: '分镜1视频水印' })).not.toBeChecked();
    expect(mocks.saveStoryboardVideoSettings).not.toHaveBeenCalled();
  });

  it('waits for parameter persistence before estimating and generating a video', async () => {
    let finish!: (response: unknown) => void;
    mocks.saveStoryboardVideoSettings.mockImplementationOnce(() => new Promise((resolve) => { finish = resolve; }));
    render(<ProductionWorkbench />);
    fireEvent.change(await screen.findByRole('spinbutton', { name: '分镜1视频时长' }), { target: { value: '15' } });
    await waitFor(() => expect(mocks.saveStoryboardVideoSettings).toHaveBeenCalledTimes(1));
    fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' }));
    expect(mocks.confirmPointEstimates).not.toHaveBeenCalled();
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    await act(async () => finish({ data: mocks.saveStoryboardVideoSettings.mock.calls[0][2] }));
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1,
      expect.objectContaining({ storyboardId: 101, durationSeconds: 15 }), true));
  });

  it('keeps failed parameter edits visible, blocks video submission and supports saving again', async () => {
    mocks.saveStoryboardVideoSettings.mockRejectedValueOnce(new Error('offline'));
    render(<ProductionWorkbench />);
    fireEvent.change(await screen.findByRole('spinbutton', { name: '分镜1视频时长' }), { target: { value: '15' } });
    const retry = await screen.findByRole('button', { name: '重试保存分镜1视频参数' });
    expect(screen.getByRole('spinbutton', { name: '分镜1视频时长' })).toHaveValue(15);
    await act(async () => fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' })));
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    expect(mocks.confirmPointEstimates).not.toHaveBeenCalled();
    fireEvent.click(retry);
    expect(await screen.findByText('视频参数已保存')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' }));
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1,
      expect.objectContaining({ storyboardId: 101, durationSeconds: 15 }), true));
  });

  it('submits intelligent duration and per-storyboard video overrides', async () => {
    render(<ProductionWorkbench />);

    const duration = await screen.findByRole('spinbutton', {
      name: '分镜1视频时长',
    });
    fireEvent.change(duration, { target: { value: '-1' } });
    fireEvent.change(screen.getByRole('combobox', { name: '分镜1视频分辨率' }), {
      target: { value: '720p' },
    });
    fireEvent.click(screen.getByRole('checkbox', { name: '分镜1生成音频' }));
    fireEvent.click(screen.getByRole('checkbox', { name: '分镜1视频水印' }));
    fireEvent.click(screen.getByRole('button', { name: '生成分镜1视频' }));

    await waitFor(() => {
      expect(mocks.createAiVideoTask).toHaveBeenCalledWith(
        1,
        expect.objectContaining({
          storyboardId: 101,
          durationSeconds: -1,
          resolution: '720p',
          generateAudio: true,
          watermark: false,
        }), true,
      );
    });
  });

  it.each([3.5,28])('does not silently fit %s seconds into a 4-15 second model',async durationSeconds=>{
    const page=await mocks.queryStoryboardEditorPage();
    const item=page.data.storyboards[0];
    item.durationSeconds=durationSeconds;
    mocks.queryStoryboardEditorPage.mockResolvedValue(page);
    render(<ProductionWorkbench/>);
    await screen.findByLabelText('分镜1视频提示词');
    await act(async()=>fireEvent.click(screen.getByRole('button',{name:'生成分镜1视频'})));
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
  });

  it('continues successful batch video submissions when one storyboard fails', async () => {
    mocks.createAiVideoTask
      .mockRejectedValueOnce(new Error('invalid storyboard'))
      .mockResolvedValueOnce({
        data: { id: 9300, storyboardId: 102, executionId: 7300, results: [] },
      });
    render(<ProductionWorkbench />);

    fireEvent.click(
      await screen.findByRole('button', { name: /批量生成视频/ }),
    );
    const picker = await screen.findByRole('dialog', { name: '批量生成视频' });
    await within(picker).findByRole('checkbox', { name: '选择分镜1' });
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    fireEvent.click(within(picker).getByRole('button', { name: '全选' }));
    fireEvent.click(within(picker).getByRole('button', { name: '生成所选视频' }));

    await waitFor(() => {
      expect(mocks.createAiVideoTask).toHaveBeenCalledTimes(2);
      expect(mocks.pollVideoTask).toHaveBeenCalledWith(
        9300, expect.any(Function), expect.any(Function), expect.anything(),
      );
    });
    expect(within(picker).getByRole('checkbox', { name: '选择分镜1' })).toBeChecked();
    expect(within(picker).getByRole('checkbox', { name: '选择分镜2' })).not.toBeChecked();
  });

  it('estimates and creates videos only for checked storyboards', async () => {
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: /批量生成视频/ }));
    const picker = await screen.findByRole('dialog', { name: '批量生成视频' });
    await within(picker).findByRole('checkbox', { name: '选择分镜2' });
    expect(within(picker).getByRole('button', { name: '生成所选视频' })).toBeDisabled();
    expect(mocks.confirmPointEstimates).not.toHaveBeenCalled();
    fireEvent.click(within(picker).getByRole('checkbox', { name: '选择分镜2' }));
    fireEvent.click(within(picker).getByRole('button', { name: '生成所选视频' }));
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledTimes(1));
    expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1, expect.objectContaining({ storyboardId: 102 }), true);
    expect(mocks.confirmPointEstimates).toHaveBeenCalledWith([
      expect.objectContaining({ data: expect.objectContaining({ storyboardId: 102 }) }),
    ]);
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '批量生成视频' })).not.toBeInTheDocument());
  });

  it('preserves each batch reference document from estimate through save before submission', async () => {
    const shots = [301, 302].map((id, index) => ({
      id, shotNo: index + 1, episodeNo: 1, visualDescription: 'Action', durationSeconds: 5,
      videoPrompt: `Action ${id}`,
      promptDocument: { version: 3, nodes: [
        { type: 'text', text: `Action ${id}` },
        { type: 'mention', mediaType: 'IMAGE', sourceType: 'VIDEO_FRAME', sourceId: 9101 + index, displayName: `Frame ${id}` },
        { type: 'duration', shotId: `shot-${id}`, seconds: 2.5 + index },
        { type: 'dialogue', shotId: `shot-${id}`, kind: 'DIALOGUE', text: `Exact line ${id}`,
          speakerId: 9301, speakerName: 'Speaker', voiceMode: 'EXPLICIT',
          voice: { sourceProjectId: 1, resourceType: 'SYSTEM_AUDIO_ASSET', resourceId: 9302 + index, name: `Voice ${id}` } },
      ] },
    }));
    setupWorkspaceResponse({ storyboards: shots });
    const savedDocuments = new Map<number, unknown>();
    const saveStoryboard = mocks.updateStoryboard.getMockImplementation();
    mocks.updateStoryboard.mockImplementation(async (projectId, id, values) => {
      const result = await saveStoryboard?.(projectId, id, values);
      savedDocuments.set(id, values.promptDocument);
      return result;
    });
    mocks.createAiVideoTask.mockImplementation(async (_projectId, values) => {
      const shot = shots.find((item) => item.id === values.storyboardId);
      expect(shot).toBeDefined();
      expect(savedDocuments.get(values.storyboardId)).toEqual(shot?.promptDocument);
      return { data: { id: 9000 + values.storyboardId, storyboardId: values.storyboardId, results: [] } };
    });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: /批量生成视频/ }));
    const picker = await screen.findByRole('dialog', { name: '批量生成视频' });
    await within(picker).findByRole('checkbox', { name: '选择分镜2' });
    fireEvent.click(within(picker).getByRole('button', { name: '全选' }));
    fireEvent.click(within(picker).getByRole('button', { name: '生成所选视频' }));
    await waitFor(() => {
      expect(mocks.confirmMissingImages).not.toHaveBeenCalled();
      expect(mocks.confirmPointEstimates).toHaveBeenCalledTimes(1);
    });
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledTimes(2));
    expect(mocks.confirmPointEstimates).toHaveBeenCalledTimes(1);
    const operations = mocks.confirmPointEstimates.mock.calls[0][0];
    expect(operations).toHaveLength(2);
    for (const shot of shots) {
      expect(operations).toContainEqual({
        url: '/api/projects/1/ai-video-tasks',
        data: { ...mocks.createAiVideoTask.mock.calls.find((call) => call[1].storyboardId === shot.id)?.[1],
          promptDocument: shot.promptDocument },
      });
    }
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '批量生成视频' })).not.toBeInTheDocument());
  });

  it('previews and starts the episode continuation through the real workbench entry', async () => {
    mocks.previewContinuation.mockResolvedValue({ data: { totalPoints: 12, paidBalance: 20, sufficient: true, steps: [] } });
    mocks.startContinuation.mockResolvedValue({ data: { id: 701, status: 'PENDING' } });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: /批量生成视频/ }));
    const independent = await screen.findByRole('dialog', { name: '批量生成视频' });
    fireEvent.click(within(independent).getByRole('radio', { name: '连续承接' }));
    let picker = await screen.findByRole('dialog', { name: '整集连续生成' });
    fireEvent.click(within(picker).getByRole('radio', { name: '独立生成' }));
    const restored = await screen.findByRole('dialog', { name: '批量生成视频' });
    expect(mocks.startContinuation).not.toHaveBeenCalled();
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    fireEvent.click(within(restored).getByRole('radio', { name: '连续承接' }));
    picker = await screen.findByRole('dialog', { name: '整集连续生成' });
    expect(within(picker).getByRole('button', { name: '确认预算并启动' })).toBeDisabled();
    await waitFor(() => expect(within(picker).getByRole('button', { name: '预览费用' })).toBeEnabled());
    fireEvent.click(within(picker).getByRole('button', { name: '预览费用' }));
    await waitFor(() => expect(mocks.previewContinuation).toHaveBeenCalledTimes(1));
    expect(mocks.updateStoryboard).toHaveBeenCalled();
    expect(mocks.startContinuation).not.toHaveBeenCalled();
    await waitFor(() => expect(within(picker).getByRole('button', { name: '确认预算并启动' })).toBeEnabled());
    fireEvent.click(within(picker).getByRole('button', { name: '确认预算并启动' }));
    await waitFor(() => expect(mocks.startContinuation).toHaveBeenCalledWith(expect.objectContaining({
      episodeNo: 1, budget: 12,
    })));
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
  });

  it('allows text-only storyboards in select all, while cancel submits nothing', async () => {
    const response = await mocks.queryStoryboardEditorPage();
    setupWorkspaceResponse({ storyboards: [response.data.storyboards[0], {
      id: 102, shotNo: 2, episodeNo: 1, characters: '', scene: '', props: '',
      visualDescription: '镜头', durationSeconds: 5, videoPrompt: '镜头',
      promptDocument: { version: 2, nodes: [{ type: 'text', text: '镜头' }] },
    }] });
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: /批量生成视频/ }));
    const picker = await screen.findByRole('dialog', { name: '批量生成视频' });
    expect(await within(picker).findByRole('checkbox', { name: '选择分镜2' })).not.toBeDisabled();
    fireEvent.click(within(picker).getByRole('button', { name: '全选' }));
    expect(within(picker).getByRole('checkbox', { name: '选择分镜1' })).toBeChecked();
    expect(within(picker).getByRole('checkbox', { name: '选择分镜2' })).toBeChecked();
    fireEvent.click(within(picker).getByRole('button', { name: '取消全选' }));
    expect(within(picker).getByRole('button', { name: '生成所选视频' })).toBeDisabled();
    fireEvent.click(within(picker).getByRole('button', { name: '取消' }));
    expect(mocks.confirmPointEstimates).not.toHaveBeenCalled();
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
  });

  it('keeps the batch selection when the point estimate is cancelled', async () => {
    mocks.confirmPointEstimates.mockRejectedValueOnce(new PointEstimateCancelledError());
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: /批量生成视频/ }));
    const picker = await screen.findByRole('dialog', { name: '批量生成视频' });
    fireEvent.click(await within(picker).findByRole('checkbox', { name: '选择分镜1' }));
    fireEvent.click(within(picker).getByRole('button', { name: '生成所选视频' }));
    await waitFor(() => expect(mocks.confirmPointEstimates).toHaveBeenCalledTimes(1));
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    expect(picker).toBeInTheDocument();
    expect(within(picker).getByRole('checkbox', { name: '选择分镜1' })).toBeChecked();
  });

  it('does not submit duplicate batches while the point estimate confirmation is pending', async () => {
    let confirmEstimate!: (value: unknown) => void;
    mocks.confirmPointEstimates.mockReturnValueOnce(new Promise((resolve) => { confirmEstimate = resolve; }));
    render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: /批量生成视频/ }));
    const picker = await screen.findByRole('dialog', { name: '批量生成视频' });
    fireEvent.click(await within(picker).findByRole('checkbox', { name: '选择分镜1' }));
    const submit = within(picker).getByRole('button', { name: '生成所选视频' });
    fireEvent.click(submit);
    fireEvent.click(submit);
    await waitFor(() => expect(mocks.confirmPointEstimates).toHaveBeenCalledTimes(1));
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
    await act(async () => confirmEstimate({ estimatedPoints: 10 }));
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledTimes(1));
  });

  it('excludes historical legacy candidates from focused batch selection and paid generation', async () => {
    const response = await mocks.queryStoryboardEditorPage();
    const current = response.data.storyboards[0];
    const historical = { ...current, id: 9991, episodeId: 9001, shotNo: 99, storyboardNo: 99 };
    mocks.queryStoryboardEditorPage.mockResolvedValue({ data: { ...response.data, total: 1, storyboards: [current] } });
    mocks.queryStoryboardWorkspace.mockResolvedValue({ data: { ...response.data, total: 1, storyboards: [historical] } });
    render(<ProductionWorkbench />);
    const displayedEditor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    fireEvent.click(screen.getByRole('button', { name: /批量生成视频/ }));
    const picker = await screen.findByRole('dialog', { name: '批量生成视频' });
    fireEvent.click(await within(picker).findByRole('checkbox', { name: '选择分镜1' }));
    expect(within(picker).queryByRole('checkbox', { name: '选择分镜99' })).not.toBeInTheDocument();
    expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1, { episodeNo: 1, current: 1, pageSize: 20 });
    expect(mocks.queryStoryboardMedia).toHaveBeenLastCalledWith(1, [current.id]);
    expect(screen.getByRole('textbox', { name: '分镜1视频提示词' })).toBe(displayedEditor);
    expect(mocks.queryStoryboardWorkspace).not.toHaveBeenCalled();
    fireEvent.click(within(picker).getByRole('button', { name: '生成所选视频' }));
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledTimes(1));
    expect(mocks.createAiVideoTask).toHaveBeenCalledWith(1, expect.objectContaining({ storyboardId: current.id }), true);
    expect(mocks.confirmPointEstimates).toHaveBeenCalledTimes(1);
    expect(mocks.confirmPointEstimates.mock.calls[0][0].map((operation: any) => operation.data.storyboardId)).toEqual([current.id]);
    expect(mocks.queryStoryboardWorkspace).not.toHaveBeenCalled();
  });

  it('ignores a batch candidate page that arrives after the selection modal is cancelled', async () => {
    render(<ProductionWorkbench />);
    await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    let resolvePage!: (value: any) => void;
    mocks.queryStoryboardEditorPage.mockReturnValue(new Promise((resolve) => { resolvePage = resolve; }));
    fireEvent.click(screen.getByRole('button', { name: /批量生成视频/ }));
    const picker = screen.getByRole('dialog', { name: '批量生成视频' });
    expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(1, { episodeNo: 1, current: 1, pageSize: 20 });
    expect(within(picker).getByText('正在加载本集分镜…')).toBeInTheDocument();
    fireEvent.click(within(picker).getByRole('button', { name: '取消' }));
    const mediaReads = mocks.queryStoryboardMedia.mock.calls.length;
    await act(async () => resolvePage({ data: { storyboards: [], current: 1, pageSize: 20, total: 0 } }));
    expect(screen.queryByRole('dialog', { name: '批量生成视频' })).not.toBeInTheDocument();
    expect(mocks.queryStoryboardMedia).toHaveBeenCalledTimes(mediaReads);
    expect(mocks.createAiVideoTask).not.toHaveBeenCalled();
  });

  it('loads the rest of the active episode for batch selection without navigating away from the current page', async () => {
    const response = await mocks.queryStoryboardEditorPage();
    const first = response.data.storyboards[0];
    const later = { ...first, id: 121, shotNo: 21, storyboardNo: 21 };
    mocks.queryStoryboardEditorPage.mockImplementation(async (_projectId, params) => ({ data: {
      ...response.data, current: params?.current || 1, total: 21,
      storyboards: params?.current === 2 ? [later] : [first],
    } }));
    render(<ProductionWorkbench />);
    const displayedEditor = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    fireEvent.click(screen.getByRole('button', { name: /批量生成视频/ }));
    const picker = await screen.findByRole('dialog', { name: '批量生成视频' });
    fireEvent.click(await within(picker).findByRole('checkbox', { name: '选择分镜21' }));
    expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(1, { episodeNo: 1, current: 2, pageSize: 20 });
    expect(mocks.queryStoryboardMedia).toHaveBeenCalledWith(1, [101, 121]);
    expect(screen.getByRole('textbox', { name: '分镜1视频提示词' })).toBe(displayedEditor);
    expect(screen.getByText('第 1 / 2 页，共 21 个镜头')).toBeInTheDocument();
    expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(1, { episodeNo: 1, current: 1, pageSize: 20 });
    expect(mocks.queryStoryboardWorkspace).not.toHaveBeenCalled();
    fireEvent.click(within(picker).getByRole('button', { name: '生成所选视频' }));
    await waitFor(() => expect(mocks.createAiVideoTask).toHaveBeenCalledWith(
      1, expect.objectContaining({ storyboardId: 121 }), true,
    ));
    expect(mocks.createAiVideoTask).toHaveBeenCalledTimes(1);
  });

  it('inserts typed image video and audio references from the existing material controls', async () => {
    const storyboard = {
      id: 301,
      shotNo: 1,
      storyboardNo: 1,
      episodeId: 1001,
      episodeNo: 1,
      shotType: '中景',
      visualDescription: '李慧站在停车场。',
      characters: '李慧',
      scene: '停车场',
      props: '',
      dialogue: '',
      durationSeconds: 13,
      imagePrompt: '',
      videoPrompt: '参考素材：',
      promptDocument: {
        version: 2,
        nodes: [{ type: 'text', text: '参考素材：' }],
      },
    };
    const character = {
      id: 3,
      name: '李慧',
      roleType: 'LEAD',
      gender: '女',
      ageRange: '常规',
      identity: '母亲',
      personality: [],
      appearance: '短发',
      prompt: '李慧提示词',
      visual: {
        variantCount: 1,
        variants: [
          {
            id: 33,
            assetType: 'CHARACTER',
            assetId: 3,
            name: '李慧主形态',
            sourceType: 'USER',
            generationStatus: 'SUCCEEDED',
            currentImageResultId: 77,
            currentImageUrl: '/lihui.png',
            primary: true,
            usable: true,
          },
        ],
        generationSummary: {},
        episodeBindings: [],
      },
    };
    setupWorkspaceResponse({
      storyboards: [storyboard],
      characters: [character],
      videoTasks: [
        {
          id: 801,
          storyboardId: 301,
          status: 'SUCCEEDED',
          results: [
            {
              id: 811,
              materialId: 501,
              videoUrl: '/reference.mp4',
              status: 'ACTIVE',
            },
          ],
        },
      ],
      voiceTasks: [
        {
          id: 901,
          storyboardId: 301,
          speakerName: '旁白',
          status: 'SUCCEEDED',
          results: [
            {
              id: 911,
              materialId: 601,
              audioUrl: '/reference.mp3',
              status: 'ACTIVE',
            },
          ],
        },
      ],
    });
    render(<ProductionWorkbench />);

    await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    fireEvent.click(screen.getAllByRole('button', { name: '添加提示词引用' })[0]);
    fireEvent.click(screen.getAllByRole('button', { name: '引用素材 李慧 / 李慧主形态' })[0]);
    fireEvent.click(screen.getAllByRole('button', { name: '添加提示词引用' })[0]);
    fireEvent.click(screen.getAllByRole('button', { name: '引用素材 分镜1视频' })[0]);
    fireEvent.click(screen.getAllByRole('button', { name: '添加提示词引用' })[0]);
    fireEvent.click(screen.getAllByRole('button', { name: '引用素材 旁白音频' })[0]);

    await waitFor(() => {
      expect(mocks.updateStoryboard).toHaveBeenLastCalledWith(
        1,
        301,
        expect.objectContaining({
          promptDocument: expect.objectContaining({
            version: 2,
            nodes: expect.arrayContaining([
              expect.objectContaining({ mediaType: 'IMAGE', sourceId: 33 }),
              expect.objectContaining({ mediaType: 'VIDEO', sourceId: 501 }),
              expect.objectContaining({ mediaType: 'AUDIO', sourceId: 601 }),
            ]),
          }),
        }),
      );
    });
  });

  it('copies structured image, video and audio references without copying output selection', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    const nodes = [
      { type: 'text', text: '参考内容' },
      { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 33, displayName: '角色' },
      { type: 'mention', mediaType: 'VIDEO', sourceType: 'MATERIAL', sourceId: 501, displayName: '视频' },
      { type: 'mention', mediaType: 'AUDIO', sourceType: 'MATERIAL', sourceId: 601, displayName: '音频' },
    ];
    setupWorkspaceResponse({ storyboards: [{ id: 301, shotNo: 1, episodeNo: 1,
      visualDescription: '镜头', durationSeconds: 5, videoPrompt: '参考内容',
      promptDocument: { version: 2, nodes }, currentVideoResultId: 811 }] });
    mocks.insertStoryboard.mockResolvedValue({ data: { id: 999, episodeNo: 1, shotNo: 2, position: 1 } });
    render(<ProductionWorkbench />);
    fireEvent.click((await screen.findAllByRole('button', { name: '复制分镜' }))[0]);
    fireEvent.click(await screen.findByRole('menuitem', { name: '复制到当前分镜后' }));
    await waitFor(() => expect(mocks.insertStoryboard).toHaveBeenCalled());
    const payload = mocks.insertStoryboard.mock.calls[0][3];
    expect(payload.promptDocument).toEqual({ version: 2, nodes });
    expect(payload).not.toHaveProperty('currentVideoResultId');
    expect(payload.status).toBe('DRAFT');
  });

  it('adds and copies storyboards relative to the selected anchor', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    mocks.insertStoryboard.mockResolvedValue({ data: { id: 999, episodeNo: 1, shotNo: 2, position: 1 } });
    render(<ProductionWorkbench />);

    await waitFor(() => {
      expect(screen.getByText('分镜1')).toBeInTheDocument();
    });

    fireEvent.click(screen.getAllByRole('button', { name: '新增分镜' })[0]);
    expect(mocks.insertStoryboard).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('menuitem', { name: '在当前分镜后新增' }));
    await waitFor(() => {
      expect(mocks.insertStoryboard).toHaveBeenCalledWith(
        1, 101, 'AFTER',
        expect.objectContaining({
          episodeNo: 1,
          visualDescription: '新增镜头画面描述',
          durationSeconds: 5,
        }), expect.any(String),
      );
    });

    fireEvent.click(screen.getAllByRole('button', { name: '复制分镜' })[0]);
    fireEvent.click(await screen.findByRole('menuitem', { name: '复制到当前分镜前' }));

    await waitFor(() => {
      expect(mocks.insertStoryboard).toHaveBeenCalledWith(
        1, 101, 'BEFORE',
        expect.objectContaining({
          episodeNo: 1,
          visualDescription: '停车场内灰色轿车停在车位内，车主背影走远。',
          characters: '李慧',
          scene: '停车场',
          props: '灰色轿车后备箱',
        }), expect.any(String),
      );
    });
  });

  it('reuses the insertion request key after an uncertain response', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    mocks.insertStoryboard.mockRejectedValueOnce(new Error('timeout'))
      .mockResolvedValueOnce({ data: { id: 999, episodeNo: 1, shotNo: 2, position: 1 } });
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    fireEvent.click(screen.getAllByRole('button', { name: '新增分镜' })[0]);
    fireEvent.click(await screen.findByRole('menuitem', { name: '在当前分镜后新增' }));
    await waitFor(() => expect(mocks.errorMessage).toHaveBeenCalledWith('分镜创建未确认，请重试；不会重复创建'));
    fireEvent.click(screen.getAllByRole('button', { name: '新增分镜' })[0]);
    fireEvent.click(await screen.findByRole('menuitem', { name: '在当前分镜后新增' }));
    await waitFor(() => expect(mocks.insertStoryboard).toHaveBeenCalledTimes(2));
    expect(mocks.insertStoryboard.mock.calls[0][4]).toBe(mocks.insertStoryboard.mock.calls[1][4]);
  });

  it('loads the page returned by insertion instead of guessing from loaded shot numbers', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    mocks.insertStoryboard.mockResolvedValue({ data: { id: 999, episodeNo: 1, shotNo: 31, position: 20 } });
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    fireEvent.click(screen.getAllByRole('button', { name: '新增分镜' })[0]);
    fireEvent.click(await screen.findByRole('menuitem', { name: '在当前分镜后新增' }));
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(
      1, { episodeNo: 1, current: 2, pageSize: 20, storyboardId: 999 }));
  });

  it('does not refresh the new project when an old insertion completes late', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    let finish!: (value: unknown) => void;
    mocks.insertStoryboard.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const view = render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    fireEvent.click(screen.getAllByRole('button', { name: '新增分镜' })[0]);
    fireEvent.click(await screen.findByRole('menuitem', { name: '在当前分镜后新增' }));
    mocks.projectId = '2';
    mocks.outletContext = { project: { id: 2, capabilities: { canEdit: true } } };
    view.rerender(<ProductionWorkbench />);
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledWith(2));
    const calls = mocks.queryStoryboardEditorPage.mock.calls.length;
    await act(async () => finish({ data: { id: 999, episodeNo: 1, shotNo: 2, position: 1 } }));
    expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(calls);
  });

  it('does not reload the old episode when insertion completes after switching episodes', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    let finish!: (value: unknown) => void;
    mocks.insertStoryboard.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    render(<ProductionWorkbench />);
    await screen.findByText('分镜1');
    fireEvent.click(screen.getAllByRole('button', { name: '新增分镜' })[0]);
    fireEvent.click(await screen.findByRole('menuitem', { name: '在当前分镜后新增' }));
    fireEvent.click(screen.getByRole('button', { name: /^2$/ }));
    await waitFor(() => expect(mocks.queryStoryboardEditorPage).toHaveBeenLastCalledWith(
      1, expect.objectContaining({ episodeNo: 2 })));
    const calls = mocks.queryStoryboardEditorPage.mock.calls.length;
    await act(async () => finish({ data: { id: 999, episodeNo: 1, shotNo: 2, position: 1 } }));
    expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(calls);
  });

  it('copies the current prompt draft without reusing the source task or video', async () => {
    mocks.outletContext = { project: { id: 1, capabilities: { canEdit: true } } };
    mocks.insertStoryboard.mockResolvedValue({ data: { id: 999, episodeNo: 1, shotNo: 1, position: 0 } });
    render(<ProductionWorkbench />);
    const prompt = await screen.findByRole('textbox', { name: '分镜1视频提示词' });
    fireEvent.input(prompt, { target: { textContent: '复制尚未保存的提示词' } });
    fireEvent.click(screen.getAllByRole('button', { name: '复制分镜' })[0]);
    fireEvent.click(await screen.findByRole('menuitem', { name: '复制到当前分镜前' }));
    await waitFor(() => expect(mocks.insertStoryboard).toHaveBeenCalled());
    const payload = mocks.insertStoryboard.mock.calls[0][3];
    expect(payload.videoPrompt).toContain('复制尚未保存的提示词');
    expect(payload).not.toHaveProperty('currentVideoUrl');
    expect(payload).not.toHaveProperty('id');
    expect(payload.status).toBe('DRAFT');
  });

  it('loads only current page media and defers selected video until playback', async () => {
    const { container } = render(<ProductionWorkbench />);

    await waitFor(() => {
      expect(screen.getByLabelText('播放分镜1成片预览')).toBeInTheDocument();
    });
    expect(mocks.queryStoryboardMedia).toHaveBeenCalledWith(1, [101, 102, 201], expect.anything());
    expect(mocks.queryAiImageTasks).not.toHaveBeenCalled();
    expect(mocks.queryAiVideoTasks).not.toHaveBeenCalled();
    expect(mocks.queryAiVoiceTasks).not.toHaveBeenCalled();
    expect(container.querySelector('video')).toBeNull();
    fireEvent.click(screen.getByLabelText('播放分镜1成片预览'));

    expect(await screen.findByLabelText('分镜1成片预览')).toHaveAttribute(
      'src',
      'https://example.com/shot-101.mp4',
    );
  });

  it('moves playback to the large preview and releases it when the dialog closes', async () => {
    vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {});
    vi.spyOn(HTMLMediaElement.prototype, 'load').mockImplementation(() => {});
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue();
    const { container } = render(<ProductionWorkbench />);
    fireEvent.click(await screen.findByRole('button', { name: '播放分镜1成片预览' }));
    const inline = await screen.findByLabelText('分镜1成片预览');
    expect(inline).toHaveStyle({ objectFit: 'contain' });
    fireEvent.click(screen.getByRole('button', { name: '大屏播放分镜1视频' }));
    const dialog = screen.getByRole('dialog', { name: '分镜1视频预览' });
    expect(inline).not.toBeInTheDocument();
    expect(container.querySelector('video')).toBeNull();
    fireEvent.click(within(dialog).getByRole('button', { name: '播放分镜1大屏成片预览' }));
    const large = await within(dialog).findByLabelText('分镜1大屏成片预览');
    expect(large).toHaveAttribute('src', 'https://example.com/shot-101.mp4');
    expect(large).toHaveStyle({ objectFit: 'contain' });
    expect(container.querySelectorAll('video')).toHaveLength(1);
    fireEvent.click(within(dialog).getByRole('button', { name: '取消' }));
    expect(container.querySelector('video')).toBeNull();
    expect(large).not.toHaveAttribute('src');
    expect(screen.getByRole('button', { name: '播放分镜1成片预览' })).toBeEnabled();
  });

  it('shows an empty state instead of sample storyboards when backend returns no shots', async () => {
    setupWorkspaceResponse({
      characters: [],
      scenes: [],
      props: [],
      storyboards: [],
      imageTasks: [],
      videoTasks: [],
    });

    render(<ProductionWorkbench />);

    await waitFor(() => {
      expect(
        screen.getByText('请先完成分镜视频生成'),
      ).toBeInTheDocument();
    });

    expect(screen.queryByText('斌斌')).not.toBeInTheDocument();
    expect(screen.queryByText('分镜1')).not.toBeInTheDocument();
  });

  it.each([
    ['PENDING', '等待生成分镜'],
    ['RUNNING', '正在生成分镜'],
    ['SUCCESS', '请先完成分镜视频生成'],
    ['FAILED', '请先完成分镜视频生成'],
  ])('shows the current episode batch state %s in the empty workspace', async (status, text) => {
    setupWorkspaceResponse({ storyboards: [] });
    mocks.queryLatestStoryboardBatch.mockResolvedValue({ data: {
      id: 88, status: 'RUNNING', items: [{ id: 1, episodeId: 1001, episodeNo: 1, status }],
      succeeded: 0, warning: 0, failed: 0, running: 1, pending: 0,
    } });
    mocks.queryStoryboardBatch.mockReturnValue(new Promise(() => {}));
    render(<ProductionWorkbench />);

    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /生.*本集分镜提示词/ }).hasAttribute('disabled'))
      .toBe(['PENDING', 'RUNNING'].includes(status));
    fireEvent.click(screen.getByRole('button', { name: '2' }));
    expect(await screen.findByText('请先完成分镜视频生成')).toBeInTheDocument();
    expect(screen.queryByText('等待生成分镜')).not.toBeInTheDocument();
    expect(screen.queryByText('正在生成分镜')).not.toBeInTheDocument();
  });

  it('updates the empty workspace as a single episode task waits, runs, and completes', async () => {
    setupWorkspaceResponse({ storyboards: [] });
    let updateExecution!: (task: API.AiExecutionResponse) => void;
    let finishExecution!: (task: API.AiExecutionResponse) => void;
    mocks.pollExecution.mockImplementation((_tenant, _id, onUpdate) => {
      updateExecution = onUpdate;
      return new Promise((resolve) => { finishExecution = resolve; });
    });
    render(<ProductionWorkbench />);
    await screen.findByText('请先完成分镜视频生成');
    await startEpisode();
    expect(await screen.findByText('等待生成分镜')).toBeInTheDocument();

    act(() => updateExecution({ id: 7100, status: 'RUNNING' }));
    expect(await screen.findByText('正在生成分镜')).toBeInTheDocument();
    expect(screen.queryByText('请先完成分镜视频生成')).not.toBeInTheDocument();
    await act(async () => finishExecution({ id: 7100, status: 'SUCCEEDED' }));
    expect(await screen.findByText('请先完成分镜视频生成')).toBeInTheDocument();
    expect(screen.queryByText('正在生成分镜')).not.toBeInTheDocument();
  });

it('shows a persistent load error and retries instead of reporting no storyboards', async () => {
  mocks.queryStoryboardEditorPage.mockRejectedValueOnce(new Error('Response status:500'));
  render(<ProductionWorkbench />);
  expect(await screen.findByRole('alert')).toHaveTextContent('分镜数据加载失败');
  expect(screen.queryByText('请先完成分镜视频生成')).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '重新加载分镜' }));
  expect(await screen.findByRole('textbox', { name: '分镜1视频提示词' })).toBeInTheDocument();
  await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
  expect(mocks.queryStoryboardEditorPage).toHaveBeenCalledTimes(2);
});

});
