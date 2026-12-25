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
import { type CreationRecord, getCreationDownload } from './api';
import styles from './index.module.css';

export function FreeCanvas({
  storageKey,
  boardIndex,
}: {
  storageKey: string;
  boardIndex?: number;
}) {
  const target = useRef<HTMLDivElement>(null);
  const [error, setError] = useState(false);
  useEffect(() => {
    const node = target.current;
    if (!node) return;
    let active = true;
    let editor: { unmount: () => void } | undefined;
    if (boardIndex !== undefined) {
      localStorage.setItem(`${storageKey}-index`, String(boardIndex));
    }
    const entry = '/toonflow-editors/editor.js?view=free1';
    void import(/* webpackIgnore: true */ entry)
      .then(async (module) => {
        if (!active) return;
        const mount = await module.mountEditor(node, 'free', { storageKey });
        if (active) editor = mount;
        else mount.unmount();
      })
      .catch(() => {
        if (active) setError(true);
      });
    return () => {
      active = false;
      editor?.unmount();
    };
  }, [boardIndex, storageKey]);
  return (
    <div className={styles.freeCanvas} ref={target}>
      <link rel="stylesheet" href="/toonflow-editors/editor.css?view=free1" />
      {error && <p role="alert">画布加载失败，请重新打开</p>}
    </div>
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
