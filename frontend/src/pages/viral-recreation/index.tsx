import {
  ArrowLeftOutlined,
  ArrowRightOutlined,
  CloudUploadOutlined,
  ControlOutlined,
  LinkOutlined,
  PlayCircleOutlined,
  ReloadOutlined,
  SearchOutlined,
} from '@ant-design/icons';
import { Link, useAccess } from '@umijs/max';
import { useEffect, useMemo, useRef, useState } from 'react';
import { queryProjects } from '@/services/account-team/project';
import {
  type ProductRecord,
  queryProductLibrary,
} from '../product-library/service';
import {
  type ProjectModelOption,
  personalAi,
} from '../projects/production-workbench/ai-config/service';
import {
  PromptAssistantProvider,
  usePromptAssistant,
} from '../projects/production-workbench/PromptAssistant';
import {
  type AiImageTask,
  createAiImageTask,
  queryAiImageTasks,
} from '../projects/production-workbench/service';
import { attachTide } from '../short-drama-creation/tide';
import { queryVideoUnderstandingModels } from '../video-script-decomposition/service';
import s from './index.module.css';
import { identify, platforms } from './platforms';
import { createStore } from './selection';
import { api, type Shot, type Task, upload } from './service';

const names = {
  analysisModelId: '拆镜',
  textModelId: '文本',
  imageModelId: '图片',
  videoModelId: '视频',
};
type Key = keyof typeof names;
const keys = Object.keys(names) as Key[];
const busy = (status?: string) =>
  !!status &&
  [
    'PENDING_ANALYSIS',
    'ANALYZING',
    'PENDING',
    'RUNNING',
    'SUBMITTING',
    'GENERATING',
    'SETTLING',
  ].includes(status);
const label = (task: Task) =>
  task.downloadUrl
    ? '已导出'
    : task.episodeNo
      ? '制作中'
      : task.status === 'FAILED'
        ? '拆镜失败'
        : busy(task.status)
          ? '拆镜中'
          : '待确认';
const time = (ms: number) => `${(ms / 1000).toFixed(1)}s`;
function Tide() {
  const ref = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    if (!ref.current) return;
    const tide = attachTide(ref.current);
    tide?.play(!matchMedia('(prefers-reduced-motion: reduce)').matches);
    return () => tide?.dispose();
  }, []);
  return (
    <div className={s.tide}>
      <canvas ref={ref} />
    </div>
  );
}
export default function Recreation() {
  const [projects, setProjects] = useState<ProjectModelOption[]>([]);
  const [project, setProject] = useState(0);
  const [error, setError] = useState('');
  useEffect(() => {
    let alive = true;
    queryProjects({ pageSize: 100 })
      .then(({ data }) => {
        if (!alive) return;
        const rows = data.data.filter((p) => p.status !== 'ARCHIVED');
        setProjects(rows.map(({ id, name }) => ({ id, name })));
        setProject(rows[0]?.id || 0);
        if (!rows.length) setError('暂无可用项目');
      })
      .catch(() => setError('项目加载失败'));
    return () => {
      alive = false;
    };
  }, []);
  return (
    <main className={s.page}>
      {project ? (
        <PromptAssistantProvider key={project} projectId={project}>
          <Studio
            key={project}
            project={project}
            projects={projects}
            change={setProject}
          />
        </PromptAssistantProvider>
      ) : (
        <p>{error || '正在加载项目…'}</p>
      )}
    </main>
  );
}
function Studio({
  project,
  projects,
  change,
}: {
  project: number;
  projects: ProjectModelOption[];
  change: (id: number) => void;
}) {
  const access = useAccess();
  const optimize = usePromptAssistant();
  const [promptOverrides, setOverrides] = useState<Record<number, string>>({});
  const [preview, setPreview] = useState<AiImageTask>();
  const [options, setOptions] = useState<
    Partial<Record<Key, ProjectModelOption[]>>
  >({});
  const [models, setModels] = useState<Partial<Record<Key, number>>>({});
  const [show, setShow] = useState(false);
  const [list, setList] = useState<Task[]>([]);
  const [products, setProducts] = useState<ProductRecord[]>([]);
  const [task, setTask] = useState<Task>();
  const [no, setNo] = useState(1);
  const [draft, setDraft] = useState<Shot>();
  const [seconds, setSeconds] = useState(5);
  const [file, setFile] = useState<File>();
  const [link, setLink] = useState('');
  const [platform, setPlatform] = useState('自动识别');
  const [query, setQuery] = useState('');
  const [waiting, setWaiting] = useState('');
  const [error, setError] = useState('');
  const input = useRef<HTMLInputElement>(null);
  const sample = useRef<HTMLDialogElement>(null);
  const source = useRef<HTMLVideoElement>(null);
  const requestId = useRef('');
  const id = task?.id;
  const polling =
    task &&
    (busy(task.status) ||
      busy(task.exportStatus) ||
      task.shots.some((x) => busy(x.videoStatus)));
  const store = useMemo(() => createStore(task?.shots || []), [task?.shots]);
  const shot = store.selectItem(no)?.item;
  const selected = draft || shot;
  const board = selected?.storyboardId;
  const currentPrompt =
    (board && promptOverrides[board]) || selected?.prompt || '';
  const previewPending =
    preview?.targetId === board &&
    (busy(preview?.status) || preview?.status === 'RENDERING');
  useEffect(() => {
    if (!board) return;
    let active = true;
    let timer: ReturnType<typeof setTimeout>;
    const load = () =>
      queryAiImageTasks(project, {
        targetType: 'STORYBOARD',
        targetId: board,
        taskType: 'STORYBOARD_FIRST_FRAME',
        pageSize: 1,
      })
        .then((r) => {
          if (!active) return;
          const next = r.data.data[0];
          setPreview(next);
          if (busy(next?.status) || next?.status === 'RENDERING')
            timer = setTimeout(load, 3500);
        })
        .catch(() => {
          if (active) setError('预览图加载失败');
        });
    if (!waiting) void load();
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [board, project, waiting]);
  const product = products.find((p) => p.id === selected?.productId);
  const sku = product?.skus.find((x) => x.id === selected?.skuId);
  const report = (e: unknown) =>
    setError(e instanceof Error ? e.message : '操作失败，请重试');
  useEffect(() => {
    let alive = true;
    Promise.all([personalAi(project), queryVideoUnderstandingModels()])
      .then(([{ data }, analysis]) => {
        if (!alive) return;
        const { textModels, imageModels, videoModels } = data.models;
        setOptions({
          analysisModelId: analysis.data,
          textModelId: textModels,
          imageModelId: imageModels,
          videoModelId: videoModels,
        });
        setModels({
          analysisModelId: (
            analysis.data.find((x) => x.isDefault) || analysis.data[0]
          )?.id,
          textModelId: data.effective.textModelId || textModels[0]?.id,
          imageModelId: data.effective.imageModelId || imageModels[0]?.id,
          videoModelId: data.effective.videoModelId || videoModels[0]?.id,
        });
      })
      .catch(report);
    return () => {
      alive = false;
    };
  }, [project]);
  useEffect(() => {
    let alive = true;
    if (!id)
      api<Task[]>(project)
        .then((rows) => {
          if (alive) setList(rows);
        })
        .catch(report);
    if (id && access.canViewAssetLibrary)
      queryProductLibrary()
        .then((r) => {
          if (alive) setProducts(r.data);
        })
        .catch(report);
    return () => {
      alive = false;
    };
  }, [id, project, access.canViewAssetLibrary]);
  useEffect(() => {
    if (!id || !polling || waiting) return;
    let alive = true;
    const timer = setTimeout(
      () =>
        api<Task>(project, `/${id}`)
          .then((next) => {
            if (alive) setTask(next);
          })
          .catch(report),
      3500,
    );
    return () => {
      alive = false;
      clearTimeout(timer);
    };
  }, [task, project, id, polling, waiting]);
  const run = async (fn: () => Promise<void>) => {
    if (waiting) return;
    setWaiting('处理中…');
    setError('');
    try {
      await fn();
    } catch (e) {
      report(e);
    } finally {
      setWaiting('');
    }
  };
  const open = async (taskId: number) => {
    const next = await api<Task>(project, `/${taskId}`);
    setTask(next);
    setModels((old) => ({
      ...old,
      videoModelId: next.videoModelId,
      imageModelId: next.imageModelId,
      textModelId: next.textModelId,
    }));
    setDraft(undefined);
    if (taskId !== id) setNo(1);
  };
  const act = (path: string, data: object, method = 'POST') =>
    run(async () => {
      if (!task) return;
      await api(
        project,
        `/${task.id}/${path}`,
        { ...data, version: task.version },
        method,
      );
      await open(task.id);
    });
  const choose = (f?: File) => {
    setFile(f);
    setError('');
    setLink('');
    requestId.current = crypto.randomUUID();
  };
  const start = () =>
    run(async () => {
      if (!file) throw new Error('请上传本地原片');
      if (keys.some((k) => !models[k])) throw new Error('请先选择可用模型');
      const video = await upload(file, project, (n) =>
        setWaiting(`上传 ${n}%`),
      );
      setWaiting('等待确认…');
      const newId = await api<number>(project, '', {
        ...models,
        video,
        requestId: requestId.current,
        name: file.name.slice(0, 200),
      });
      await open(newId);
      setFile(undefined);
    });
  const model = (key: Key) => (
    <label key={key}>
      {names[key]}
      <select
        disabled={!!waiting}
        value={models[key] || ''}
        onChange={(e) =>
          setModels({ ...models, [key]: Number(e.target.value) })
        }
      >
        {!options[key]?.length && <option value="">暂无模型</option>}
        {options[key]?.map((x) => (
          <option key={x.id} value={x.id}>
            {x.name}
          </option>
        ))}
      </select>
    </label>
  );
  const detected = identify(link);
  const warn =
    link &&
    (!detected
      ? '请输入一条支持的分享链接'
      : platform !== '自动识别' && platform !== detected
        ? '平台和链接不匹配'
        : `已识别${detected}，自动取片尚未开放，请上传本地原片`);
  const discard = () => !draft || window.confirm('放弃当前镜头未保存的修改？');
  if (!task)
    return (
      <>
        <section className={s.hero}>
          <Tide />
          <div className={s.inner}>
            <div className={s.compose}>
              <h1>
                爆款视频<span>复刻</span>
              </h1>
              <div className={s.steps}>
                导入视频 <ArrowRightOutlined /> AI 拆镜 <ArrowRightOutlined />{' '}
                替换素材 <ArrowRightOutlined /> 生成视频
              </div>
              <div className={s.box}>
                <div className={s.row}>
                  <select
                    aria-label="平台"
                    value={platform}
                    onChange={(e) => setPlatform(e.target.value)}
                  >
                    {['自动识别', ...Object.keys(platforms)].map((p) => (
                      <option key={p}>{p}</option>
                    ))}
                  </select>
                  <LinkOutlined />
                  <input
                    aria-label="分享链接"
                    placeholder="粘贴分享链接或分享文案"
                    value={link}
                    disabled={!!waiting}
                    onChange={(e) => {
                      setLink(e.target.value);
                      setFile(undefined);
                      setError('');
                    }}
                  />
                </div>
                <div className={s.row}>
                  <input
                    type="file"
                    hidden
                    ref={input}
                    accept="video/mp4,video/quicktime,video/x-msvideo"
                    onChange={(e) => {
                      if (e.target.files?.[0]) choose(e.target.files[0]);
                      e.target.value = '';
                    }}
                  />
                  <button
                    type="button"
                    disabled={!!waiting}
                    onClick={() => input.current?.click()}
                  >
                    <CloudUploadOutlined />
                    本地上传
                  </button>
                  <button
                    type="button"
                    onClick={() => setShow(!show)}
                    aria-expanded={show}
                  >
                    <ControlOutlined />
                    模型选用
                  </button>
                  <button
                    type="button"
                    className={s.primary}
                    disabled={!!waiting || !!warn || !models.analysisModelId}
                    onClick={start}
                  >
                    {waiting || '开始复刻'}
                    <ArrowRightOutlined />
                  </button>
                </div>
                {file && <div className={s.file}>{file.name}</div>}
                {show && <div className={s.models}>{keys.map(model)}</div>}
              </div>
              <div className={s.row}>
                <select
                  disabled={!!waiting}
                  aria-label="目标项目"
                  value={project}
                  onChange={(e) => change(Number(e.target.value))}
                >
                  {projects.map((p) => (
                    <option key={p.id} value={p.id}>
                      {p.name}
                    </option>
                  ))}
                </select>
                {access.canViewAssetLibrary && (
                  <Link to="/product-library">产品库</Link>
                )}
              </div>
              {(error || warn) && <p role="alert">{error || warn}</p>}
              {options.analysisModelId?.length === 0 && (
                <p role="alert">暂无可用的视频理解模型，请联系管理员配置。</p>
              )}
            </div>
            <button
              type="button"
              className={s.duo}
              aria-label="查看样片对比"
              onClick={() => sample.current?.showModal()}
            >
              <span>
                <img src="/s0.webp" alt="原片耳机" />
                参考原片
              </span>
              <span>
                <img src="/v0.webp" alt="复刻耳机" />
                复刻效果
              </span>
              <i>
                <ArrowRightOutlined />
              </i>
            </button>
            <dialog ref={sample}>
              <div className={s.row}>
                <h2>样片对比</h2>
                <button type="button" onClick={() => sample.current?.close()}>
                  关闭
                </button>
              </div>
              <img src="/s0.webp" alt="参考原片" />
              <img src="/v0.webp" alt="复刻效果" />
            </dialog>
          </div>
        </section>
        <section className={s.history}>
          <div className={s.row}>
            <h2>
              我的复刻 <small>{list.length}</small>
            </h2>
            <SearchOutlined />
            <input
              type="search"
              placeholder="搜索复刻名称"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
            />
            <button
              type="button"
              title="刷新"
              onClick={() =>
                run(async () => setList(await api<Task[]>(project)))
              }
            >
              <ReloadOutlined />
            </button>
          </div>
          {list
            .filter((x) => x.name.includes(query))
            .map((x) => (
              <button
                type="button"
                key={x.id}
                disabled={!!waiting}
                className={s.item}
                onClick={() => run(() => open(x.id))}
              >
                <PlayCircleOutlined />
                <strong>{x.name}</strong>
                {x.durationSeconds}s <span>{label(x)}</span>
                {x.createdAt?.slice(0, 10)} <ArrowRightOutlined />
              </button>
            ))}
          {!list.length && <p>当前项目暂无复刻</p>}
        </section>
      </>
    );
  return (
    <section className={s.studio}>
      <header className={s.row}>
        <button
          type="button"
          disabled={!!waiting}
          onClick={() => {
            if (discard()) {
              setTask(undefined);
              setDraft(undefined);
              setError('');
            }
          }}
        >
          <ArrowLeftOutlined />
          我的复刻
        </button>
        <strong>{task.name}</strong>
        <span>{waiting || label(task)}</span>
        <button
          type="button"
          title="刷新"
          disabled={!!waiting}
          onClick={() => {
            if (discard()) run(() => open(task.id));
          }}
        >
          <ReloadOutlined />
        </button>
        {task.episodeNo ? (
          <>
            <button
              type="button"
              disabled={
                !!waiting ||
                busy(task.exportStatus) ||
                task.shots.some((x) => !x.videoUrl || busy(x.videoStatus))
              }
              className={s.primary}
              onClick={() => act('export', {})}
            >
              {busy(task.exportStatus) ? '合成中' : '合成成片'}
            </button>
            {task.downloadUrl && <a href={task.downloadUrl}>下载成片</a>}
          </>
        ) : (
          <button
            type="button"
            className={s.primary}
            disabled={!!waiting || !!draft || !shot}
            onClick={() => {
              if (
                window.confirm(
                  `将 ${task.shots.length} 个镜头作为新的一集导入项目？确认后锁定本版草稿。`,
                )
              )
                act('import', {});
            }}
          >
            确认导入
          </button>
        )}
      </header>
      {(error || task.exportError || task.errorMessage) && (
        <p role="alert">{error || task.exportError || task.errorMessage}</p>
      )}
      {!selected ? (
        <div className={s.pending}>
          {busy(task.status) ? '正在分析原片…' : '暂无镜头'}
          {task.retryable && (
            <button type="button" onClick={() => act('retry', {})}>
              重新拆镜
            </button>
          )}
        </div>
      ) : (
        <div className={s.grid}>
          <aside>
            <h3>镜头 · {task.shots.length}</h3>
            {task.shots.map((x) => (
              <button
                type="button"
                key={x.shotNo}
                aria-pressed={no === x.shotNo}
                disabled={!!waiting}
                onClick={() => {
                  if (!discard()) return;
                  setNo(x.shotNo);
                  setDraft(undefined);
                  setSeconds(
                    Math.max(
                      4,
                      Math.min(15, Math.ceil((x.endMs - x.startMs) / 1000)),
                    ),
                  );
                  if (source.current) {
                    source.current.pause();
                    source.current.currentTime =
                      (store.selectItem(x.shotNo)?.frame || 0) / 1000;
                  }
                }}
              >
                <b>{String(x.shotNo).padStart(2, '0')}</b> {time(x.startMs)} -{' '}
                {time(x.endMs)}
                <small>
                  {x.videoUrl
                    ? '已生成'
                    : busy(x.videoStatus)
                      ? '生成中'
                      : x.videoError
                        ? '失败'
                        : x.observation}
                </small>
              </button>
            ))}
          </aside>
          <div className={s.player}>
            <div>
              <h3>参考原片</h3>
              {/* biome-ignore lint/a11y/useMediaCaption: Uploaded source has no subtitle track; dialogue appears in the inspector. */}
              <video
                ref={source}
                controls
                src={task.sourceUrl}
                onLoadedMetadata={(e) => {
                  e.currentTarget.currentTime = selected.startMs / 1000;
                }}
                onTimeUpdate={(e) => {
                  const v = e.currentTarget;
                  if (!v.paused && v.currentTime * 1000 >= selected.endMs) {
                    v.pause();
                    v.currentTime = selected.startMs / 1000;
                  }
                }}
              />
            </div>
            <div>
              <h3>复刻效果</h3>
              {selected.videoUrl ? (
                // biome-ignore lint/a11y/useMediaCaption: Generated previews have no subtitle track.
                <video controls src={selected.videoUrl} />
              ) : (
                <div className={s.placeholder}>
                  {busy(selected.videoStatus)
                    ? '生成中…'
                    : selected.videoError || '待生成'}
                </div>
              )}
            </div>
          </div>
          <aside>
            <h3>
              镜头 {no} · {time(selected.endMs - selected.startMs)}
            </h3>
            <p>{selected.observation}</p>
            <fieldset disabled={!!waiting || !!task.episodeNo}>
              <label>
                画面提示词
                <textarea
                  rows={6}
                  maxLength={3500}
                  value={currentPrompt}
                  onChange={(e) =>
                    setDraft({ ...selected, prompt: e.target.value })
                  }
                />
              </label>
              <label>
                台词
                <textarea
                  rows={2}
                  maxLength={1000}
                  value={selected.dialogue}
                  onChange={(e) =>
                    setDraft({ ...selected, dialogue: e.target.value })
                  }
                />
              </label>
              {access.canViewAssetLibrary && (
                <label>
                  商品 / SKU
                  <select
                    value={sku?.id || ''}
                    onChange={(e) => {
                      const skuId = Number(e.target.value);
                      const p = products.find((x) =>
                        x.skus.some((y) => y.id === skuId),
                      );
                      setDraft({
                        ...selected,
                        productId: p?.id,
                        skuId: skuId || undefined,
                        skuVersion: p?.skus.find((y) => y.id === skuId)
                          ?.version,
                      });
                    }}
                  >
                    <option value="">不使用商品</option>
                    {products.flatMap((p) =>
                      p.skus.map((x) => (
                        <option
                          key={x.id}
                          value={x.id}
                          disabled={x.views.length !== 3}
                        >
                          {p.name} · {x.name} v{x.version}
                          {x.views.length !== 3 ? '（缺图）' : ''}
                        </option>
                      )),
                    )}
                  </select>
                </label>
              )}
            </fieldset>
            {sku && sku.version === selected.skuVersion ? (
              <div className={s.views}>
                {sku.views.map((v) => (
                  <img key={v.viewType} src={v.imageUrl} alt={v.viewType} />
                ))}
              </div>
            ) : (
              selected.skuId && <p>引用版本 v{selected.skuVersion}</p>
            )}
            {!task.episodeNo ? (
              <div className={s.row}>
                {access.canViewAssetLibrary && (
                  <a href="/product-library" target="_blank" rel="noreferrer">
                    产品库
                  </a>
                )}
                <button
                  type="button"
                  disabled={!draft || !!waiting}
                  className={s.primary}
                  onClick={() =>
                    act(
                      `shots/${no}`,
                      {
                        prompt: selected.prompt,
                        dialogue: selected.dialogue,
                        productId: selected.productId,
                        skuId: selected.skuId,
                        skuVersion: selected.skuVersion,
                      },
                      'PUT',
                    )
                  }
                >
                  保存镜头
                </button>
              </div>
            ) : (
              <>
                {board && (
                  <>
                    <div className={s.row}>
                      <button
                        type="button"
                        disabled={!!waiting}
                        onClick={() =>
                          optimize({
                            id: board,
                            shotNo: no,
                            textModelId: models.textModelId,
                            videoModelId: models.videoModelId,
                            read: () => ({
                              version: 2,
                              nodes: [
                                {
                                  type: 'text',
                                  text: currentPrompt.replaceAll(
                                    '{{product}}',
                                    '商品',
                                  ),
                                },
                              ],
                            }),
                            apply: async (document) => {
                              if (document.nodes.some((n) => n.type !== 'text'))
                                throw new Error('仅支持纯文本提示词');
                              const text = document.nodes
                                .map((n) => (n.type === 'text' ? n.text : ''))
                                .join('');
                              if (!text.trim() || text.length > 3500)
                                throw new Error('提示词应为 1 至 3500 字');
                              setOverrides((old) => ({
                                ...old,
                                [board]: text,
                              }));
                            },
                          })
                        }
                      >
                        优化提示词
                      </button>
                      <button
                        type="button"
                        disabled={!!waiting || previewPending}
                        onClick={() =>
                          run(async () => {
                            const response = await createAiImageTask(project, {
                              taskType: 'STORYBOARD_FIRST_FRAME',
                              targetType: 'STORYBOARD',
                              targetId: board,
                              modelId: task.imageModelId,
                              prompt: currentPrompt.replaceAll(
                                '{{product}}',
                                '商品',
                              ),
                              aspectRatio: '9:16',
                              imageCount: 1,
                              quality: 'STANDARD',
                            });
                            setPreview(response.data);
                          })
                        }
                      >
                        {previewPending ? '绘制中' : '生成预览图'}
                      </button>
                    </div>
                    {preview &&
                      preview.targetId === board &&
                      preview.results?.[0] && (
                        <img
                          width="120"
                          src={preview.results[0].imageUrl}
                          alt="镜头预览"
                        />
                      )}
                    {preview &&
                      preview.targetId === board &&
                      preview.errorMessage && (
                        <p role="alert">{preview.errorMessage}</p>
                      )}
                  </>
                )}
                {model('videoModelId')}
                <div className={s.row}>
                  <select
                    aria-label="生成时长"
                    value={seconds}
                    onChange={(e) => setSeconds(Number(e.target.value))}
                  >
                    {Array.from({ length: 12 }, (_, i) => i + 4).map(
                      (duration) => (
                        <option key={duration} value={duration}>
                          {duration} 秒
                        </option>
                      ),
                    )}
                  </select>
                  <button
                    type="button"
                    className={s.primary}
                    disabled={
                      !!waiting ||
                      busy(selected.videoStatus) ||
                      busy(task.exportStatus)
                    }
                    onClick={() =>
                      act(`shots/${no}/generate`, {
                        prompt: currentPrompt,
                        seconds,
                        modelId: models.videoModelId,
                      })
                    }
                  >
                    {selected.videoTaskId ? '重新生成' : '生成镜头'}
                  </button>
                </div>
              </>
            )}
          </aside>
        </div>
      )}
    </section>
  );
}
