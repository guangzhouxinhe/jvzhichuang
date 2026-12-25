import {
  AudioOutlined,
  StarFilled,
  StarOutlined,
  VideoCameraOutlined,
} from '@ant-design/icons';
import { useEffect, useState } from 'react';
import { listCreations, type CreationPage } from './api';
import { canvasApi, type CanvasAsset } from './canvas-api';
import styles from './canvas-projects.module.css';

function Thumbnail({ asset }: { asset: CanvasAsset }) {
  const [url, setUrl] = useState('');
  useEffect(() => {
    if (asset.kind === 'AUDIO') return;
    const abort = new AbortController();
    void canvasApi<string>(
      `/assets/${asset.id}`,
      'GET',
      undefined,
      abort.signal,
    )
      .then(setUrl)
      .catch(() => setUrl(''));
    return () => abort.abort();
  }, [asset.id, asset.kind]);
  if (asset.kind === 'AUDIO') return <AudioOutlined />;
  if (!url) return <span>{asset.kind === 'IMAGE' ? '图片' : '视频'}</span>;
  return asset.kind === 'IMAGE' ? (
    <img src={url} alt="" />
  ) : (
    <video muted src={url} preload="metadata" />
  );
}

export default function CanvasLibrary({
  id,
  assets,
  insert,
  act,
}: {
  id: number;
  assets: CanvasAsset[];
  insert: (asset: CanvasAsset) => Promise<void>;
  act: (action: () => Promise<unknown>) => Promise<void>;
}) {
  const [tab, setTab] = useState('当前画布');
  const [rows, setRows] = useState(assets);
  const [page, setPage] = useState(1);
  const [history, setHistory] = useState<CreationPage>();
  const [failed, setFailed] = useState(false);
  const [retry, setRetry] = useState(0);
  const [query, setQuery] = useState('');
  const generated = tab === '生成历史';
  const limit = 12;
  useEffect(() => {
    if (!generated) return;
    const abort = new AbortController();
    setFailed(false);
    setHistory(undefined);
    const timer = setTimeout(
      () =>
        void listCreations(
          {
            scope: 'mine',
            current: page,
            pageSize: limit,
            status: 'SUCCEEDED',
            keyword: query.trim(),
          },
          abort.signal,
        )
          .then((result) => {
            if (!abort.signal.aborted) setHistory(result);
          })
          .catch(() => {
            if (!abort.signal.aborted) setFailed(true);
          }),
      200,
    );
    return () => {
      clearTimeout(timer);
      abort.abort();
    };
  }, [generated, page, query, retry]);
  const filtered = rows.filter(
    (a) =>
      (tab === '当前画布'
        ? a.canvasId === id
        : tab === '收藏'
          ? a.favorite
          : !a.outputId) &&
      a.name.toLowerCase().includes(query.trim().toLowerCase()),
  );
  const total = generated ? (history?.total ?? 0) : filtered.length;
  const pages = Math.max(1, Math.ceil(total / limit));
  const current = Math.min(page, pages);
  return (
    <>
      <div className={styles.tabs}>
        {['当前画布', '我的上传', '生成历史', '收藏'].map((label) => (
          <button
            type="button"
            key={label}
            aria-pressed={tab === label}
            onClick={() => {
              setTab(label);
              setPage(1);
              setQuery('');
            }}
          >
            {label}
          </button>
        ))}
      </div>
      <input
        type="search"
        maxLength={200}
        aria-label="搜索素材"
        placeholder={generated ? '搜索提示词' : '搜索素材名'}
        value={query}
        onChange={(e) => {
          setQuery(e.target.value);
          setPage(1);
        }}
      />
      <div className={styles.mediaGrid}>
        {generated
          ? history?.records.flatMap((r) =>
              r.outputs.map((o) => (
                <button
                  key={o.id}
                  type="button"
                  title={`加入画布：${r.prompt}`}
                  onClick={() =>
                    void act(async () => {
                      const assetId = await canvasApi<number>(
                        `/${id}/outputs/${o.id}`,
                        'POST',
                      );
                      await insert({
                        id: assetId,
                        canvasId: id,
                        kind: r.mediaType,
                        name: r.prompt.slice(0, 40) || r.modelName,
                      });
                    })
                  }
                >
                  {o.thumbnailUrl || r.mediaType === 'IMAGE' ? (
                    <img src={o.thumbnailUrl || o.previewUrl} alt="" />
                  ) : (
                    <VideoCameraOutlined />
                  )}
                  <span>{r.prompt || r.modelName}</span>
                </button>
              )),
            )
          : filtered.slice((current - 1) * limit, current * limit).map((a) => (
              <div key={a.id}>
                <button
                  type="button"
                  title={`加入画布：${a.name}`}
                  onClick={() => void act(() => insert(a))}
                >
                  <Thumbnail asset={a} />
                  <span>{a.name}</span>
                </button>
                <button
                  type="button"
                  title={a.favorite ? '取消收藏' : '收藏素材'}
                  aria-pressed={!!a.favorite}
                  onClick={() =>
                    void act(async () => {
                      await canvasApi(
                        `/assets/${a.id}/favorite?value=${!a.favorite}`,
                        'PUT',
                      );
                      setRows((old) =>
                        old.map((item) =>
                          item.id === a.id
                            ? { ...item, favorite: !a.favorite }
                            : item,
                        ),
                      );
                    })
                  }
                >
                  {a.favorite ? <StarFilled /> : <StarOutlined />}
                </button>
              </div>
            ))}
      </div>
      {generated && !history ? (
        failed ? (
          <button type="button" onClick={() => setRetry((n) => n + 1)}>
            加载失败，重试
          </button>
        ) : (
          '加载中…'
        )
      ) : (
        !total && '暂无素材'
      )}
      {pages > 1 && (
        <div className={styles.tabs}>
          <button
            type="button"
            disabled={current === 1}
            onClick={() => setPage(current - 1)}
          >
            上一页
          </button>
          {current} / {pages}
          <button
            type="button"
            disabled={current === pages}
            onClick={() => setPage(current + 1)}
          >
            下一页
          </button>
        </div>
      )}
    </>
  );
}
