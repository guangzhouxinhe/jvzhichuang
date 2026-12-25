import {
  CheckCircleOutlined,
  DownloadOutlined,
  EditOutlined,
  LeftOutlined,
  LoadingOutlined,
  ReloadOutlined,
  RightOutlined,
  ScissorOutlined,
  VideoCameraOutlined,
} from '@ant-design/icons';
import { history } from '@umijs/max';
import { App, Button, Drawer, Dropdown, Modal, Select, Spin } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { receiveDownload, waitForDownload } from '@/pages/downloads/service';
import { getCurrentTenantId } from '@/services/account-team/auth';
import ShotProductionWorkspace from './ShotProductionWorkspace';
import StableImage from './StableImage';
import {
  type AiVideoTask,
  type AiVideoResult,
  createEpisodeComposeTask,
  downloadEpisodeStoryboardVideos,
  downloadEpisodeVideoVersion,
  downloadStoryboardVideo,
  type EpisodeComposeTask,
  type EpisodeVideoVersion,
  exportJianyingDraft,
  queryEpisodeComposeTasks,
  queryEpisodeVideoVersions,
  queryStoryboardMedia,
  type StoryboardWorkspacePage,
} from './service';
import VideoPreviewPlayer from './VideoPreviewPlayer';
import VideoStoryboardTimeline from './VideoStoryboardTimeline';
import {
  formatVideoTime,
  getShotState,
  loadVideoEpisode,
  normalizeVideoHistory,
  reconcileSelectedStoryboardId,
  readVideoWorkbenchSelection,
  storyboardEditPath,
} from './video-workbench-state';
import { buildTimeline, type TimelineSeekTarget } from './video-timeline-state';
import './video-workbench.css';

type Props = { projectId: number; canEdit?: boolean; playEpisode?: number };
type Selection = ReturnType<typeof readVideoWorkbenchSelection>;
const runningStatuses = new Set([
  'PENDING_VALIDATION',
  'PENDING',
  'PROCESSING',
  'SUBMITTING',
  'GENERATING',
]);
const composeLabels: Record<string, string> = {
  PENDING_VALIDATION: '等待校验',
  VALIDATION_FAILED: '校验失败',
  PENDING: '等待合成',
  PROCESSING: '合成中',
  SUCCEEDED: '合成成功',
  FAILED: '合成失败',
  CANCELED: '已取消',
};

function restoreSelection(key: string): Selection | undefined {
  return readVideoWorkbenchSelection(sessionStorage.getItem(key));
}

export default function VideoWorkbench({ projectId, canEdit = false, playEpisode }: Props) {
  const { message } = App.useApp();
  const selectionKey = `video-workbench:${getCurrentTenantId()}:${projectId}`;
  const pendingPlay = useRef(playEpisode);
  const [initialSelection] = useState(() => playEpisode ? undefined : restoreSelection(selectionKey));
  const [episodeNo, setEpisodeNo] = useState<number | undefined>(
    playEpisode ?? initialSelection?.episodeNo,
  );
  const [selectedId, setSelectedId] = useState<number | undefined>(
    initialSelection?.storyboardId,
  );
  const [workspace, setWorkspace] = useState<StoryboardWorkspacePage>();
  const [videoTasks, setVideoTasks] = useState<AiVideoTask[]>([]);
  const [videoResults, setVideoResults] = useState<AiVideoResult[]>([]);
  const [versions, setVersions] = useState<EpisodeVideoVersion[]>([]);
  const [composeTasks, setComposeTasks] = useState<EpisodeComposeTask[]>([]);
  const [versionId, setVersionId] = useState<number>();
  const [mode, setMode] = useState<'shot' | 'episode'>('shot');
  const [playing, setPlaying] = useState(false);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState('');
  const [metadataError, setMetadataError] = useState('');
  const [metadataReady, setMetadataReady] = useState(false);
  const [refresh, setRefresh] = useState(0);
  const [recordsOpen, setRecordsOpen] = useState(false);
  const [composeOpen, setComposeOpen] = useState(false);
  const [composing, setComposing] = useState(false);
  const [downloading, setDownloading] = useState(false);
  const [exporting, setExporting] = useState(false);
  const exportPending = useRef<AbortController | undefined>(undefined);
  const [playbackSnapshot, setPlaybackSnapshot] = useState<{ playbackKey: string; currentTime: number; duration: number; measured: boolean }>();
  const [seekRequest, setSeekRequest] = useState<{ requestId: number; playbackKey: string; mediaKey?: string; seconds: number }>();
  const [timelineZoom, setTimelineZoom] = useState(initialSelection?.zoom || 1);
  const seekId = useRef(0);
  const resumeAfterSeek = useRef(false);
  const restoredTime = useRef(false);
  const requestId = useRef(0);
  const loadedEpisode = useRef<number | undefined>(undefined);
  const episodeRef = useRef(episodeNo);
  episodeRef.current = episodeNo;
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    const stopWaiting = () => exportPending.current?.abort();
    window.addEventListener('current-tenant-changed', stopWaiting);
    return () => {
      mounted.current = false;
      window.removeEventListener('current-tenant-changed', stopWaiting);
      stopWaiting();
    };
  }, []);

  useEffect(() => {
    const id = ++requestId.current;
    let canceled = false;
    const obsolete = () => canceled || requestId.current !== id;
    const isInitial =
      loadedEpisode.current === undefined ||
      (episodeNo !== undefined && loadedEpisode.current !== episodeNo);
    if (isInitial) {
      setLoading(true);
      setMetadataReady(false);
    }
    setRefreshing(true);
    setError('');
    const load = async () => {
      const data = await loadVideoEpisode(projectId, episodeNo, obsolete);
      if (obsolete()) return;
      loadedEpisode.current = data.episodeNo;
      setWorkspace(data);
      setSelectedId((previous) => reconcileSelectedStoryboardId(previous, data.storyboards));
      setLoading(false);
      const ids = data.storyboards.map((shot) => shot.id);
      const batches: number[][] = [];
      for (let index = 0; index < ids.length; index += 50)
        batches.push(ids.slice(index, index + 50));
      const results = await Promise.allSettled([
        Promise.all(
          batches.map((batch) => queryStoryboardMedia(projectId, batch)),
        ),
        queryEpisodeVideoVersions(projectId, data.episodeNo, {
          current: 1,
          pageSize: 100,
        }),
        queryEpisodeComposeTasks(projectId, {
          episodeNo: data.episodeNo,
          current: 1,
          pageSize: 20,
        }),
      ]);
      if (obsolete()) return;
      const [media, versionResponse, taskResponse] = results;
      if (media.status === 'fulfilled') {
        setVideoResults(media.value.flatMap((response) =>
          normalizeVideoHistory(response.data.videoHistory)));
        setVideoTasks(
          media.value.flatMap((response) => response.data.videoTasks || []),
        );
      }
      if (versionResponse.status === 'fulfilled') {
        const nextVersions = versionResponse.value.data.data.filter(
          (version) => !!version.videoUrl,
        );
        setVersions(nextVersions);
        setVersionId((previous) =>
          nextVersions.some((version) => version.id === previous)
            ? previous
            : (
                nextVersions.find((version) => version.current) ||
                nextVersions[0]
              )?.id,
        );
        if (!nextVersions.length) setMode('shot');
      }
      if (taskResponse.status === 'fulfilled')
        setComposeTasks(taskResponse.value.data.data);
      const failed = results.some((result) => result.status === 'rejected');
      setMetadataError(
        failed ? '部分任务状态或成片版本加载失败，请刷新重试。' : '',
      );
      setMetadataReady(!failed);
    };
    void load()
      .catch(() => {
        if (!obsolete()) {
          setError('分镜加载失败，请重新加载。');
          setMetadataReady(false);
        }
      })
      .finally(() => {
        if (!obsolete()) {
          setLoading(false);
          setRefreshing(false);
        }
      });
    return () => {
      canceled = true;
    };
  }, [projectId, episodeNo, refresh]);

  const activeEpisode = episodeNo ?? workspace?.episodeNo;
  const currentWorkspace =
    workspace?.episodeNo === activeEpisode ? workspace : undefined;
  const shots = currentWorkspace?.storyboards || [];
  const selectedIndex = shots.findIndex((shot) => shot.id === selectedId);
  const selected = shots[selectedIndex];
  const rawSelectedState = selected
    ? getShotState(selected, videoTasks, videoResults)
    : undefined;
  const historicalPlaybackRef = useRef<{
    storyboardId: number;
    state: NonNullable<typeof rawSelectedState>;
  } | undefined>(undefined);
  const selectedState = selected && historicalPlaybackRef.current?.storyboardId === selected.id
    && historicalPlaybackRef.current.state.mediaKey === rawSelectedState?.mediaKey
    ? historicalPlaybackRef.current.state
    : rawSelectedState;
  useEffect(() => {
    if (!selected || !playing || !rawSelectedState?.mediaKey?.startsWith('result:')) return;
    if (!historicalPlaybackRef.current || historicalPlaybackRef.current.storyboardId !== selected.id)
      historicalPlaybackRef.current = { storyboardId: selected.id, state: rawSelectedState };
  }, [playing, selected, rawSelectedState]);
  const mediaIdentityRef = useRef<string | undefined>(undefined);
  useEffect(() => {
    const mediaKey = selectedState?.mediaKey;
    if (!selected || mediaIdentityRef.current === undefined) {
      mediaIdentityRef.current = mediaKey;
      return;
    }
    if (mediaIdentityRef.current !== mediaKey) {
      mediaIdentityRef.current = mediaKey;
      historicalPlaybackRef.current = undefined;
      setPlaying(false);
      setPlaybackSnapshot(undefined);
      setSeekRequest((request) => request?.playbackKey === `shot:${selected.id}` && request.mediaKey === mediaKey ? request : undefined);
    }
  }, [selected, selectedState?.mediaKey]);
  useEffect(() => {
    if (restoredTime.current || loading || !initialSelection?.localTime || !selectedId) return;
    if (initialSelection.storyboardId !== selectedId) return;
    if (initialSelection.mediaKey && initialSelection.mediaKey !== selectedState?.mediaKey) return;
    restoredTime.current = true;
    setSeekRequest({
      requestId: ++seekId.current,
      playbackKey: `shot:${selectedId}`,
      mediaKey: selectedState?.mediaKey,
      seconds: Math.max(0, initialSelection.localTime),
    });
  }, [initialSelection, loading, selectedId, selectedState?.mediaKey]);
  const version = versions.find((item) => item.id === versionId);
  useEffect(() => {
    if (!pendingPlay.current || loading || refreshing || currentWorkspace?.episodeNo !== pendingPlay.current) return;
    if (version) {
      setMode('episode');
    } else {
      const first = shots.find(shot => getShotState(shot, videoTasks, videoResults).src);
      if (first && selectedId !== first.id) {
        setSelectedId(first.id);
        return;
      }
      if (!first) {
        pendingPlay.current = undefined;
        message.error('本集暂无可播放的视频');
        return;
      }
    }
    pendingPlay.current = undefined;
    setPlaying(true);
  }, [loading, refreshing, currentWorkspace, version, shots, selectedId, videoTasks, videoResults, message]);
  const playableCount = shots.filter(
    (shot) => !!getShotState(shot, videoTasks, videoResults).src,
  ).length;
  // Composition and storyboard downloads use the explicitly selected version.
  const selectedVideoCount = shots.filter((shot) => shot.currentShotVideoUrl || shot.currentVideoUrl).length;
  const busy = composeTasks.some((task) => runningStatuses.has(task.status));
  const shouldPoll =
    busy || videoTasks.some((task) => runningStatuses.has(task.status));
  useEffect(() => {
    if (!shouldPoll || refreshing) return;
    const timer = window.setInterval(() => {
      if (!document.hidden) setRefresh((value) => value + 1);
    }, 8000);
    return () => window.clearInterval(timer);
  }, [shouldPoll, refreshing]);

  useEffect(() => {
    if (!currentWorkspace || loading) return;
    try {
      sessionStorage.setItem(
        selectionKey,
        JSON.stringify({
          episodeNo: currentWorkspace.episodeNo,
          storyboardId: selectedId,
          localTime: playbackSnapshot?.playbackKey === `shot:${selectedId}`
            ? playbackSnapshot.currentTime
            : 0,
          mediaKey: selectedState?.mediaKey,
          zoom: timelineZoom,
        }),
      );
    } catch {
      /* Storage may be disabled. Navigation still works. */
    }
  }, [currentWorkspace, selectedId, selectionKey, loading, playbackSnapshot, selectedState?.mediaKey, timelineZoom]);

  const selectEpisode = (next: number) => {
    if (next === activeEpisode) return;
    ++requestId.current;
    pendingPlay.current = undefined;
    setEpisodeNo(next);
    setPlaying(false);
    setSelectedId(undefined);
    setPlaybackSnapshot(undefined);
    setSeekRequest(undefined);
    setTimelineZoom(1);
    restoredTime.current = false;
    setMode('shot');
    setLoading(true);
    setVersions([]);
    setVersionId(undefined);
    setVideoTasks([]);
    setComposeTasks([]);
    setMetadataReady(false);
    setMetadataError('');
    setError('');
    setComposeOpen(false);
  };
  const edit = () => {
    if (selected)
      history.push(storyboardEditPath(projectId, selected, selectedIndex));
  };
  const chooseShot = (id: number) => {
    historicalPlaybackRef.current = undefined;
    setPlaying(false);
    setSelectedId(id);
    setMode('shot');
  };
  const canCompose =
    canEdit &&
    !!shots.length &&
    selectedVideoCount === shots.length &&
    metadataReady &&
    !loading &&
    !refreshing &&
    !error &&
    !busy;
  const startComposition = async () => {
    if (!canCompose || !activeEpisode || composing) return;
    const submittedEpisode = activeEpisode;
    setComposing(true);
    try {
      const response = await createEpisodeComposeTask(projectId, {
        episodeNo: submittedEpisode,
        outputFormat: 'mp4',
        generateCover: true,
      });
      if (
        !mounted.current ||
        (episodeRef.current !== undefined &&
          episodeRef.current !== submittedEpisode)
      )
        return;
      const task = response.data;
      if (['VALIDATION_FAILED', 'FAILED', 'CANCELED'].includes(task.status)) {
        message.error(task.errorMessage || composeLabels[task.status]);
      } else {
        message.success(
          task.status === 'SUCCEEDED' ? '整集合成完成' : '整集合成任务已创建',
        );
      }
      setComposeTasks((previous) => [
        task,
        ...previous.filter((item) => item.id !== task.id),
      ]);
      setComposeOpen(false);
      setRefresh((value) => value + 1);
    } catch {
      if (mounted.current)
        message.error('整集合成失败，请查看任务记录后重试。');
    } finally {
      if (mounted.current) setComposing(false);
    }
  };
  const exportUnavailable = loading || refreshing || error
    ? '请等待本集分镜加载完成'
    : !activeEpisode || !shots.length
      ? '本集暂无分镜可导出'
      : selectedVideoCount !== shots.length
        ? `还有 ${shots.length - selectedVideoCount} 个分镜未选用视频`
        : undefined;
  const exportDraft = async () => {
    if (!activeEpisode || exportUnavailable || exportPending.current) return;
    const tenant = getCurrentTenantId();
    if (!tenant) {
      message.error('请先选择团队。');
      return;
    }
    const controller = new AbortController();
    const { signal } = controller;
    exportPending.current = controller;
    setExporting(true);
    try {
      const task = await exportJianyingDraft(projectId, activeEpisode, signal);
      const ready = await waitForDownload(tenant, task, signal);
      if (getCurrentTenantId() !== tenant) return;
      await receiveDownload(tenant, ready, signal);
    } catch (error) {
      if (mounted.current && !signal.aborted)
        message.error(error instanceof Error ? error.message : '剪映草稿导出失败，请重试。');
    } finally {
      exportPending.current = undefined;
      if (mounted.current) setExporting(false);
    }
  };
  const download = async (kind: string) => {
    if (downloading || loading) return;
    if (kind === 'merged' && !version) return;
    if (kind === 'shot' && (!selected || !(selected.currentShotVideoUrl || selected.currentVideoUrl))) return;
    if (kind === 'all' && (!activeEpisode || !selectedVideoCount)) return;
    if (!['merged', 'shot', 'all'].includes(kind)) return;
    setDownloading(true);
    try {
      if (kind === 'merged' && version)
        await downloadEpisodeVideoVersion(projectId, version.id);
      if (kind === 'shot' && selected)
        await downloadStoryboardVideo(projectId, selected.id);
      if (kind === 'all' && activeEpisode)
        await downloadEpisodeStoryboardVideos(projectId, activeEpisode);
    } catch {
      if (mounted.current)
        message.error(
          kind === 'merged'
            ? '成片下载失败，请重试。'
            : kind === 'shot'
              ? '分镜下载失败，请重试。'
              : '批量下载失败，请重试。',
        );
    } finally {
      if (mounted.current) setDownloading(false);
    }
  };
  const currentEpisode = workspace?.episodes.find(
    (episode) => episode.episodeNo === activeEpisode,
  );
  const totalDuration = shots.reduce(
    (total, shot) => total + Math.max(0, shot.durationSeconds || 0),
    0,
  );
  const timeline = buildTimeline(shots.map((shot) => ({
    storyboardId: shot.id,
    durationSeconds: Math.max(0, shot.durationSeconds || 5),
    estimated: !getShotState(shot, videoTasks, videoResults).src,
  })));
  const selectedTimeline = selected ? timeline.find((item) => item.storyboardId === selected.id) : undefined;
  const timelineTime = selectedTimeline && playbackSnapshot?.playbackKey === `shot:${selected.id}`
    ? selectedTimeline.start + playbackSnapshot.currentTime
    : selectedTimeline?.start || 0;
  const seekToTimelineTarget = (target: TimelineSeekTarget) => {
    const shot = shots.find((item) => item.id === target.storyboardId);
    if (!shot) return;
    resumeAfterSeek.current = playing;
    setPlaying(false);
    setSelectedId(shot.id);
    setMode('shot');
    const requestId = ++seekId.current;
    setSeekRequest({ requestId, playbackKey: `shot:${shot.id}`, mediaKey: getShotState(shot, videoTasks, videoResults).mediaKey, seconds: target.localTime });
  };
  const src = mode === 'episode' ? version?.videoUrl : selectedState?.src;
  const emptyPreview = selected ? (
    <div className="video-empty-preview">
      {selected.firstFrameUrl && (
        <StableImage
          src={selected.firstFrameUrl}
          alt={`分镜${selected.shotNo}首帧`}
          style={{ position: 'absolute', inset: 0 }}
          imageStyle={{ objectFit: 'contain', width: '100%', height: '100%' }}
        />
      )}
      <div className="video-empty-message">
        {selectedState?.kind === 'generating' ? (
          <LoadingOutlined />
        ) : (
          <VideoCameraOutlined />
        )}
        <strong>
          {selectedState?.kind === 'generating'
            ? '分镜视频生成中'
            : selectedState?.kind === 'failed'
              ? '分镜视频生成失败'
              : '该分镜尚未生成视频'}
        </strong>
        <span>
          {selectedState?.kind === 'generating'
            ? '生成完成后自动更新，可先查看其他分镜'
            : selectedState?.error || '可播放首帧预演，或点击「编辑分镜」生成视频'}
        </span>
      </div>
    </div>
  ) : (
    <div className="video-empty-message">
      <VideoCameraOutlined />
      <strong>本集暂无分镜</strong>
      <span>请先在分镜页面完成拆解</span>
      <Button
        onClick={() =>
          history.push(
            `/projects/${projectId}/production-workbench/storyboard${activeEpisode ? `?episodeNo=${activeEpisode}` : ''}`,
          )
        }
      >
        前往分镜页面
      </Button>
    </div>
  );

  return (
    <div className="video-workbench">
      <nav className="video-episode-rail" aria-label="集数选择">
        <span className="video-episode-caption">集数</span>
        <div className="video-episode-list">
          {(workspace?.episodes || []).map((episode) => (
            <button
              type="button"
              key={episode.episodeNo}
              aria-label={`第${episode.episodeNo}集 ${episode.title}`}
              aria-pressed={episode.episodeNo === activeEpisode}
              title={`第${episode.episodeNo}集 · ${episode.title}`}
              onClick={() => selectEpisode(episode.episodeNo)}
            >
              {String(episode.episodeNo).padStart(2, '0')}
            </button>
          ))}
        </div>
      </nav>
      <main className="video-workbench-main">
        <header className="video-workbench-toolbar">
          <div className="video-episode-info">
            <h1>
              {activeEpisode
                ? `第 ${String(activeEpisode).padStart(2, '0')} 集`
                : '视频工作台'}
            </h1>
            <span className="video-episode-title">{currentEpisode?.title}</span>
            {!loading && (
              <>
                <span className="video-shot-count">{shots.length} 个分镜</span>
                <span className="video-ready-count">
                  <CheckCircleOutlined /> {playableCount} / {shots.length}{' '}
                  视频就绪
                </span>
              </>
            )}
          </div>
          <div className="video-workbench-actions">
            <Button
              aria-label="刷新视频状态"
              title="刷新视频状态"
              icon={<ReloadOutlined />}
              loading={refreshing}
              onClick={() => setRefresh((value) => value + 1)}
            />
            <Button onClick={() => setRecordsOpen(true)}>任务记录</Button>
            <span title={exportUnavailable ?? '导出到剪映'}>
              <Button
                aria-label={exportUnavailable ? `导出到剪映：${exportUnavailable}` : '导出到剪映'}
                icon={<ScissorOutlined aria-hidden="true" />}
                disabled={!!exportUnavailable}
                loading={exporting}
                onClick={() => void exportDraft()}
              >
                导出
              </Button>
            </span>
            <Dropdown
              trigger={['click']}
              placement="bottomRight"
              menu={{
                items: [
                  {
                    key: 'merged',
                    label: '下载合并视频',
                    disabled: !version || loading || downloading,
                  },
                  {
                    key: 'shot',
                    label: '下载分镜视频',
                    disabled: !(selected?.currentShotVideoUrl || selected?.currentVideoUrl) || loading || downloading,
                  },
                  {
                    key: 'all',
                    label: '下载所有视频',
                    disabled:
                      !activeEpisode ||
                      !selectedVideoCount ||
                      loading ||
                      downloading,
                  },
                ],
                onClick: ({ key }) => {
                  void download(key);
                },
              }}
            >
              <Button
                aria-label="下载"
                icon={<DownloadOutlined />}
                loading={downloading}
                disabled={loading || downloading}
              >
                下载
              </Button>
            </Dropdown>
            <Button
              type="primary"
              disabled={!canCompose || composing}
              loading={composing}
              title={
                !canEdit
                  ? '当前账号无编辑权限'
                  : selectedVideoCount < shots.length
                    ? '请在分镜页为本集所有分镜选用视频后合成'
                    : undefined
              }
              onClick={() => setComposeOpen(true)}
            >
              {busy ? '整集合成中' : '合成整集'}
            </Button>
          </div>
        </header>
        {metadataError && (
          <div className="video-status-notice" role="alert">
            {metadataError}
            <button
              type="button"
              onClick={() => setRefresh((value) => value + 1)}
            >
              刷新
            </button>
          </div>
        )}
        {error ? (
          <div className="video-workbench-placeholder" role="alert">
            <p>{error}</p>
            <Button onClick={() => setRefresh((value) => value + 1)}>
              重新加载
            </Button>
          </div>
        ) : loading ? (
          <div className="video-workbench-placeholder" role="status">
            <Spin />
            <p>正在加载本集分镜…</p>
          </div>
        ) : (
          <>
            <VideoPreviewPlayer
              active={!recordsOpen}
              src={src}
              playbackKey={mode === 'shot' ? `shot:${selected?.id}` : `episode:${version?.id}`}
              previewDuration={mode === 'shot' && selected ? selected.durationSeconds || 5 : undefined}
              playing={playing}
              seekRequest={mode === 'shot' && seekRequest?.mediaKey === selectedState?.mediaKey ? seekRequest : undefined}
              onSeekApplied={() => {
                if (resumeAfterSeek.current) {
                  resumeAfterSeek.current = false;
                  setPlaying(true);
                }
              }}
              onPlaybackSnapshot={setPlaybackSnapshot}
              onPlayingChange={setPlaying}
              onEnded={() => {
                if (mode === 'shot' && selectedIndex >= 0 && selectedIndex < shots.length - 1) {
                  setSelectedId(shots[selectedIndex + 1].id);
                } else setPlaying(false);
              }}
              poster={
                mode === 'episode'
                  ? version?.coverUrl || undefined
                  : selectedState?.cover
              }
              label={
                mode === 'episode'
                  ? `第${activeEpisode}集 · ${version?.versionName || '整集成片'}`
                  : selected
                    ? `分镜 ${String(selected.shotNo).padStart(2, '0')} · ${selected.shotType || '镜头'}`
                    : '视频预览'
              }
              sourceLabel={
                mode === 'episode'
                  ? '整集成片'
                  : selectedState?.sourceLabel || ''
              }
              empty={emptyPreview}
              leadingControls={
                <>
                  <button
                    type="button"
                    aria-pressed={mode === 'shot'}
                    onClick={() => { setPlaying(false); setMode('shot'); }}
                  >
                    单镜头
                  </button>
                  <button
                    type="button"
                    aria-pressed={mode === 'episode'}
                    disabled={!version}
                    title={!version ? '合成整集后可预览成片' : undefined}
                    onClick={() => { setPlaying(false); setMode('episode'); }}
                  >
                    整集成片
                  </button>
                  {mode === 'episode' && (
                    <Select
                      aria-label="成片版本"
                      value={versionId}
                      onChange={(id) => { setPlaying(false); setVersionId(id); }}
                      options={versions.map((item) => ({
                        value: item.id,
                        label: item.versionName || `版本 ${item.versionNo}`,
                      }))}
                    />
                  )}
                </>
              }
              previous={
                <button
                  type="button"
                  aria-label="上一个分镜"
                  disabled={mode === 'episode' || selectedIndex <= 0}
                  onClick={() => chooseShot(shots[selectedIndex - 1].id)}
                >
                  <LeftOutlined />
                </button>
              }
              next={
                <button
                  type="button"
                  aria-label="下一个分镜"
                  disabled={
                    mode === 'episode' ||
                    selectedIndex < 0 ||
                    selectedIndex >= shots.length - 1
                  }
                  onClick={() => chooseShot(shots[selectedIndex + 1].id)}
                >
                  <RightOutlined />
                </button>
              }
              trailingControls={
                <Button
                  aria-label="编辑分镜"
                  icon={<EditOutlined />}
                  disabled={!selected}
                  onClick={edit}
                >
                  编辑分镜
                </Button>
              }
            />
            <VideoStoryboardTimeline
              segments={timeline}
              selectedId={selectedId}
              currentTime={timelineTime}
              statuses={Object.fromEntries(shots.map((shot) => [shot.id, getShotState(shot, videoTasks, videoResults).kind]))}
              labels={Object.fromEntries(shots.map((shot) => [shot.id, shot.shotNo]))}
              covers={Object.fromEntries(shots.map((shot) => [shot.id, getShotState(shot, videoTasks, videoResults).coverSources]))}
              zoom={timelineZoom}
              onZoomChange={setTimelineZoom}
              onSelect={(id) => chooseShot(id)}
              onSeek={seekToTimelineTarget}
            />
          </>
        )}
      </main>
      <Drawer
        title="视频任务记录"
        open={recordsOpen}
        onClose={() => {
          setRecordsOpen(false);
          setRefresh((value) => value + 1);
        }}
        size="large"
        destroyOnHidden
      >
        <section className="video-compose-records">
          <h3>第{activeEpisode}集 · 整集合成记录</h3>
          <p>最近 20 条记录</p>
          {composeTasks.length ? (
            composeTasks.map((task) => (
              <div key={task.id}>
                <strong>{task.taskName || `任务 ${task.id}`}</strong>
                <span>{composeLabels[task.status] || task.status}</span>
                {task.errorMessage && <p role="alert">{task.errorMessage}</p>}
              </div>
            ))
          ) : (
            <p>暂无整集合成任务</p>
          )}
        </section>
        <ShotProductionWorkspace projectId={projectId} />
      </Drawer>
      <Modal
        title={`合成第${activeEpisode}集`}
        open={composeOpen}
        onCancel={() => setComposeOpen(false)}
        onOk={() => void startComposition()}
        okText="确认合成"
        confirmLoading={composing}
        okButtonProps={{ disabled: !canCompose }}
      >
        <p>
          将按分镜顺序合成当前集的 {shots.length} 个视频，预计总时长{' '}
          {formatVideoTime(totalDuration)}。
        </p>
        <p>
          优先使用已合成的单镜头结果，否则使用当前分镜视频。未合入视频的配音和字幕不会自动添加。
        </p>
        <p>生成新的成片版本，保留已有版本。最终以服务端素材校验结果为准。</p>
      </Modal>
    </div>
  );
}
