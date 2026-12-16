import PointEstimateButton from '@/components/PointEstimateButton';
import PointEstimateModal from '@/components/PointEstimateButton/Modal';
import {
  CheckOutlined,
  LeftOutlined,
  ReloadOutlined,
  RightOutlined,
  UserOutlined,
} from '@ant-design/icons';
import { useParams } from '@umijs/max';
import {
  Alert,
  App,
  Button,
  Flex,
  Input,
  Modal,
  Skeleton,
  Tag,
  Tooltip,
  Typography,
} from 'antd';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useOutletContext } from 'react-router-dom';
import AiExecutionStatus from '@/components/AiExecutionStatus';
import ProjectCoverImage, { type ProjectCoverStatus } from '@/components/ProjectCoverImage';
import { getCurrentTenantId } from '@/services/account-team/auth';
import { aiExecutionTaskService } from '@/services/ai-execution/task';
import { isPointEstimateCancelled } from '@/services/point-estimate';
import './script-analysis-progress.css';
import {
  type ProductionWorkspaceState,
  queryAssetSettingsSummary,
  queryCurrentScriptAnalysis,
  queryScriptEpisode,
  queryScriptPageWorkspace,
  queryScriptVersion,
  reanalyzeScript,
  regenerateEpisodeAssets,
  regenerateEpisodeSplitting,
  regenerateEpisodeSummary,
  retryScriptAnalysis,
  type ScriptAnalysisStage,
  updateEpisodeSummary,
} from './service';

type EpisodeBlock = {
  episodeNo: number;
  title: string;
  copy: string;
};

type ProjectLite = {
  name?: string;
  tenantId?: number;
  coverUrl?: string | null;
  coverStatus?: ProjectCoverStatus;
  aspectRatio?: string | null;
  fileFormat?: string | null;
  scriptType?: string | null;
  breakdownStrength?: string | null;
  visualStyle?: string | null;
};

const fileFormatText: Record<string, string> = {
  SCRIPT: '剧本格式',
  NOVEL: '小说格式',
};

const scriptTypeText: Record<string, string> = {
  PREMIUM_DRAMA: '精品剧',
  COMMENTARY_COMIC: '解说漫',
};

const breakdownStrengthText: Record<string, string> = {
  LOW: '低强度',
  MEDIUM: '中强度',
  HIGH: '高强度',
};

const analysisStageLabels: Record<string, string> = {
  GLOBAL_UNDERSTANDING: '剧情全局理解',
  EPISODE_SPLITTING: '剧集智能拆分',
  EPISODE_SUMMARY: '剧集概要提炼',
  CHARACTER_SCENE_RECOGNITION: '角色场景识别',
};

const listText = (value: unknown) => {
  if (!Array.isArray(value) || !value.length) {
    return '-';
  }
  return value
    .map((item) => (typeof item === 'string' ? item : ''))
    .filter(Boolean)
    .join(' / ');
};

const getEpisodeBlocks = (
  workspace: ProductionWorkspaceState,
): EpisodeBlock[] => {
  if (workspace.episodes?.length) {
    return workspace.episodes.map((episode) => ({
      episodeNo: episode.episodeNo,
      title: episode.title || `第${episode.episodeNo}集`,
      copy: episode.content || '',
    }));
  }
  if (workspace.script?.content?.trim()) {
    return [{ episodeNo: 1, title: '第1集', copy: workspace.script.content }];
  }
  return [];
};

const metricStyle = {
  minHeight: 68,
  borderRadius: 8,
  border: '1px solid var(--app-color-border-secondary)',
  background: 'var(--app-color-bg-container)',
  padding: '12px 14px',
} as const;

const labelStyle = {
  display: 'block',
  color: 'var(--app-color-text-tertiary)',
  fontSize: 12,
  lineHeight: '18px',
} as const;

type ScriptAnalysisStateContainerProps = {
  projectId?: number;
  analysis: NonNullable<ProductionWorkspaceState['analysis']>;
  onRetryStage: (stageCode: string) => void;
};

export const ScriptAnalysisStateContainer = ({
  projectId,
  analysis,
  onRetryStage,
}: ScriptAnalysisStateContainerProps) => {
  const isFailed = analysis.status === 'FAILED';
  const title = isFailed ? '剧本解析失败' : '当前剧集解析中';
  const guidance = isFailed
    ? analysis.errorMessage || '解析过程中遇到问题，请重试。'
    : analysis.currentAction || '当前剧情正在解析中，请耐心等待...';
  const stagesByCode = new Map(
    analysis.stages.map((stage) => [stage.stageCode, stage]),
  );
  const stages: ScriptAnalysisStage[] = Object.keys(analysisStageLabels).map(
    (stageCode, index) =>
      stagesByCode.get(stageCode) || {
        id: index,
        stageCode,
        stageOrder: index + 1,
        status: 'PENDING',
        progressPercent: 0,
        completedUnits: 0,
        totalUnits: 1,
      },
  );
  const [detailsOpen, setDetailsOpen] = useState(false);
  const branchStatusText = (status?: string | null) => {
    if (status === 'SUCCEEDED' || status === 'COMPLETED') return '已完成';
    if (status === 'RUNNING' || status === 'DISPATCHED') return '进行中';
    if (status === 'FAILED' || status === 'PARTIAL_FAILED') return '失败';
    if (status === 'BLOCKED_FUNDS') return '积分不足';
    if (status === 'BLOCKED_AUTH') return '权限不足';
    if (status === 'PROTECTED') return '已保护人工成果';
    if (status === 'STALE') return '正文已变更';
    if (status === 'RETRYABLE') return '等待重试';
    return '等待中';
  };
  const branchStatusColor = (status?: string | null) => {
    if (status === 'SUCCEEDED' || status === 'COMPLETED') return 'success';
    if (status === 'FAILED' || status === 'PARTIAL_FAILED') return 'error';
    if (status === 'RUNNING' || status === 'DISPATCHED') return 'processing';
    return 'default';
  };

  return (
    <section
      aria-label="剧本分析进度"
      className="script-analysis-progress"
    >
      <div className={`script-analysis-status${isFailed ? ' is-failed' : ''}`}>
        <span className="script-analysis-status-indicator" />
        <Typography.Title
          level={4}
          className="script-analysis-status-title"
          style={{ margin: 0, fontSize: 18 }}
        >
          {title}
        </Typography.Title>
        <Typography.Text
          type={isFailed ? 'danger' : 'secondary'}
          className="script-analysis-status-message"
        >
          {guidance}
        </Typography.Text>
      </div>
      <div className="script-analysis-activity" aria-hidden="true" />
      <div className="script-analysis-stages">
        {stages.map((stage) => {
          const completed = stage.status === 'SUCCEEDED';
          const failed =
            stage.status === 'FAILED' || stage.status === 'PARTIAL_FAILED';
          return (
            <div
              key={stage.stageCode}
              className={`script-analysis-stage${completed ? ' is-completed' : ''}${failed ? ' is-failed' : ''}${stage.status === 'RUNNING' ? ' is-running' : ''}`}
            >
              <div className="script-analysis-stage-node">
                {completed ? <CheckOutlined /> : `${stage.progressPercent}%`}
              </div>
              <Typography.Text
                type="secondary"
                className="script-analysis-stage-label"
              >
                {analysisStageLabels[stage.stageCode] || stage.stageCode}
              </Typography.Text>
              {stage.fanout ? (
                <div className="script-analysis-stage-detail">
                    {stage.fanout.completed}/{stage.fanout.total} 集
                    {stage.fanout.failed
                      ? ` · ${stage.fanout.failed} 集失败`
                      : ''}
                    <div>
                      {stage.fanout.cache?.knownCalls
                        ? `缓存 ${stage.fanout.cache.cachedInputTokens ?? 0}/${stage.fanout.cache.promptTokens ?? 0} tokens · 命中率 ${stage.fanout.cache.hitRate == null ? '未知' : `${(stage.fanout.cache.hitRate * 100).toFixed(1)}%`}`
                        : `缓存遥测未知${stage.fanout.cache?.unknownCalls ? `（${stage.fanout.cache.unknownCalls} 次）` : ''}`}
                    </div>
                    {stage.fanout.timing?.totalMs != null ? (
                      <div>
                        总耗时 {(stage.fanout.timing.totalMs / 1000).toFixed(1)}
                        s
                        {stage.fanout.timing.modelMs != null
                          ? ` · 模型 ${(stage.fanout.timing.modelMs / 1000).toFixed(1)}s`
                          : ''}
                        {stage.fanout.timing.firstByteMs == null
                          ? ' · 首字节未知'
                          : ` · 首字节 ${stage.fanout.timing.firstByteMs}ms`}
                      </div>
                    ) : null}
                </div>
              ) : null}
              {stage.splitProgress?.mode === 'CHUNK_FALLBACK' ? (
                <div className="script-analysis-stage-detail">
                    <div>
                      <span>
                        分块分析 {stage.splitProgress.completedChunks}/
                        {stage.splitProgress.totalChunks}
                      </span>
                      {stage.splitProgress.failedChunks ? (
                        <span>
                          {' '}
                          · {stage.splitProgress.failedChunks} 块失败
                        </span>
                      ) : null}
                    </div>
                    <div>
                      {stage.splitProgress.fallbackReason === 'OUTPUT_TRUNCATED'
                        ? '全文输出达到上限，已自动切换'
                        : stage.splitProgress.fallbackReason ===
                            'CONTEXT_PREFLIGHT'
                          ? '全文超过安全上下文，已自动切换'
                          : stage.splitProgress.fallbackReason ===
                              'CONTEXT_ERROR'
                            ? '全文上下文调用失败，已自动切换'
                            : '已自动切换到分块分析'}
                    </div>
                </div>
              ) : null}
              {isFailed && stage.status === 'FAILED' && stage.retryable ? (
                <div>
                  <PointEstimateButton operations={projectId ? [{ url: `/api/projects/${projectId}/script-analysis/current/retry/${stage.stageCode}` }] : undefined}
                    type="link"
                    size="small"
                    icon={<ReloadOutlined />}
                    onClick={() => onRetryStage(stage.stageCode)}
                    className="script-analysis-retry"
                  >
                    重试此步骤
                  </PointEstimateButton>
                </div>
              ) : null}
            </div>
          );
        })}
      </div>
      {analysis.episodes?.length ? (
        <div className="script-analysis-details-entry">
          <Button onClick={() => setDetailsOpen(true)}>
            查看分集处理详情
          </Button>
        </div>
      ) : null}
      <Modal
        title="分集处理详情"
        open={detailsOpen}
        onCancel={() => setDetailsOpen(false)}
        footer={null}
        width="min(920px, calc(100vw - 32px))"
        destroyOnHidden
      >
        <div className="script-analysis-details-summary">
          共 {analysis.episodes?.length || 0} 集
        </div>
        <div className="script-analysis-details-scroll">
          <table
            className="script-analysis-details-table"
            aria-label="逐集处理进度"
          >
            <thead>
              <tr>
                <th scope="col">集数</th>
                <th scope="col">概要</th>
                <th scope="col">角色场景识别</th>
                <th scope="col">分镜</th>
              </tr>
            </thead>
            <tbody>
              {analysis.episodes?.map((episode) => (
                <tr key={episode.episodeId}>
                  <th scope="row">第{episode.episodeNo}集</th>
                  <td title={episode.summaryError || undefined}>
                    <Tag color={branchStatusColor(episode.summaryStatus)}>
                      {branchStatusText(episode.summaryStatus)}
                    </Tag>
                  </td>
                  <td title={episode.recognitionError || undefined}>
                    <Tag color={branchStatusColor(episode.recognitionStatus)}>
                      {branchStatusText(episode.recognitionStatus)}
                    </Tag>
                  </td>
                  <td title={episode.storyboardError || undefined}>
                    <Tag color={branchStatusColor(episode.storyboardStatus)}>
                      {branchStatusText(episode.storyboardStatus)}
                    </Tag>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Modal>
      {isFailed ? (
        <Typography.Text type="danger" style={{ marginTop: 24 }}>
          {analysis.errorMessage || '解析失败，请重试。'}
        </Typography.Text>
      ) : null}
    </section>
  );
};

const useSectionSeen = <T extends HTMLElement = HTMLElement>(projectId: number, enabled: boolean) => {
  const ref = useRef<T>(null);
  const [seenProject, setSeenProject] = useState<number>();
  useEffect(() => {
    if (!enabled || seenProject === projectId || !ref.current) return;
    if (typeof IntersectionObserver === 'undefined') {
      setSeenProject(projectId);
      return;
    }
    const observer = new IntersectionObserver(([entry]) => {
      if (entry.isIntersecting) {
        setSeenProject(projectId);
        observer.disconnect();
      }
    }, { rootMargin: '150px' });
    observer.observe(ref.current);
    return () => observer.disconnect();
  }, [enabled, projectId, seenProject]);
  return { ref, seen: seenProject === projectId };
};

const ProductionWorkbenchScript = () => {
  const params = useParams<{ id: string }>();
  const { message } = App.useApp();
  const messageRef = useRef(message);
  messageRef.current = message;
  const projectId = Number(params.id);
  const outletContext = useOutletContext<{ project?: ProjectLite } | null>();
  const project = outletContext?.project;
  const [selectedVersionId, setSelectedVersionId] = useState<number>();
  const [versionContent, setVersionContent] = useState('');
  const [versionLoading, setVersionLoading] = useState(false);
  const [versionError, setVersionError] = useState(false);
  const [versionRetry, setVersionRetry] = useState(0);
  const [reanalyzeOpen, setReanalyzeOpen] = useState(false);
  useEffect(() => {
    setSelectedVersionId(undefined);
    setVersionContent('');
  }, [projectId]);
  useEffect(() => {
    if (!selectedVersionId) return;
    let active = true;
    setVersionLoading(true);
    setVersionError(false);
    setVersionContent('');
    queryScriptVersion(projectId, selectedVersionId)
      .then((response) => {
        if (active) setVersionContent(response.data.content || '暂无版本正文');
      })
      .catch(() => {
        if (active) setVersionError(true);
      })
      .finally(() => {
        if (active) setVersionLoading(false);
      });
    return () => {
      active = false;
    };
  }, [projectId, selectedVersionId, versionRetry]);
  const [workspace, setWorkspace] = useState<ProductionWorkspaceState | null>(
    null,
  );
  const [episodeContents, setEpisodeContents] = useState<
    Record<string, string>
  >({});
  const loadedEpisodeIds = useRef(new Set<string>());
  const [loading, setLoading] = useState(false);
  const [currentEpisodeNo, setCurrentEpisodeNo] = useState(1);
  const [showAllCharacters, setShowAllCharacters] = useState(false);
  const episodeSelectorRef = useRef<HTMLDivElement>(null);
  const [activeExecution, setActiveExecution] =
    useState<API.AiExecutionResponse>();
  const [executionBusy, setExecutionBusy] = useState(false);
  const [summaryEditing, setSummaryEditing] = useState(false);
  const [summarySaving, setSummarySaving] = useState(false);
  const [summaryDraft, setSummaryDraft] = useState('');
  const [highlightsDraft, setHighlightsDraft] = useState('');
  const [endingHookDraft, setEndingHookDraft] = useState('');

  useEffect(() => {
    if (!projectId) {
      return;
    }
    let active = true;
    const loadWorkspace = async (showLoading: boolean) => {
      if (showLoading) {
        setLoading(true);
        setWorkspace(null);
      }
      try {
        const workspaceResponse = await queryScriptPageWorkspace(projectId);
        if (active) {
          setWorkspace({
            projectId,
            script: workspaceResponse.data.script,
            versions: workspaceResponse.data.versions,
            episodes: workspaceResponse.data.episodes,
            episodeWarnings: workspaceResponse.data.episodeWarnings,
            analysis: workspaceResponse.data.analysis,
            globalUnderstanding: workspaceResponse.data.globalUnderstanding,
            characters: [],
            scenes: [],
            props: [],
            storyboards: [],
          });
        }
      } catch {
        if (active) {
          messageRef.current.error('剧本页加载失败');
        }
      } finally {
        if (active && showLoading) {
          setLoading(false);
        }
      }
    };
    void loadWorkspace(true);
    return () => {
      active = false;
    };
  }, [projectId]);

  const analysisExecutionActive =
    activeExecution?.businessType === 'SCRIPT_ANALYSIS_TASK' &&
    ['PENDING', 'RUNNING'].includes(activeExecution.status ?? '');
  const hasActiveAnalysis =
    analysisExecutionActive ||
    (workspace?.analysis?.stages || []).some((stage) =>
      ['PENDING', 'RUNNING', 'RETRYING'].includes(stage.status),
    );

  useEffect(() => {
    if (!hasActiveAnalysis) {
      return undefined;
    }
    let reconciled = false;
    const timer = window.setInterval(async () => {
      try {
        const response = await queryCurrentScriptAnalysis(projectId);
        setWorkspace((current) =>
          current ? { ...current, analysis: response.data } : current,
        );
        const stillActive = (response.data?.stages || []).some((stage) =>
          ['PENDING', 'RUNNING', 'RETRYING'].includes(stage.status),
        );
        if (!stillActive && !reconciled) {
          reconciled = true;
          window.clearInterval(timer);
          await refreshWorkspace();
        }
      } catch {
        // Keep the current shell and try again on the next polling tick.
      }
    }, 5000);
    return () => window.clearInterval(timer);
  }, [hasActiveAnalysis, projectId]);

  /*
   * The page keeps its shell visible while the initial workspace request is
   * pending, then polls only when the server reports unfinished analysis.
   */
  useEffect(() => {
    if (workspace?.analysis?.status !== 'FAILED') {
      return;
    }
    if (workspace.analysis.errorMessage) {
      messageRef.current.error(workspace.analysis.errorMessage);
    }
  }, [workspace?.analysis?.errorMessage, workspace?.analysis?.status]);

  const episodeBlocks = useMemo(
    () =>
      getEpisodeBlocks(
        workspace || {
          projectId,
          script: null,
          versions: [],
          characters: [],
          scenes: [],
          props: [],
          storyboards: [],
        },
      ).map((episode) => {
        const sourceEpisode = workspace?.episodes?.find(
          (item) => item.episodeNo === episode.episodeNo,
        );
        const content = sourceEpisode?.episodeId
          ? episodeContents[String(sourceEpisode.episodeId)]
          : undefined;
        return { ...episode, copy: content ?? episode.copy };
      }),
    [episodeContents, projectId, workspace],
  );
  const activeEpisode =
    episodeBlocks.find((item) => item.episodeNo === currentEpisodeNo) ||
    episodeBlocks[0];
  const script = workspace?.script;
  const analysis = workspace?.analysis;
  const displayedExecution =
    analysisExecutionActive && analysis && activeExecution
      ? {
          ...activeExecution,
          progress: analysis.overallProgress ?? activeExecution.progress,
          phase:
            analysis.status === 'FAILED'
              ? '正在结算本次任务'
              : analysis.currentAction || '正在同步分析进度',
        }
      : activeExecution;
  const reviewReady = workspace?.projectId === projectId && (!analysis || analysis.status === 'COMPLETED');
  const assetsSection = useSectionSeen(projectId, reviewReady);
  const assetStatsSection = useSectionSeen(projectId, reviewReady);
  const assetsNeeded = assetsSection.seen || assetStatsSection.seen;
  const episodesSection = useSectionSeen(projectId, reviewReady);
  const [assetsLoading, setAssetsLoading] = useState(false);
  const [assetsReadyProject, setAssetsReadyProject] = useState<number>();
  const [assetsError, setAssetsError] = useState(false);
  const [assetsRefresh, setAssetsRefresh] = useState(0);
  useEffect(() => {
    if (!assetsNeeded || !reviewReady) return;
    let active = true;
    setAssetsLoading(true);
    setAssetsError(false);
    queryAssetSettingsSummary(projectId).then((response) => {
      if (active) {
        setWorkspace((current) => current?.projectId === projectId ? {
          ...current, characters: response.data.characters || [], scenes: response.data.scenes || [], props: response.data.props || [],
        } : current);
        setAssetsReadyProject(projectId);
      }
    }).catch(() => {
      if (active) setAssetsError(true);
    }).finally(() => { if (active) setAssetsLoading(false); });
    return () => { active = false; };
  }, [projectId, reviewReady, assetsNeeded, assetsRefresh]);

  const tenantId = getCurrentTenantId();

  useEffect(() => {
    const episode = workspace?.episodes?.find(
      (item) => item.episodeNo === currentEpisodeNo,
    );
    const cacheKey = episode?.episodeId ? String(episode.episodeId) : undefined;
    if (
      !episodesSection.seen ||
      !episode?.episodeId ||
      !cacheKey ||
      loadedEpisodeIds.current.has(cacheKey)
    )
      return;
    let active = true;
    queryScriptEpisode(projectId, episode.episodeId)
      .then((response) => {
        if (active) {
          loadedEpisodeIds.current.add(cacheKey);
          setEpisodeContents((current) => ({
            ...current,
            [cacheKey]: response.data.content || '',
          }));
        }
      })
      .catch(() => {
        loadedEpisodeIds.current.delete(cacheKey);
      });
    return () => {
      active = false;
    };
  }, [currentEpisodeNo, projectId, workspace?.episodes, episodesSection.seen]);
  const refreshWorkspace = async () => {
    const workspaceResponse = await queryScriptPageWorkspace(projectId);
    loadedEpisodeIds.current.clear();
    setEpisodeContents({});
    setWorkspace((previous) => ({
      projectId,
      script: workspaceResponse.data.script,
      versions: workspaceResponse.data.versions,
      episodes: workspaceResponse.data.episodes,
      episodeWarnings: workspaceResponse.data.episodeWarnings,
      analysis: workspaceResponse.data.analysis,
      globalUnderstanding: workspaceResponse.data.globalUnderstanding,
      characters: previous?.projectId === projectId ? previous.characters : [],
      scenes: previous?.projectId === projectId ? previous.scenes : [],
      props: previous?.projectId === projectId ? previous.props : [],
      storyboards: [],
    }));
    setAssetsRefresh((value) => value + 1);
  };
  const followExecution = async (task?: API.AiExecutionResponse) => {
    if (!task?.id || !tenantId) {
      throw new Error('AI execution identity is missing');
    }
    setActiveExecution(task);
    const terminal = await aiExecutionTaskService.poll(
      tenantId,
      task.id,
      setActiveExecution,
    );
    setActiveExecution(terminal);
    await refreshWorkspace();
    return terminal;
  };
  const retryAnalysis = async (stageCode: string) => {
    try {
      const response = await retryScriptAnalysis(projectId, stageCode);
      const terminal = await followExecution(response.data);
      if (terminal.status !== 'SUCCEEDED') {
        message.error(terminal.errorMessage || '本次分析未完成，请查看分集处理详情');
        return;
      }
      message.success('分析重试已完成');
    } catch (error) {
      if (isPointEstimateCancelled(error)) return;
      message.error(error instanceof Error ? error.message : '分析重试失败');
    }
  };
  const reanalyzeCurrent = async (expectedModelId?: number) => {
    try {
      const response = await reanalyzeScript(projectId, expectedModelId);
      await followExecution(response.data);
      message.success('已重新发起分析');
    } catch (error) {
      if (isPointEstimateCancelled(error)) return;
      message.error(error instanceof Error ? error.message : '重新分析失败');
    }
  };

  const showReanalyzeConfirm = () => setReanalyzeOpen(true);
  const currentEpisode = workspace?.episodes?.find(
    (item) => item.episodeNo === currentEpisodeNo,
  );
  const beginSummaryEdit = () => {
    const content = currentEpisode?.formalSummary?.content;
    setSummaryDraft(content?.summary || '');
    setHighlightsDraft((content?.highlights || []).join('\n'));
    setEndingHookDraft(content?.endingHook || '');
    setSummaryEditing(true);
  };
  const saveSummary = async () => {
    if (!currentEpisode?.episodeId) return;
    const highlights = highlightsDraft
      .split('\n')
      .map((item) => item.trim())
      .filter(Boolean);
    if (
      !summaryDraft.trim() ||
      highlights.length < 2 ||
      highlights.length > 5
    ) {
      message.warning('概要不能为空，亮点需按行填写 2–5 条');
      return;
    }
    setSummarySaving(true);
    try {
      await updateEpisodeSummary(projectId, currentEpisode.episodeId, {
        summary: summaryDraft.trim(),
        highlights,
        endingHook: endingHookDraft.trim() || null,
        overwrite: true,
      });
      await refreshWorkspace();
      setSummaryEditing(false);
      message.success('本集概要已保存为正式数据');
    } catch {
      message.error('本集概要保存失败');
    } finally {
      setSummarySaving(false);
    }
  };
  const runDirectAgent = async (
    action: () => Promise<{ data: API.AiExecutionResponse }>,
    successMessage: string,
  ) => {
    setExecutionBusy(true);
    try {
      const response = await action();
      const terminal = await followExecution(response.data);
      if (terminal.status !== 'SUCCEEDED')
        throw new Error(terminal.errorMessage || '任务未完成');
      message.success(successMessage);
    } catch (error) {
      if (isPointEstimateCancelled(error)) return;
      message.error(error instanceof Error ? error.message : 'Agent 运行失败');
    } finally {
      setExecutionBusy(false);
    }
  };

  if (!projectId) {
    return null;
  }

  return (
    <div
      style={{
        minHeight: 'calc(100vh - 100px)',
        padding: '48px 0 88px',
        boxSizing: 'border-box',
        background: 'var(--app-color-bg-layout)',
      }}
    >
      <div style={{ width: 1000, margin: '0 auto' }}>
        {workspace?.versions.length ? (
          <section aria-label="历史版本" style={{ marginBottom: 16 }}>
            <label>
              历史版本　
              <select
                aria-label="选择历史版本"
                value={selectedVersionId || ''}
                onChange={(event) =>
                  setSelectedVersionId(Number(event.target.value) || undefined)
                }
              >
                <option value="">请选择版本</option>
                {workspace.versions.map((version) => (
                  <option key={version.id} value={version.id}>
                    版本 {version.versionNo}
                  </option>
                ))}
              </select>
            </label>
            {selectedVersionId ? (
              <section aria-label="历史版本正文" aria-busy={versionLoading}>
                {versionLoading ? (
                  '正在加载版本正文...'
                ) : versionError ? (
                  <div role="alert">
                    版本正文加载失败{' '}
                    <button
                      type="button"
                      onClick={() => setVersionRetry((value) => value + 1)}
                    >
                      重试版本
                    </button>
                  </div>
                ) : (
                  <pre
                    style={{
                      whiteSpace: 'pre-wrap',
                      maxHeight: 400,
                      overflow: 'auto',
                    }}
                  >
                    {versionContent}
                  </pre>
                )}
              </section>
            ) : null}
          </section>
        ) : null}
        <Flex
          justify="space-between"
          align="center"
          style={{ marginBottom: 12 }}
        >
          <div>
            <Typography.Title level={4} style={{ margin: 0, fontSize: 18 }}>
              线上剧本内容
            </Typography.Title>
            <Typography.Text type="secondary">
              {loading
                ? '正在加载剧本内容...'
                : '剧本信息、正文、大纲与分集剧情'}
            </Typography.Text>
          </div>
          {analysis?.status === 'COMPLETED' ? (
            <PointEstimateButton operations={[{ url: `/api/projects/${projectId}/script-analysis/current/reanalyze` }]} onClick={showReanalyzeConfirm}>重新AI分析</PointEstimateButton>
          ) : null}
        </Flex>

        {loading && !workspace ? (
          <section
            style={{
              background: 'var(--app-color-bg-container)',
              border: '1px solid var(--app-color-border)',
              borderRadius: 8,
              padding: 18,
              marginBottom: 14,
            }}
          >
            <Skeleton active paragraph={{ rows: 4 }} />
          </section>
        ) : null}

        <PointEstimateModal open={reanalyzeOpen} title="重新AI分析" okText="确认重分析" cancelText="取消"
          operations={[{ url: `/api/projects/${projectId}/script-analysis/current/reanalyze` }]}
          okButtonProps={{ danger: true }} onCancel={() => setReanalyzeOpen(false)}
          onOk={(_, estimate) => { setReanalyzeOpen(false); void reanalyzeCurrent(estimate?.lines[0]?.modelId); }}>
          重新分析会覆盖对应正式数据；用户后续仍可继续编辑。
        </PointEstimateModal>

        {analysis && analysis.status !== 'COMPLETED' ? (
          <ScriptAnalysisStateContainer
            projectId={projectId}
            analysis={analysis}
            onRetryStage={(stageCode) => void retryAnalysis(stageCode)}
          />
        ) : null}

        {activeExecution ? (
          <section
            aria-label="AI执行状态"
            style={{
              background: 'var(--app-color-bg-container)',
              border: '1px solid var(--app-color-border)',
              borderRadius: 8,
              padding: 18,
              marginBottom: 14,
            }}
          >
            <AiExecutionStatus
              task={displayedExecution || activeExecution}
              busy={executionBusy}
              onCancel={() => {
                if (!activeExecution.id || !tenantId) return;
                setExecutionBusy(true);
                aiExecutionTaskService
                  .cancel(tenantId, activeExecution.id)
                  .then(setActiveExecution)
                  .then(refreshWorkspace)
                  .finally(() => setExecutionBusy(false));
              }}
              onRetry={() => {
                if (!activeExecution.id || !tenantId) return;
                setExecutionBusy(true);
                aiExecutionTaskService
                  .retry(tenantId, activeExecution.id)
                  .then(followExecution)
                  .finally(() => setExecutionBusy(false));
              }}
            />
          </section>
        ) : null}

        {workspace && (!analysis || analysis.status === 'COMPLETED') ? (
          <>
            <section
              style={{
                display: 'grid',
                gridTemplateColumns: '160px minmax(0, 1fr)',
                gap: 32,
                minHeight: 220,
                marginBottom: 48,
              }}
            >
              <div
                style={{
                  width: 160,
                  height: 220,
                  overflow: 'hidden',
                  borderRadius: 8,
                  background: 'var(--app-color-bg-container)',
                  boxShadow: '0 4px 12px rgb(0 0 0 / 10%)',
                }}
              >
                {project?.coverUrl ? (
                  <ProjectCoverImage
                    native
                    status={project.coverStatus}
                    src={project.coverUrl}
                    alt="项目封面"
                    height="100%"
                    imageStyle={{ objectFit: 'cover', objectPosition: 'center' }}
                    style={{
                      width: '100%',
                      height: '100%',
                    }}
                  />
                ) : null}
              </div>
              <div>
                <Flex
                  justify="space-between"
                  align="center"
                  style={{ marginBottom: 12 }}
                >
                  <Typography.Title
                    level={3}
                    style={{ margin: 0, fontSize: 24 }}
                  >
                    {project?.name || script?.title || '未命名剧本'}
                  </Typography.Title>
                </Flex>
                <div
                  style={{
                    color: 'var(--app-color-text-secondary)',
                    fontSize: 12,
                    marginBottom: 16,
                  }}
                >
                  {episodeBlocks.length} 集　|　{project?.aspectRatio || '-'}
                  　|　720p　|　{project?.visualStyle || '-'}
                </div>
                <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                  <Tag color="blue">
                    {scriptTypeText[project?.scriptType || ''] || '剧本'}
                  </Tag>
                  <Tag>
                    {fileFormatText[project?.fileFormat || ''] || '剧本格式'}
                  </Tag>
                  <Tag>
                    {breakdownStrengthText[project?.breakdownStrength || ''] ||
                      '标准解析'}
                  </Tag>
                </div>
              </div>
            </section>

            <section style={{ marginBottom: 48 }}>
              <Typography.Title
                level={5}
                style={{ margin: '0 0 12px', fontSize: 16 }}
              >
                剧本类型
              </Typography.Title>
              <div
                style={{
                  border: '1px solid var(--app-color-border-secondary)',
                  borderRadius: 8,
                  background: 'var(--app-color-bg-container)',
                  padding: '16px 12px',
                }}
              >
                <div style={{ fontWeight: 600 }}>AI短剧</div>
                <div
                  style={{
                    marginTop: 4,
                    color: 'var(--app-color-text-secondary)',
                    fontSize: 13,
                  }}
                >
                  根据剧本内容智能规划叙事镜头，分角色演绎故事
                </div>
              </div>
            </section>

            <section style={{ marginBottom: 48 }}>
              <Flex
                justify="space-between"
                align="center"
                style={{ marginBottom: 12 }}
              >
                <Typography.Title level={5} style={{ margin: 0, fontSize: 16 }}>
                  故事概览
                </Typography.Title>
                <Typography.Text type="secondary">
                  AI 全局理解结果
                </Typography.Text>
              </Flex>
              <div
                style={{
                  display: 'grid',
                  gridTemplateColumns: '1fr 1fr',
                  gap: 0,
                  border: '1px solid var(--app-color-border-secondary)',
                  borderRadius: 8,
                  background: 'var(--app-color-bg-container)',
                  padding: '12px 24px',
                }}
              >
                {[
                  [
                    '一句话梗概',
                    String(
                      workspace?.globalUnderstanding?.content?.logline ||
                        '暂无全局说明',
                    ),
                  ],
                  [
                    '核心冲突',
                    String(
                      workspace?.globalUnderstanding?.content?.coreConflict ||
                        '-',
                    ),
                  ],
                  [
                    '主题',
                    listText(workspace?.globalUnderstanding?.content?.themes),
                  ],
                  [
                    '人物关系',
                    listText(
                      workspace?.globalUnderstanding?.content?.relationships,
                    ),
                  ],
                  [
                    '结尾钩子',
                    String(
                      workspace?.globalUnderstanding?.content?.endingHook ||
                        '-',
                    ),
                  ],
                ].map(([label, value]) => (
                  <div
                    key={label}
                    style={{
                      gridColumn: label === '一句话梗概' ? '1 / -1' : undefined,
                      display: 'grid',
                      gridTemplateColumns: '94px 1fr',
                      gap: 12,
                      padding: '12px 0',
                      borderBottom:
                        '1px solid var(--app-color-border-secondary)',
                      fontSize: 13,
                      lineHeight: '22px',
                    }}
                  >
                    <span style={{ color: 'var(--app-color-text-tertiary)' }}>
                      {label}
                    </span>
                    <span>{value}</span>
                  </div>
                ))}
              </div>
            </section>

            <section ref={assetsSection.ref} aria-label="人物小传" style={{ marginBottom: 48 }}>
              <Flex
                justify="space-between"
                align="center"
                style={{ marginBottom: 12 }}
              >
                <Typography.Title level={5} style={{ margin: 0, fontSize: 16 }}>
                  人物小传
                </Typography.Title>
                <Typography.Text type="secondary">
                  已有角色信息与视觉资产
                </Typography.Text>
              </Flex>
              {assetsError ? (
                <div role="alert">角色信息加载失败 {' '}
                  <Button onClick={() => setAssetsRefresh((value) => value + 1)}>重新加载角色信息</Button></div>
              ) : assetsLoading || assetsReadyProject !== projectId ? (
                <Skeleton />
              ) : workspace?.characters.length ? (
                <div
                  style={{
                    display: 'grid',
                    gridTemplateColumns: 'repeat(2, minmax(0, 1fr))',
                    gap: '24px 32px',
                  }}
                >
                  {(showAllCharacters
                    ? workspace.characters
                    : workspace.characters.slice(0, 6)
                  ).map((character) => {
                    const variants = character.visual?.variants || [];
                    const bindings = character.visual?.episodeBindings || [];
                    const variantCount = character.visualSummary?.variantCount
                      ?? character.visual?.variantCount ?? 0;
                    const hasBiography = character.identity?.trim()
                      || character.personality?.length || character.appearance?.trim();
                    return (
                      <article
                        key={character.id}
                        style={{
                          padding: 12,
                          border: '1px solid var(--app-color-border-secondary)',
                          borderRadius: 8,
                          background: 'var(--app-color-bg-container)',
                        }}
                      >
                        <div style={{ marginBottom: 8, fontWeight: 600 }}>
                          {character.name}
                        </div>
                        <div
                          style={{
                            minHeight: 48,
                            padding: '6px 10px',
                            borderRadius: 6,
                            background: 'var(--app-color-bg-layout)',
                            color: 'var(--app-color-text-secondary)',
                            fontSize: 12,
                            lineHeight: '19px',
                          }}
                        >
                          {hasBiography ? <>
                            身份：{character.identity || '-'}；性格：
                            {character.personality?.join('、') || '-'}；简介：
                            {character.appearance || '-'}
                          </> : character.prompt?.trim()
                            ? '暂未提取人物小传，可在「设定」页查看已有角色外观设定。'
                            : '暂未提取人物小传。'}
                        </div>
                        <div
                          style={{
                            margin: '12px 0 8px',
                            fontSize: 13,
                            fontWeight: 600,
                          }}
                        >
                          角色变装列表
                        </div>
                        {variants.length ? (
                          <div
                            style={{
                              display: 'grid',
                              gridTemplateColumns: 'repeat(2, minmax(0, 1fr))',
                              gap: 8,
                            }}
                          >
                            {variants.map((variant) => {
                              const episodeNos = bindings
                                .filter(
                                  (binding) =>
                                    binding.variantId === variant.id &&
                                    binding.status === 'ACTIVE',
                                )
                                .map((binding) => binding.episodeNo);
                              return (
                                <div
                                  key={variant.id}
                                  style={{
                                    display: 'grid',
                                    gridTemplateColumns:
                                      '28px minmax(0, 1fr) auto',
                                    alignItems: 'center',
                                    gap: 6,
                                    minWidth: 0,
                                    padding: '6px 8px',
                                    border:
                                      '1px solid var(--app-color-border-secondary)',
                                    borderRadius: 6,
                                    fontSize: 12,
                                  }}
                                >
                                  <span
                                    style={{
                                      display: 'grid',
                                      width: 24,
                                      height: 24,
                                      placeItems: 'center',
                                      borderRadius: 6,
                                      background: 'var(--app-color-primary-bg)',
                                      color: 'var(--app-color-primary)',
                                    }}
                                  >
                                    <UserOutlined />
                                  </span>
                                  <Typography.Text
                                    ellipsis={{ tooltip: variant.name }}
                                    style={{ minWidth: 0, fontSize: 12 }}
                                  >
                                    {variant.name}
                                  </Typography.Text>
                                  <span
                                    style={{
                                      color: 'var(--app-color-text-secondary)',
                                      whiteSpace: 'nowrap',
                                    }}
                                  >
                                    {episodeNos.length
                                      ? `第${episodeNos.join('、')}集`
                                      : '未绑定'}
                                  </span>
                                </div>
                              );
                            })}
                          </div>
                        ) : (
                          <Typography.Text
                            type="secondary"
                            style={{ fontSize: 12 }}
                          >
                            {variantCount > 0
                              ? `已识别 ${variantCount} 个角色形态${character.visualSummary ? `，覆盖 ${character.visualSummary.episodeCount} 集` : ''}。可在「设定」页查看变装详情。`
                              : '暂未识别角色形态。'}
                          </Typography.Text>
                        )}
                      </article>
                    );
                  })}
                </div>
              ) : (
                <Typography.Text type="secondary">
                  暂无角色数据，完成角色场景识别后将在此展示。
                </Typography.Text>
              )}
              {(workspace?.characters.length || 0) > 6 ? (
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    gap: 14,
                    marginTop: 24,
                  }}
                >
                  <span
                    style={{
                      flex: 1,
                      height: 1,
                      background: 'var(--app-color-border-secondary)',
                    }}
                  />
                  <Button
                    type="text"
                    onClick={() => setShowAllCharacters((current) => !current)}
                  >
                    {showAllCharacters ? '收起人物' : '查看更多人物'}
                  </Button>
                  <span
                    style={{
                      flex: 1,
                      height: 1,
                      background: 'var(--app-color-border-secondary)',
                    }}
                  />
                </div>
              ) : null}
            </section>
          </>
        ) : null}

        {analysis?.status === 'COMPLETED' && workspace ? (
          <section
            aria-label="正式分析结果"
            style={{
              background: 'var(--app-color-bg-container)',
              border: '1px solid var(--app-color-border)',
              borderRadius: 8,
              padding: 18,
              marginBottom: 14,
            }}
          >
            <Typography.Title level={5} style={{ marginTop: 0 }}>
              正式分析结果
            </Typography.Title>
            <div
              style={{
                display: 'grid',
                gap: 12,
                gridTemplateColumns: 'repeat(2, minmax(0, 1fr))',
              }}
            >
              <div style={metricStyle}>
                <span style={labelStyle}>剧情全局理解</span>
                <div style={{ marginTop: 6, lineHeight: '22px' }}>
                  {String(
                    workspace.globalUnderstanding?.content?.logline ||
                      '暂无全局说明',
                  )}
                </div>
              </div>
              <section ref={assetStatsSection.ref} aria-label="正式资产统计" style={metricStyle}>
                <span style={labelStyle}>正式资产</span>
                <div style={{ marginTop: 6, lineHeight: '22px' }}>
                  {assetsReadyProject === projectId ? <>角色 {workspace.characters.length} · 场景{' '}
                  {workspace.scenes.length} · 道具 {workspace.props.length}</> : assetsError ? '资产信息加载失败' : '资产信息按需加载中'}
                </div>
                <div
                  style={{
                    marginTop: 4,
                    fontSize: 12,
                    color: 'var(--app-color-text-secondary)',
                  }}
                >
                  {assetsReadyProject === projectId ? <>角色形态{' '}
                  {workspace.characters.reduce(
                    (sum, item) => sum + (item.visualSummary?.variantCount ?? item.visual?.variantCount ?? 0),
                    0,
                  )}{' '}
                  · 道具形态{' '}
                  {workspace.props.reduce(
                    (sum, item) => sum + (item.visualSummary?.variantCount ?? item.visual?.variantCount ?? 0),
                    0,
                  )}</> : null}
                </div>
              </section>
            </div>
          </section>
        ) : null}

        {workspace && (!analysis || analysis.status === 'COMPLETED') ? (
          <section
            ref={episodesSection.ref}
            aria-label="分集剧情"
            style={{
              background: 'var(--app-color-bg-container)',
              border: '1px solid var(--app-color-border)',
              borderRadius: 8,
              padding: 18,
            }}
          >
            <Flex justify="space-between" align="center">
              <Typography.Title level={5} style={{ margin: 0, fontSize: 16 }}>
                分集剧情
              </Typography.Title>
              {analysis?.status === 'COMPLETED' ? (
                <PointEstimateButton operations={[{ url: `/api/projects/${projectId}/script-analysis/current/regenerate-episodes` }]}
                  loading={executionBusy || undefined}
                  onClick={() =>
                    void runDirectAgent(
                      () => regenerateEpisodeSplitting(projectId),
                      '剧集拆分已按当前剧本覆盖生成',
                    )
                  }
                >
                  单独重跑剧集拆分
                </PointEstimateButton>
              ) : null}
            </Flex>
            {workspace.episodeWarnings?.length ? (
              <Alert
                type="warning"
                showIcon
                title="分集提示（不影响保存和后续处理）"
                description={
                  <ul style={{ margin: 0, paddingInlineStart: 20 }}>
                    {workspace.episodeWarnings.map((warning) => (
                      <li key={warning.code + warning.message}>
                        {warning.message}
                      </li>
                    ))}
                  </ul>
                }
                style={{ marginTop: 14 }}
              />
            ) : null}
            <div
              style={{
                display: 'grid',
                gridTemplateColumns: '32px minmax(0, 1fr) 32px',
                gap: 8,
                alignItems: 'center',
                margin: '14px 0',
              }}
            >
              <Tooltip title="上一组剧集">
                <button
                  type="button"
                  aria-label="上一组剧集"
                  onClick={() =>
                    episodeSelectorRef.current?.scrollBy({
                      left: -320,
                      behavior: 'smooth',
                    })
                  }
                  style={{
                    width: 32,
                    height: 32,
                    padding: 0,
                    borderRadius: 4,
                    border: '1px solid var(--app-color-border)',
                    background: 'var(--app-color-bg-container)',
                    color: 'var(--app-color-text-secondary)',
                    cursor: 'pointer',
                  }}
                >
                  <LeftOutlined />
                </button>
              </Tooltip>
              <section
                ref={episodeSelectorRef}
                aria-label="分集选择器"
                style={{
                  display: 'flex',
                  gap: 8,
                  overflowX: 'auto',
                  scrollbarWidth: 'none',
                  scrollBehavior: 'smooth',
                  padding: '1px 0',
                }}
              >
                {episodeBlocks.map((item) => {
                  const active = item.episodeNo === currentEpisodeNo;
                  return (
                    <button
                      key={item.episodeNo}
                      type="button"
                      onClick={() => setCurrentEpisodeNo(item.episodeNo)}
                      style={{
                        flex: '0 0 32px',
                        width: 32,
                        height: 32,
                        padding: 0,
                        borderRadius: 4,
                        border: active
                          ? '1px solid var(--app-color-primary)'
                          : '1px solid var(--app-color-border)',
                        background: active
                          ? 'var(--app-color-primary-bg)'
                          : 'var(--app-color-bg-container)',
                        color: active
                          ? 'var(--app-color-primary)'
                          : 'var(--app-color-text-secondary)',
                        fontSize: 12,
                        fontWeight: active ? 700 : 500,
                        cursor: 'pointer',
                      }}
                    >
                      {item.episodeNo}
                    </button>
                  );
                })}
              </section>
              <Tooltip title="下一组剧集">
                <button
                  type="button"
                  aria-label="下一组剧集"
                  onClick={() =>
                    episodeSelectorRef.current?.scrollBy({
                      left: 320,
                      behavior: 'smooth',
                    })
                  }
                  style={{
                    width: 32,
                    height: 32,
                    padding: 0,
                    borderRadius: 4,
                    border: '1px solid var(--app-color-border)',
                    background: 'var(--app-color-bg-container)',
                    color: 'var(--app-color-text-secondary)',
                    cursor: 'pointer',
                  }}
                >
                  <RightOutlined />
                </button>
              </Tooltip>
            </div>

            <Typography.Text strong>当前集剧情正文</Typography.Text>
            {currentEpisode?.formalSummary ? (
              <div
                style={{
                  margin: '0 0 12px',
                  padding: 12,
                  borderRadius: 8,
                  background: 'var(--app-color-bg-layout)',
                }}
              >
                {summaryEditing ? (
                  <div style={{ display: 'grid', gap: 8 }}>
                    <Input.TextArea
                      aria-label="概要"
                      value={summaryDraft}
                      onChange={(event) => setSummaryDraft(event.target.value)}
                      autoSize={{ minRows: 3 }}
                    />
                    <Input.TextArea
                      aria-label="亮点"
                      value={highlightsDraft}
                      onChange={(event) =>
                        setHighlightsDraft(event.target.value)
                      }
                      autoSize={{ minRows: 2 }}
                      placeholder="每行一条亮点，共 2–5 条"
                    />
                    <Input.TextArea
                      aria-label="结尾钩子"
                      value={endingHookDraft}
                      onChange={(event) =>
                        setEndingHookDraft(event.target.value)
                      }
                      autoSize={{ minRows: 1 }}
                      placeholder="没有明确证据可留空"
                    />
                    <Flex gap={8}>
                      <Button
                        type="primary"
                        loading={summarySaving || undefined}
                        onClick={() => void saveSummary()}
                      >
                        保存概要
                      </Button>
                      <Button onClick={() => setSummaryEditing(false)}>
                        取消
                      </Button>
                    </Flex>
                  </div>
                ) : (
                  <>
                    <div>{currentEpisode.formalSummary.content.summary}</div>
                    <div
                      style={{
                        marginTop: 4,
                        fontSize: 12,
                        color: 'var(--app-color-text-secondary)',
                      }}
                    >
                      亮点：
                      {listText(
                        currentEpisode.formalSummary.content.highlights,
                      )}
                      {' · '}钩子：
                      {currentEpisode.formalSummary.content.endingHook || '-'}
                    </div>
                    <Flex gap={8} wrap style={{ marginTop: 8 }}>
                      <Button size="small" onClick={beginSummaryEdit}>
                        编辑概要
                      </Button>
                      <PointEstimateButton operations={currentEpisode.episodeId ? [{ url: `/api/projects/${projectId}/episodes/${currentEpisode.episodeId}/summary/regenerate`, data: { overwrite: true } }] : undefined}
                        size="small"
                        loading={executionBusy || undefined}
                        onClick={() =>
                          currentEpisode.episodeId &&
                          void runDirectAgent(
                            () =>
                              regenerateEpisodeSummary(
                                projectId,
                                currentEpisode.episodeId as number,
                              ),
                            '本集概要已覆盖生成',
                          )
                        }
                      >
                        AI 重生成本集概要
                      </PointEstimateButton>
                      <PointEstimateButton operations={currentEpisode.episodeId ? [{ url: `/api/projects/${projectId}/episodes/${currentEpisode.episodeId}/assets/regenerate` }] : undefined}
                        size="small"
                        loading={executionBusy || undefined}
                        onClick={() =>
                          currentEpisode.episodeId &&
                          void runDirectAgent(
                            () =>
                              regenerateEpisodeAssets(
                                projectId,
                                currentEpisode.episodeId as number,
                              ),
                            '本集角色、场景、道具已重新识别',
                          )
                        }
                      >
                        AI 重识别本集资产
                      </PointEstimateButton>
                    </Flex>
                  </>
                )}
              </div>
            ) : null}
            <Input.TextArea
              value={
                activeEpisode?.copy ||
                (currentEpisode?.episodeId
                  ? '正在加载本集正文...'
                  : '暂无本集正文')
              }
              readOnly
              autoSize={{ minRows: 22, maxRows: 34 }}
              style={{
                marginTop: 8,
                background: 'var(--app-color-bg-container)',
                borderColor: 'var(--app-color-border-secondary)',
                borderRadius: 8,
                color: 'var(--app-color-text)',
                fontSize: 14,
                lineHeight: '25px',
              }}
            />
          </section>
        ) : null}
      </div>
    </div>
  );
};

export default ProductionWorkbenchScript;
