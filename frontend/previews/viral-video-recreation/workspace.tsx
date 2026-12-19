import { useEffect, useRef, useState } from 'react';
import {
  ArrowLeftOutlined, ArrowUpOutlined, BackwardOutlined, CaretRightFilled,
  CheckCircleFilled, CheckOutlined, ColumnWidthOutlined, ForwardOutlined,
  FullscreenExitOutlined, FullscreenOutlined, MinusOutlined, PauseOutlined,
  PlusOutlined, RedoOutlined, SwapOutlined, ThunderboltFilled, UndoOutlined,
  VideoCameraOutlined, ShoppingOutlined, FontSizeOutlined, AudioOutlined,
} from '@ant-design/icons';
import FlowIcon from '../../src/pages/short-drama-creation/FlowIcon';
import { media, pad, time, type Task, type Shot } from './demo';
import { Editor, Materials } from './inspector';
import { Modal } from './main';
import { Models } from './library';

type Props = { task: Task; update: (next: Task) => void; home: () => void };
const start = (shots: Shot[], i: number) => shots[i - 1]?.end || 0;
const duration = (shots: Shot[], i: number) => shots[i].end - start(shots, i);
const clock = (v: number) => `${time(Math.floor(v))}.${Math.floor(v * 10 + .001) % 10}`;
const modes = ['原片', '对比', '复刻'];

function Timeline({ task, position, index, jump, seek }: {
  task: Task; position: number; index: number;
  jump: (i: number, panel?: number) => void; seek: (v: number) => void;
}) {
  const [detail, expand] = useState(!matchMedia('(max-width: 760px)').matches);
  const [zoom, scale] = useState(1);
  const scroll = useRef<HTMLDivElement>(null);
  const { shots, skus } = task;
  const length = shots[shots.length - 1].end;
  const fraction = position / length;
  useEffect(() => {
    const el = scroll.current!;
    const x = fraction * el.scrollWidth;
    if (x < el.scrollLeft || x > el.scrollLeft + el.clientWidth) el.scrollLeft = x - el.clientWidth / 3;
  }, [fraction, zoom]);
  const tracks = [
    { name: '主画面', icon: <VideoCameraOutlined /> },
    { name: '产品', icon: <ShoppingOutlined /> },
    { name: '字幕', icon: <FontSizeOutlined /> },
    { name: '口播', icon: <AudioOutlined /> },
  ].slice(0, detail ? 4 : 1);
  const tick = Math.max(1, Math.ceil(length / (10 * zoom)));
  return <section className="timeline">
    <div className="row railbar">
      <strong>时间线</strong>
      <div className="seg">{['简洁', '多轨'].map((name, i) =>
        <button type="button" key={name} aria-pressed={detail === !!i} onClick={() => expand(!!i)}>{name}</button>)}</div>
      <div className="row zoom">
        <button type="button" title="缩小" disabled={zoom <= 1} onClick={() => scale(zoom - .5)}><MinusOutlined /></button>
        <input aria-label="时间线缩放" type="range" min="1" max="4" step=".5" value={zoom} onChange={e => scale(+e.target.value)} />
        <button type="button" title="放大" disabled={zoom >= 4} onClick={() => scale(zoom + .5)}><PlusOutlined /></button>
        <button type="button" title="适应窗口" onClick={() => scale(1)}><ColumnWidthOutlined /></button>
      </div>
    </div>
    <div className="lanes">
      <div className="laneNames"><small>轨道</small>{tracks.map(t => <div key={t.name}>{t.icon}{t.name}</div>)}</div>
      <div className="railScroll" ref={scroll}>
        <div className="rails" style={{ width: `${100 * zoom}%` }}>
          <div className="ruler">
            {Array.from({ length: Math.ceil(length / tick) }, (_, i) => i * tick).map(seconds =>
              <span key={seconds} style={{ left: `${100 * seconds / length}%` }}>{time(seconds)}</span>)}
            <input aria-label="时间线定位" type="range" min={0} step=".1" max={length} value={position} onChange={e => seek(+e.target.value)} />
          </div>
          {tracks.map(({ name }, lane) => <div key={name} className={`track track${lane}`}>
            {shots.map((s, i) => {
              const sku = skus[s.sku];
              return <div key={s.end} style={{ width: `${100 * duration(shots, i) / length}%` }}>
                {!(lane === 1 && !sku) && !(lane >= 2 && !s.line) && <button type="button" title={`${name} · ${s.title}`}
                  aria-pressed={index === i} onClick={() => jump(i, lane === 1 ? 1 : lane >= 2 ? 0 : undefined)}>
                  {lane === 0 ? <>{task.video ? <video muted src={`${task.video}#t=${start(shots,i)}`} /> :
                    <img alt="" src={s.source} />}<b>{pad(i+1)}　{s.title}</b></> :
                    lane === 1 ? <><i style={{ background: sku.color }} />{sku.name}</> :
                    lane === 2 ? <span>{s.line}</span> :
                      Array.from({ length: 60 }, (_, j) => j).map(beat => <u key={beat} style={{ height: `${18 + Math.abs(Math.sin(beat * 13 + i) * Math.cos(beat * .17)) * 80}%` }} />)}
                </button>}
              </div>;
            })}
          </div>)}
          <div className="needle" style={{ left: `clamp(1px, ${fraction * 100}%, 100% - 1px)` }} />
        </div>
      </div>
    </div>
  </section>;
}

export function Workspace({ task, update, home }: Props) {
  const { shots, skus, stage } = task;
  const review = stage === 3;
  const length = shots[shots.length - 1].end;
  const [position, setPosition] = useState(task.cursor ?? start(shots, Math.max(0, shots.findIndex(s => s.result === '生成失败'))));
  const [playing, play] = useState(false);
  const [mode, view] = useState(review ? 1 : 0);
  const [panel, inspect] = useState(stage === 1 ? 0 : 1);
  const [library, browse] = useState(false);
  const [split, divide] = useState(50);
  const [large, enlarge] = useState(false);
  const [past, back] = useState<Task[]>([]);
  const [future, forward] = useState<Task[]>([]);
  const [dialog, show] = useState('');
  const [request, type] = useState('');
  const [error, warn] = useState('');
  const [targets, choose] = useState<number[]>([]);
  const [changes, propose] = useState<Partial<Shot>>({});
  const [progress, set] = useState(0);
  const video = useRef<HTMLVideoElement>(null);
  const index = Math.min(shots.length - 1, shots.filter(s => s.end <= position).length);
  const shot = shots[index];
  const sku = skus[shot.sku];
  const missing = shots.findIndex(s => !s.prompt.trim() || (s.sku >= 0 && !skus[s.sku]?.images.every(Boolean)));
  const cost = targets.reduce((sum, i) => sum + duration(shots,i) * 8, 0);
  const pending = shots.flatMap((s, i) => s.result === '已完成' ? [] : [i]);
  const ready = !review || shot.result === '已完成';
  const alt = task.product === '无线头戴式耳机' && shot.sku > 0;
  const exampleRequest = shots.length >= 5 && skus[2] ? '第 2、5 镜换成薄荷绿' : '口播改为听见夏天';
  function seek(t: number) { play(false); setPosition(t); }
  function jump(i: number, tab?: number) {
    seek(start(shots, i));
    if (tab !== undefined) inspect(tab);
  }
  function edit(next: Task) {
    play(false);
    back([...past.slice(-39), task]);
    forward([]);
    const changed = next.shots.map((s, i) =>
      s !== shots[i] || start(shots,i) !== start(next.shots,i) || skus[s.sku] !== next.skus[s.sku]
        ? { ...s, result: '待生成' as const } : s);
    update({ ...next, shots: changed });
  }
  function open(name: string, selection: number[] = []) {
    play(false);
    choose(selection);
    show(name);
  }
  function suggest(patch: Partial<Shot>, selection: number[]) {
    propose(patch);
    open('预览修改', selection);
  }
  function agent() {
    const text = request.trim() || exampleRequest;
    const numbers = text.split('镜')[0].match(/\d+/g)?.map(n => Number(n) - 1);
    const indices = /全部|所有/.test(text) ? shots.map((_, i) => i) : text.includes('镜') && numbers ? numbers : [index];
    if (indices.some(i => !shots[i])) return warn('镜头编号超出范围');
    const id = skus.findIndex(s => text.includes(s.name));
    const line = text.match(/(?:口播|台词|字幕)(?:改为|换成|改成|：)(.+)/)?.[1];
    if (id < 0 && !line) return warn('试试：第2、5镜换成薄荷绿，或「口播改为听见夏天」');
    warn('');
    suggest({ ...(id >= 0 ? { sku: id } : {}), ...(line ? { line } : {}) }, [...new Set(indices)]);
  }
  function confirm() {
    if (dialog === '预览修改') {
      edit({ ...task, shots: shots.map((s, i) => targets.includes(i) ? { ...s, ...changes } : s) });
      jump(targets[0], changes.sku === undefined ? 0 : 1);
      if (changes.sku !== undefined) view(1);
      type('');
    } else if (dialog === '确认导入') {
      update({ ...task, stage: 3 });
      view(1);
    } else if (dialog === '创建新草稿') {
      update({ ...task, id: Date.now(), name: `${task.name} · 新草稿`, stage: 1 });
      back([]); forward([]); view(0);
    } else return set(5);
    show('');
  }
  useEffect(() => {
    if (!progress) return;
    if (progress === 100) {
      update({ ...task, shots: shots.map((s, i) => targets.includes(i) ? { ...s, result: '已完成' } : s) });
      jump(targets[0]);
      view(1); set(0); show('');
      return;
    }
    const timer = setTimeout(() => set(progress + 5), 85);
    return () => clearTimeout(timer);
  }, [progress]);
  useEffect(() => {
    if (!playing) return;
    const timer = setInterval(() => setPosition(p => Math.min(length, Math.round(p * 10 + 1) / 10)),100);
    return () => clearInterval(timer);
  }, [playing, length]);
  useEffect(() => {
    if (position === length) play(false);
    if (video.current) video.current.currentTime = position;
  }, [position, length]);
  useEffect(() => {
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') enlarge(false); };
    document.addEventListener('keydown',key);
    return () => document.removeEventListener('keydown',key);
  }, []);
  function leave() { update({ ...task, cursor: position }); home(); }
  return <main className={`studio ${large ? 'largeView' : ''}`}>
    <div className="studioTop row">
      <button type="button" title="返回复刻首页" className="icon" onClick={leave}><ArrowLeftOutlined /></button>
      <img src="./logo.png" alt="剧小助" /><b>爆款复刻</b><span>/</span><strong>{task.name}</strong>
      <small>设计预览</small>
      <div className="row commands">
        <Models value={task.models} change={models=>update({...task,models})}/>
        {!review ? <>
          <button type="button" title="撤销" className="icon" disabled={!past.length} onClick={() => { forward([task, ...future]); update(past[past.length - 1]); back(past.slice(0,-1)); }}><UndoOutlined /></button>
          <button type="button" title="重做" className="icon" disabled={!future.length} onClick={() => { back([...past,task]); update(future[0]); forward(future.slice(1)); }}><RedoOutlined /></button>
          {missing >= 0 ? <button type="button" className="warn" onClick={() => jump(missing, shots[missing].prompt.trim() ? 1 : 0)}>补全镜头 {missing + 1}</button> :
            <button type="button" className="primary" onClick={() => open('确认导入')}><CheckOutlined />确认导入</button>}
        </> : <>
          <button type="button" className="secondary" onClick={() => open('创建新草稿')}>新草稿</button>
          {pending.length ? <button type="button" className="primary" onClick={() => open('生成镜头', pending)}>生成 {pending.length} 镜</button> :
            <button type="button" className="primary" onClick={leave}>完成复刻</button>}
        </>}
      </div>
    </div>
    <div className="panes">
      <section className="bin">
        <div className="tabline">{['分镜','素材库'].map((t,i) => <button type="button" key={t} aria-pressed={library === !!i} onClick={() => browse(!!i)}>{t}{!i && <small>{shots.length}</small>}</button>)}</div>
        <div className="items">
          {!library ? shots.map((s,i) => <button type="button" key={s.end} aria-pressed={index === i} onClick={() => jump(i)}>
            <div>{task.video ? <video muted src={`${task.video}#t=${start(shots,i)}`} /> : <img alt="" src={s.source} />}<small>{pad(i+1)}</small></div>
            <span>{s.title}<small>{review ? s.result : `${s.size} · ${duration(shots,i)}s`}</small></span>
            {review && s.result === '已完成' && <CheckCircleFilled />}
          </button>) : skus.length ? skus.map((product,i) => <button type="button" key={product.name} aria-pressed={i === shot.sku}
            onClick={() => review ? jump(Math.max(0,shots.findIndex(s => s.sku === i))) : suggest({sku:i},[index])}>
            <div>{product.images[0] && <img alt="" src={product.images[0]} />}</div>
            <span>{product.name}<small>{i ? '衍生款' : '主款'} · {product.images.filter(Boolean).length}/3</small></span>
          </button>) : <p className="hint">暂无产品三视图</p>}
        </div>
      </section>
      <section className="monitor">
        <div className="row monitorTop"><span>{review ? '生成审片' : '画面预览'}</span>
          <div className="seg">{modes.map((t,i) => <button type="button" key={t} disabled={!ready && !!i} aria-pressed={(ready ? mode : 0) === i} onClick={() => view(i)}>{t}</button>)}</div>
          <button type="button" title={large ? '退出大图' : '放大预览'} className="icon" onClick={() => enlarge(!large)}>{large ? <FullscreenExitOutlined /> : <FullscreenOutlined />}</button>
        </div>
        <div className="viewport">
          <div className={`screen ${playing ? 'playing' : ''}`}>
            {task.video ? <video muted src={task.video} ref={video} onLoadedMetadata={e => { e.currentTarget.currentTime = position; }} /> :
              <img key={index} className="frame" src={shot.source} alt={shot.title} />}
            <b>原片</b>
            {ready && mode !== 0 && <>
              <div className="after" style={{clipPath:`inset(0 0 0 ${mode === 1 ? split : 0}%)`}}>
                {task.video ? <video src={task.video} muted ref={v => { if (v && v.readyState) v.currentTime = position; }} /> :
                  <img key={index} className={`frame ${alt ? '' : 'grade'}`} src={alt ? media(`${shot.sku >= 2 ? 'm' : 'v'}${index}`) : shot.source} alt="复刻样片" />}
                <b>复刻示意</b>
              </div>
              {mode === 1 && <><i className="divider" style={{left:`${split}%`}}><SwapOutlined /></i>
                <input type="range" aria-label="滑动对比" className="wipe" value={split} onChange={e => divide(+e.target.value)} /></>}
            </>}
            {shot.line && <strong className="caption">{shot.line}</strong>}
          </div>
        </div>
        <div className="transport row">
          <span>{clock(position)} <small>/ {time(length)}</small></span>
          <div className="row"><button type="button" title="上一镜" disabled={index === 0} onClick={() => jump(index-1)}><BackwardOutlined /></button>
            <button type="button" title={playing ? '暂停' : '播放'} className="play" onClick={() => { if (position >= length) setPosition(0); play(!playing); }}>{playing ? <PauseOutlined /> : <CaretRightFilled />}</button>
            <button type="button" title="下一镜" disabled={index === shots.length - 1} onClick={() => jump(index+1)}><ForwardOutlined /></button></div>
          <small>{pad(index+1)} / {pad(shots.length)}</small>
        </div>
        {!review && <div className="agentBox"><div className="row"><FlowIcon name="spark" />
          <input aria-label="复刻助手" value={request} onChange={e => { type(e.target.value); warn(''); }} placeholder={exampleRequest} onKeyDown={e => { if (e.key === 'Enter' && !e.nativeEvent.isComposing) agent(); }} />
          <button type="button" title="预览修改" onClick={agent}><ArrowUpOutlined /></button></div>
          {error && <small role="alert">{error}</small>}</div>}
      </section>
      <section className="properties">
        {!review && <div className="tabline">{['镜头属性','替换素材'].map((t,i) =>
          <button type="button" key={t} aria-pressed={panel === i} onClick={() => inspect(i)}>{t}</button>)}</div>}
        <div key={`${index}:${panel}:${review}`} className="editor enter">
          {review ? <>
            <div className="row between"><h2>{pad(index+1)}　{shot.title}</h2><span data-state={shot.result}>{shot.result}</span></div>
            <p>{shot.prompt}</p><blockquote>{shot.line}</blockquote>
            {sku && <div className="row resultItem"><img src={sku.images[0]} alt="" />{task.product} · {sku.name}</div>}
            <p className="hint">已完成 {shots.length-pending.length} / {shots.length} 镜 · 模拟生成</p>
            <button type="button" className="secondary" onClick={() => open('生成镜头',[index])}><ThunderboltFilled />
              {shot.result === '已完成' ? '重新生成此镜' : shot.result === '生成失败' ? '重试此镜' : '生成此镜'}</button>
          </> : panel ? <Materials task={task} shot={shot} update={edit} apply={() => suggest({sku:shot.sku},shots.flatMap((s,i) => s.sku !== shot.sku ? [i] : []))} /> :
            <><Editor task={task} index={index} update={edit} />
              <button type="button" className="bound" onClick={() => inspect(1)}>{sku?.images[0] && <img src={sku.images[0]} alt="" />}{sku?.name || '保留原品'}<span>替换素材 <SwapOutlined /></span></button>
            </>}
        </div>
      </section>
    </div>
    <Timeline task={task} position={position} index={index} jump={jump} seek={seek} />
    {dialog && <Modal title={progress ? '模拟生成中' : dialog} close={() => { show(''); set(0); }}>
      {dialog === '确认导入' ? <p>将 {shots.length} 个镜头导入「{task.project}」。仅演示，不会提交真实任务。</p> :
        dialog === '创建新草稿' ? <p>保留本版，复制分镜和结果。修改后，仅受影响的镜头需要更新。</p> :
          <><div className="checkshots">{shots.map((s,i) => <label key={s.end} className="row">
            <input type="checkbox" checked={targets.includes(i)} onChange={() => choose(targets.includes(i) ? targets.filter(n => n !== i) : [...targets,i].sort((a,b) => a-b))} />
            <img src={s.source} alt="" /><span>{pad(i+1)}　{s.title}<small>{dialog === '预览修改' ?
              [changes.sku !== undefined && `${skus[s.sku]?.name || '原品'} → ${skus[changes.sku]?.name || '原品'}`,changes.line].filter(Boolean).join(' · ') : `${duration(shots,i)*8} 积分 · ${s.result}`}</small></span>
          </label>)}</div>
          <p>已选 {targets.length} 镜，生成预计 {cost} 积分。{dialog === '预览修改' ? '仅修改草稿。' : '演示不扣费。'}</p></>}
      {progress ? <progress max={100} value={progress} /> : <div className="row end"><button type="button" className="secondary" onClick={() => show('')}>取消</button>
        <button type="button" className="primary" disabled={!targets.length && ['预览修改','生成镜头'].includes(dialog)} onClick={confirm}>
          {dialog === '预览修改' ? '应用修改' : dialog === '生成镜头' ? '确认生成' : dialog}</button></div>}
    </Modal>}
  </main>;
}
