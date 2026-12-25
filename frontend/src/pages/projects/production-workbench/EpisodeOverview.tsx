import {
  BarsOutlined,
  DownloadOutlined,
  EditOutlined,
  EllipsisOutlined,
  FileTextOutlined,
  HistoryOutlined,
  LineChartOutlined,
  LoadingOutlined,
  PlayCircleOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons';
import { history, useOutletContext } from '@umijs/max';
import { App, Dropdown, Modal } from 'antd';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { getCurrentTenantId } from '@/services/account-team/auth';
import type { Project } from '@/services/account-team/types';
import { formatPoints } from '@/utils/points';
import styles from './EpisodeOverview.module.css';
import StableImage from './StableImage';
import StoryboardSetup from './StoryboardSetup';
import {
  breakdownStoryboards,
  createStoryboardBatch,
  downloadEpisodeStoryboardVideos,
  downloadEpisodeVideoVersion,
  type EpisodeCard,
  type EpisodeSummary,
  queryEpisodeOverview,
} from './service';

function parseLabel(status?: string) {
  if (!status) return '待解析';
  if (status === 'SUCCEEDED') return '解析完成';
  if (['FAILED', 'TIMED_OUT', 'CANCELED'].includes(status)) return '解析失败';
  return '解析中';
}

export default function EpisodeOverview({ projectId }: { projectId: number }) {
  const { project } = useOutletContext<{ project?: Project }>();
  const { message } = App.useApp();
  const tenant = getCurrentTenantId() || 0;
  const canEdit = project?.capabilities?.canEdit === true;
  const path = `/projects/${projectId}/production-workbench`;
  const scrollKey = `episodes:${tenant}:${projectId}`;
  const panel = useRef<HTMLDivElement>(null);
  const [data, setData] = useState<EpisodeSummary>();
  const [error, setError] = useState(false);
  const [revision, setRevision] = useState(0);
  const [setup, setSetup] = useState<'batch' | number>();
  const [records, setRecords] = useState(false);
  const [points, setPoints] = useState<EpisodeCard>();
  const [downloading, setDownloading] = useState<number>();
  const reload = () => setRevision((v) => v + 1);
  useEffect(() => {
    let active = true;
    let timer: ReturnType<typeof setTimeout>;
    const load = async () => {
      try {
        const response = await queryEpisodeOverview(projectId);
        if (!active) return;
        setData(response.data);
        setError(false);
        const running = response.data.history.some(
          (item) => parseLabel(item.status) === '解析中',
        );
        timer = setTimeout(load, running ? 5000 : 60000);
      } catch {
        if (active) setError(true);
      }
    };
    void load();
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [projectId, revision]);
  const loaded = !!data;
  useLayoutEffect(() => {
    if (!loaded || !panel.current) return;
    const el = panel.current;
    el.scrollTop = Number(sessionStorage.getItem(scrollKey)) || 0;
    return () => sessionStorage.setItem(scrollKey, String(el.scrollTop));
  }, [loaded, scrollKey]);
  const latest = new Map<number, string>();
  for (const item of data?.history || []) {
    if (!latest.has(item.episodeNo))
      latest.set(item.episodeNo, parseLabel(item.status));
  }
  const download = async (item: EpisodeCard) => {
    setDownloading(item.episodeNo);
    try {
      if (item.versionId)
        await downloadEpisodeVideoVersion(projectId, item.versionId);
      else await downloadEpisodeStoryboardVideos(projectId, item.episodeNo);
    } catch {
      message.error('下载失败，请重试');
    } finally {
      setDownloading(undefined);
    }
  };
  return (
    <div ref={panel} className={styles.overview}>
      <div className={styles.toolbar}>
        <h2>剧集 {data?.episodes.length ?? ''}</h2>
        <button
          type="button"
          disabled={!canEdit || !data?.episodes.some((e) => e.episodeId)}
          title="批量解析分镜"
          onClick={() => setSetup('batch')}
        >
          <BarsOutlined />
          批量
        </button>
        <button
          type="button"
          title="解析记录"
          aria-label="解析记录"
          onClick={() => setRecords(true)}
        >
          <HistoryOutlined />
        </button>
      </div>
      {error ? (
        <button type="button" onClick={reload}>
          加载失败，重新加载
        </button>
      ) : !data ? (
        <LoadingOutlined />
      ) : (
        !data.episodes.length && '暂无剧集'
      )}
      <div className={styles.grid}>
        {data?.episodes.map((item) => {
          const { episodeNo: no, total, ready, versionId } = item;
          const title = item.title || `第${no}集`;
          const edit = () => history.push(`${path}/storyboard?episodeNo=${no}`);
          const parse = () => setSetup(no);
          const status = latest.get(no);
          const busy = status === '解析中';
          const failed = status === '解析失败';
          const disabled = !canEdit || busy || !item.episodeId;
          const state =
            busy || failed
              ? status
              : !total
                ? '待解析'
                : ready === total
                  ? '已完成'
                  : ready
                    ? '制作中'
                    : '待制作';
          const placeholder = <FileTextOutlined />;
          return (
            <article className={styles.card} key={no}>
              <button
                type="button"
                className={styles.body}
                onClick={edit}
                aria-label={`第${no}集 ${title}`}
                title={title}
              >
                <span className={styles.cover}>
                  {item.cover ? (
                    <StableImage
                      src={item.cover}
                      alt=""
                      fallback={placeholder}
                      style={{ width: '100%' }}
                      imageStyle={{ objectFit: 'cover' }}
                    />
                  ) : (
                    placeholder
                  )}
                </span>
                <span className={styles.heading}>
                  <span className={styles.number}>{no}</span>
                  <span className={styles.title}>{title}</span>
                  {!!total && (
                    <span className={styles.badge} data-state={state}>
                      {state}
                    </span>
                  )}
                </span>
                <span className={styles.detail}>
                  {total
                    ? `${total} 分镜 · ${total === ready ? '全部完成' : `${total - ready} 待制作`}`
                    : state}
                </span>
              </button>
              <div className={styles.actions}>
                {!total && !versionId ? (
                  <button type="button" disabled={disabled} onClick={parse}>
                    {busy ? <LoadingOutlined /> : <ThunderboltOutlined />}
                    {busy ? '解析中' : failed ? '重新解析' : '解析分镜'}
                  </button>
                ) : (
                  <>
                    <button
                      type="button"
                      className={styles.edit}
                      aria-label={`编辑第${no}集`}
                      onClick={edit}
                    >
                      <EditOutlined />
                      编辑
                    </button>
                    <button
                      type="button"
                      disabled={!ready && !versionId}
                      aria-label={`播放第${no}集`}
                      title="播放"
                      onClick={() =>
                        history.push(`${path}/video?episodeNo=${no}&play=1`)
                      }
                    >
                      <PlayCircleOutlined />
                    </button>
                    <button
                      type="button"
                      disabled={!!downloading || (!versionId && !item.selected)}
                      aria-label={`下载第${no}集`}
                      title={
                        versionId ? '下载合并视频' : '下载已选用的分镜视频'
                      }
                      onClick={() => void download(item)}
                    >
                      {downloading === no ? (
                        <LoadingOutlined />
                      ) : (
                        <DownloadOutlined />
                      )}
                    </button>
                    <Dropdown
                      trigger={['click']}
                      placement="bottomRight"
                      menu={{
                        items: [
                          {
                            key: 'parse',
                            label: '重新解析',
                            icon: <ThunderboltOutlined />,
                            disabled,
                            onClick: parse,
                          },
                          {
                            key: 'points',
                            label: '积分消耗数据',
                            icon: <LineChartOutlined />,
                            onClick: () => setPoints(item),
                          },
                        ],
                      }}
                    >
                      <button
                        type="button"
                        aria-label={`更多第${no}集`}
                        title="更多"
                      >
                        <EllipsisOutlined />
                      </button>
                    </Dropdown>
                  </>
                )}
              </div>
            </article>
          );
        })}
      </div>
      {setup !== undefined && (
        <StoryboardSetup
          project={projectId}
          tenant={tenant}
          mode={setup === 'batch' ? 'batch' : 'single'}
          episodeNo={setup === 'batch' ? 0 : setup}
          close={() => setSetup(undefined)}
          saved={() => {}}
          submit={async (episodeIds, options, overwritePrompts) => {
            if (setup === 'batch') {
              const result = await createStoryboardBatch(projectId, {
                episodeIds,
                options,
              });
              message.success(`已提交 ${result.data.items.length} 集`);
            } else {
              await breakdownStoryboards(projectId, {
                episodeId: episodeIds[0],
                options,
                overwritePrompts,
              });
              message.success(`第${setup}集已提交解析`);
            }
            reload();
          }}
        />
      )}
      <Modal
        open={records}
        title="解析记录"
        footer={null}
        onCancel={() => setRecords(false)}
      >
        <div className={styles.records}>
          {data?.history.length
            ? data.history.map((row) => (
                <div key={`${row.episodeNo}:${row.createdAt}`}>
                  <span>第{row.episodeNo}集</span>
                  <span>{row.createdAt.replace('T', ' ').slice(0, 19)}</span>
                  <span>{parseLabel(row.status)}</span>
                </div>
              ))
            : '暂无解析记录'}
        </div>
      </Modal>
      {points && (
        <Modal
          open
          title={`第${points.episodeNo}集 · 积分消耗数据`}
          footer={null}
          onCancel={() => setPoints(undefined)}
        >
          <div className={styles.records}>
            <div>
              分镜解析<span>{formatPoints(points.parsePoints)}</span>
            </div>
            <div>
              分镜生图<span>{formatPoints(points.imagePoints)}</span>
            </div>
            <div>
              分镜视频<span>{formatPoints(points.videoPoints)}</span>
            </div>
            <div>
              已结算合计
              <strong>
                {formatPoints(
                  points.parsePoints + points.imagePoints + points.videoPoints,
                )}
              </strong>
            </div>
          </div>
        </Modal>
      )}
    </div>
  );
}
