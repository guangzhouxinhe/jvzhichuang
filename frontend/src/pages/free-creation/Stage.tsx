import {
  CaretRightOutlined,
  CloseOutlined,
  DownloadOutlined,
  FullscreenOutlined,
  MutedOutlined,
  PauseOutlined,
  SoundOutlined,
} from '@ant-design/icons';
import { request } from '@umijs/max';
import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { canvasCreation } from '../projects/production-workbench/toonflow-media';
import '../projects/production-workbench/toonflow-workbench.css';
import {
  canvasApi,
  uploadAsset,
  type CanvasAsset,
  type CanvasDocument,
  type AssetKind,
  type CanvasVersion,
} from './canvas-api';
import { canvasSave } from './canvas-save';
import CanvasLibrary from './CanvasLibrary';
import canvasStyles from './canvas-projects.module.css';
import { HistoryOutlined, FolderOpenOutlined } from '@ant-design/icons';
import { type CreationRecord, getCreationDownload } from './api';
import styles from './index.module.css';

export function FreeCanvas({
  storageKey,
  boardIndex: id,
  onBack,
}: {
  storageKey: string;
  boardIndex: number;
  onBack: (index: undefined) => void;
}) {
  const target = useRef<HTMLDivElement>(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  const [status, setStatus] = useState('');
  const [refresh, reload] = useState(0);
  const [versions, setVersions] = useState<CanvasVersion[]>();
  const [assets, setAssets] = useState<CanvasAsset[]>();
  const [notice, setNotice] = useState('');
  const queue = useRef<Awaited<ReturnType<typeof canvasSave>> | undefined>(
    undefined,
  );
  const insert = useRef<((asset: CanvasAsset) => Promise<void>) | undefined>(
    undefined,
  );
  const busy = useRef(0);
  useEffect(() => {
    const node = target.current;
    if (!node) return;
    const abort = new AbortController();
    let editor: { unmount: () => void } | undefined;
    const entry = '/toonflow-editors/editor.js?view=cloud-250';
    setLoading(true);
    setError('');
    setAssets(undefined);
    setVersions(undefined);
    const signal = abort.signal;
    void Promise.all([
      import(/* webpackIgnore: true */ entry),
      canvasApi<CanvasDocument>(`/${id}`, 'GET', undefined, signal),
    ])
      .then(async ([module, board]) => {
        if (abort.signal.aborted) return;
        const state = await canvasSave(
          id,
          storageKey,
          board.revision,
          signal,
          setStatus,
        );
        if (signal.aborted) return;
        queue.current = state;
        const layout = state.draft() ?? board.data;
        for (const node of layout.drafts ?? []) {
          const runs = board.runs
            .filter((run) => run.nodeId === node.id)
            .map((run) => run.creationId);
          if (runs.length)
            node.data.runs = [
              ...new Set([...runs, ...(node.data.runs ?? [])]),
            ].slice(0, 20);
        }
        const urls: Record<number, string> = {};
        const loadUrl = async (assetId: number) => {
          urls[assetId] = await canvasApi<string>(
            `/assets/${assetId}`,
            'GET',
            undefined,
            signal,
          );
        };
        const creation = canvasCreation(signal);
        const mount = await module.mountEditor(node, 'canvas', {
          episode: {
            id: `${storageKey}:${id}`,
            canvasId: id,
            projectName: board.name,
            shots: [],
          },
          chain: false,
          layout,
          cloudUrls: {},
          ...creation,
          submitCreation: async (
            data: Parameters<typeof creation.submitCreation>[0],
          ) => {
            if (busy.current || !(await state.flush()))
              throw new Error('请先完成上传和画布保存');
            return creation.submitCreation(data);
          },
          onBack: async () => {
            if (busy.current) return setNotice('请等待上传完成');
            if ((await state.flush()) && !signal.aborted) onBack(undefined);
          },
          onLayout: state.change,
          uploadAssets: async (
            file: File,
            kind: AssetKind,
            progress: (percent: number) => void,
          ) => {
            busy.current++;
            try {
              const assetId = await uploadAsset(
                id,
                file,
                kind,
                progress,
                signal,
              );
              await loadUrl(assetId).catch(() => {
                if (!signal.aborted) {
                  urls[assetId] = '';
                  setNotice('素材已保存，预览加载失败');
                }
              });
              mount.update({ cloudUrls: { ...urls } });
              return {
                name: file.name,
                reference: { id: assetId, kind, resourceType: 'FREE_CANVAS' },
              };
            } finally {
              busy.current--;
            }
          },
        });
        if (abort.signal.aborted) mount.unmount();
        else {
          editor = mount;
          insert.current = async (asset) => {
            await loadUrl(asset.id);
            if (!signal.aborted)
              mount.update({
                cloudUrls: { ...urls },
                addedMedia: {
                  name: asset.name,
                  reference: {
                    id: asset.id,
                    kind: asset.kind,
                    resourceType: 'FREE_CANVAS',
                  },
                },
              });
          };
          const refreshUrls = async () => {
            const results = await Promise.allSettled(
              [
                ...new Set([
                  ...(layout.assets ?? []).map((a) => a.data.reference.id),
                  ...Object.keys(urls).map(Number),
                ]),
              ].map(loadUrl),
            );
            if (!signal.aborted) mount.update({ cloudUrls: { ...urls } });
            if (!signal.aborted && results.some((r) => r.status === 'rejected'))
              setNotice('部分素材加载失败');
          };
          const renew = () =>
            void refreshUrls().catch(() => {
              if (!signal.aborted) setNotice('素材加载失败，稍后重试');
            });
          renew();
          const timer = setInterval(renew, 15 * 60 * 1000);
          signal.addEventListener('abort', () => clearInterval(timer), {
            once: true,
          });
          setLoading(false);
        }
      })
      .catch(() => {
        if (!abort.signal.aborted) setError('画布加载失败，请重新打开');
      });
    return () => {
      abort.abort();
      queue.current = undefined;
      insert.current = undefined;
      editor?.unmount();
    };
  }, [id, storageKey, onBack, refresh]);
  const act = async (action: () => Promise<unknown>) => {
    setNotice('');
    try {
      await action();
    } catch {
      setNotice('操作失败，请重试');
    }
  };
  const showVersions = async () => {
    if (!(await queue.current?.flush())) return;
    setAssets(undefined);
    setVersions(await canvasApi<CanvasVersion[]>(`/${id}/versions`));
  };
  return createPortal(
    <div
      className="toonflow-workbench dark"
      role="dialog"
      aria-modal="true"
      aria-label="自由画布"
    >
      <link
        rel="stylesheet"
        href="/toonflow-editors/editor.css?view=cloud-250"
      />
      <div className="toonflow-workbench-mount" ref={target} />
      {!loading && (
        <div className={canvasStyles.cloud}>
          <span role="status">{status}</span>
          {status.includes('失败') && (
            <button type="button" onClick={() => void queue.current?.flush()}>
              重试
            </button>
          )}
          {status === '版本冲突' && (
            <>
              <button
                type="button"
                onClick={() =>
                  void act(async () => {
                    const state = queue.current;
                    const draft = state?.draft();
                    if (!state || !draft) return;
                    await canvasApi(`/${id}/copy`, 'POST', draft);
                    if (!(await state.discard(draft))) {
                      setNotice('副本已保存，后续修改仍在当前窗口');
                      return;
                    }
                    onBack(undefined);
                  })
                }
              >
                保留副本
              </button>
              <button
                type="button"
                onClick={() =>
                  void act(async () => {
                    if (!window.confirm('放弃本窗口的未保存修改？')) return;
                    const state = queue.current;
                    if (!state || !(await state.discard(state.draft()))) return;
                    reload((n) => n + 1);
                  })
                }
              >
                重新加载
              </button>
            </>
          )}
          <button
            type="button"
            title="素材库"
            aria-label="素材库"
            onClick={() =>
              void act(async () => {
                setVersions(undefined);
                setAssets(
                  assets
                    ? undefined
                    : await canvasApi<CanvasAsset[]>('/assets'),
                );
              })
            }
          >
            <FolderOpenOutlined />
          </button>
          <button
            type="button"
            title="历史版本"
            aria-label="历史版本"
            onClick={() =>
              versions ? setVersions(undefined) : void act(showVersions)
            }
          >
            <HistoryOutlined />
          </button>
          {notice && (
            <button type="button" onClick={() => setNotice('')}>
              {notice} ×
            </button>
          )}
        </div>
      )}
      {(versions || assets) && (
        <aside className={canvasStyles.drawer}>
          <div className={canvasStyles.tabs}>
            <strong>{versions ? '历史版本' : '素材库'}</strong>
            <button
              type="button"
              aria-label="关闭面板"
              onClick={() => {
                setAssets(undefined);
                setVersions(undefined);
              }}
            >
              <CloseOutlined />
            </button>
          </div>
          {versions && (
            <button
              type="button"
              onClick={() =>
                void act(async () => {
                  const name = window.prompt('保存版本名称')?.trim();
                  if (name && (await queue.current?.flush())) {
                    await canvasApi(`/${id}/versions`, 'POST', { name });
                    await showVersions();
                  }
                })
              }
            >
              保存当前版本
            </button>
          )}
          {versions?.map((v) => (
            <button
              type="button"
              key={v.id}
              onClick={() =>
                void act(async () => {
                  const state = queue.current;
                  if (
                    !state ||
                    busy.current ||
                    !window.confirm('恢复此版本？当前内容会自动备份。') ||
                    !(await state.flush())
                  )
                    return;
                  await canvasApi(
                    `/${id}/versions/${v.id}/restore?revision=${state.revision()}`,
                    'POST',
                  );
                  reload((n) => n + 1);
                })
              }
            >
              {v.name || '自动保存'} · {new Date(v.createdAt).toLocaleString()}
            </button>
          ))}
          {assets && (
            <CanvasLibrary
              id={id}
              assets={assets}
              act={act}
              insert={async (a) => {
                await insert.current?.(a);
                setAssets(undefined);
              }}
            />
          )}
        </aside>
      )}
      {loading && (
        <div
          className="toonflow-workbench-status"
          role={error ? 'alert' : 'status'}
        >
          {error || '正在加载…'}{' '}
          <button type="button" onClick={() => onBack(undefined)}>
            返回
          </button>
        </div>
      )}
    </div>,
    document.body,
  );
}

export default function Stage({
  result,
  onClear,
  onHistory,
  onReuse,
}: {
  result?: CreationRecord;
  onClear: () => void;
  onHistory: () => void;
  onReuse: (record: CreationRecord) => Promise<void>;
}) {
  const [clip, setClip] = useState('');
  const [muted, setMuted] = useState(true);
  const [playing, setPlaying] = useState(false);
  const [selected, select] = useState(0);
  const [message, setMessage] = useState('');
  const video = useRef<HTMLVideoElement>(null);
  useEffect(() => {
    select(0);
    setMessage('');
    setMuted(true);
    if (result) return;
    if (
      process.env.NODE_ENV === 'development' &&
      ['localhost', '127.0.0.1'].includes(location.hostname)
    ) {
      setClip('http://127.0.0.1:18476/showcase.mp4');
      return;
    }
    const abort = new AbortController();
    void request<{ data?: string }>('/api/free-creations/showcase', {
      signal: abort.signal,
      skipErrorHandler: true,
    })
      .then((response) => {
        if (!abort.signal.aborted && typeof response.data === 'string')
          setClip(response.data);
      })
      .catch(() => undefined);
    return () => abort.abort();
  }, [result?.id]);
  const output = result?.outputs[selected] ?? result?.outputs[0];
  const src = result ? output?.previewUrl : clip;
  const toggle = () => {
    const player = video.current;
    if (player?.paused)
      void player.play().catch(() => setMessage('视频暂时无法播放'));
    else player?.pause();
  };
  const action = async (task: Promise<unknown>, success = '') => {
    try {
      await task;
      setMessage(success);
    } catch (error) {
      setMessage(error instanceof Error ? error.message : '操作失败');
    }
  };
  return (
    <section className={styles.stage} data-showcase={!result}>
      {!result && <img src="/free-showcase.webp" alt="" />}
      {result?.mediaType === 'IMAGE' && output ? (
        <img
          alt="创作结果"
          src={src || output.thumbnailUrl}
          onDoubleClick={(e) => void e.currentTarget.requestFullscreen()}
        />
      ) : (
        src && (
          <video
            ref={video}
            key={src}
            src={src}
            muted={muted}
            loop
            autoPlay
            playsInline
            onPlay={() => setPlaying(true)}
            onPause={() => setPlaying(false)}
            onDoubleClick={toggle}
            onError={() => (result ? setMessage('视频加载失败') : setClip(''))}
          />
        )
      )}
      {result && !output && (
        <button className={styles.progress} type="button" onClick={onHistory}>
          {result.errorMessage ||
            {
              QUEUED: '排队中',
              RUNNING: '生成中',
              FAILED: '生成失败',
              CANCELED: '已取消',
              SUCCEEDED: '查看结果',
            }[result.status]}{' '}
          · 查看历史
        </button>
      )}
      <div className={styles.actions}>
        {message}
        {src && result?.mediaType !== 'IMAGE' && (
          <>
            <button
              type="button"
              title={playing ? '暂停' : '播放'}
              onClick={toggle}
            >
              {playing ? <PauseOutlined /> : <CaretRightOutlined />}
            </button>
            <button
              type="button"
              title={muted ? '开启声音' : '静音'}
              onClick={() => setMuted(!muted)}
            >
              {muted ? <MutedOutlined /> : <SoundOutlined />}
            </button>
            <button
              type="button"
              title="全屏"
              onClick={() => void video.current?.requestFullscreen()}
            >
              <FullscreenOutlined />
            </button>
          </>
        )}
        {result && (
          <>
            {result.outputs.length > 1 &&
              result.outputs.map((item, i) => (
                <button
                  type="button"
                  key={item.id}
                  aria-pressed={selected === i}
                  onClick={() => select(i)}
                >
                  <img
                    alt={`结果 ${i + 1}`}
                    src={item.thumbnailUrl || item.previewUrl}
                  />
                </button>
              ))}
            {output && (
              <>
                <button
                  type="button"
                  onClick={() => void action(onReuse(result))}
                >
                  复用
                </button>
                <button
                  type="button"
                  title="下载"
                  onClick={() =>
                    void action(
                      getCreationDownload(result.id, output.id),
                      '已加入下载任务',
                    )
                  }
                >
                  <DownloadOutlined />
                </button>
              </>
            )}
            <button type="button" title="返回展示" onClick={onClear}>
              <CloseOutlined />
            </button>
          </>
        )}
      </div>
    </section>
  );
}
