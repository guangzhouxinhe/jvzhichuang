import { useState } from 'react';
import {
  CloudUploadOutlined, CopyOutlined, PlusOutlined, ThunderboltFilled, ZoomInOutlined,
} from '@ant-design/icons';
import { colors, media, pad, time, views, type Shot, type Sku, type Task } from './demo';
import { Modal } from './main';

type Props = { task: Task; update: (t: Task) => void; home: () => void };
const complete = (sku?: Sku) => sku?.images.length === 3 && sku.images.every(Boolean);
const startOf = (task: Task, i: number) => task.shots[i - 1]?.end ?? 0;

export function Materials({ task, shot, update, apply }: { task: Task; shot: Shot; update: Props['update']; apply: () => void }) {
  const [dialog, show] = useState('');
  const [name, rename] = useState('');
  const [changes, describe] = useState('');
  const sku = task.skus[shot.sku];
  const main = task.skus[0];
  function bind(index: number, skus = task.skus) {
    update({ ...task, skus, shots: task.shots.map(s => s === shot ? { ...s, sku: index } : s) });
  }
  function add(derive: boolean) {
    const images = derive ? views.map((_, v) => media(`v${12 + v}`)) : ['', '', ''];
    const next = { name: name.trim(), images, color: derive ? colors[2] : '#ccd0da' };
    bind(task.skus.length, [...task.skus, next]);
    show('');
    rename('');
    describe('');
  }
  return <>
    <div className="row between"><h2>{task.product}</h2>
      <button type="button" className="text" onClick={() => show('new')}><PlusOutlined />{main ? '新增 SKU' : '添加主款'}</button>
    </div>
    <div className="swatches">
      {task.skus.map((s, i) => <button type="button" key={s.name} aria-pressed={i === shot.sku} onClick={() => bind(i)}>
        <i style={{ background: s.color }} />{s.name}{!i && ' · 主款'}{!complete(s) && '（缺图）'}
      </button>)}
      <button type="button" aria-pressed={!sku} onClick={() => bind(-1)}>保留原品</button>
    </div>
    {sku && <>
      <div className="row between"><b>{shot.sku ? '衍生 SKU 三视图' : '主三视图'}</b>
        <span className={complete(sku) ? 'ok' : 'warn'}>{sku.images.filter(Boolean).length} / 3</span></div>
      <div className="views">{views.map((view, i) => <div key={view}>
        <button type="button" disabled={!sku.images[i]} aria-label={`查看${view}`} onClick={() => show(sku.images[i])}>
          {sku.images[i] ? <><img src={sku.images[i]} alt={view} /><ZoomInOutlined /></> : <PlusOutlined />}</button>
        <label title={`上传${view}`}>{view} <CloudUploadOutlined /><input type="file" accept="image/*" hidden onChange={e => {
          const file = e.target.files?.[0];
          if (!file?.type.startsWith('image/')) return;
          const images = sku.images.map((image, v) => v === i ? URL.createObjectURL(file) : image);
          bind(shot.sku, task.skus.map(s => s === sku ? { ...s, images } : s));
        }} /></label>
      </div>)}</div>
    </>}
    <button type="button" className="text apply" disabled={!!sku && !complete(sku)} onClick={apply}>
      <CopyOutlined />应用到其他镜头</button>
    <div className="fields">{(['role', 'scene'] as const).map((field, i) => <label key={field}>{i ? '场景' : '角色'}
      <select value={shot[field]} onChange={e => update({ ...task, shots: task.shots.map(s => s === shot ? { ...s, [field]: e.target.value } : s) })}>
        {(i ? ['保留原场景', '日落海岸', '白色摄影棚'] : ['保留原角色', '林夏', '陈晨']).map(v => <option key={v}>{v}</option>)}
      </select></label>)}</div>
    {dialog === 'new' ? <Modal title={main ? '新增衍生 SKU' : '添加主三视图'} close={() => show('')}>
      <label>款式名称<input value={name} onChange={e => rename(e.target.value)} placeholder="例如：薄荷绿" maxLength={14} /></label>
      {main && <label>相对主款的变化<textarea value={changes} onChange={e => describe(e.target.value)} placeholder="例如：改成薄荷绿，保留耳罩的磨砂材质" /></label>}
      <p className="hint">{main ? '演示生成使用薄荷绿样图，预计 12 积分，不实际扣费。' : '主款需上传正面、侧面和背面。'}</p>
      <div className="row end"><button type="button" className="secondary" disabled={!name.trim() || task.skus.some(s => s.name === name.trim())} onClick={() => add(false)}>手动上传</button>
        {main && <button type="button" className="primary" disabled={!complete(main) || !changes.trim() || !name.trim() || task.skus.some(s => s.name === name.trim())}
          onClick={() => add(true)}><ThunderboltFilled />从主款衍生</button>}</div>
    </Modal> : dialog && <Modal title={sku.name} close={() => show('')}><img className="large" src={dialog} alt={sku.name} /></Modal>}
  </>;
}

export function Editor({ task, index, update }: { task: Task; index: number; update: Props['update'] }) {
  const shot = task.shots[index];
  const start = startOf(task, index);
  function change(patch: Partial<Shot>) {
    update({ ...task, shots: task.shots.map(s => s === shot ? { ...s, ...patch } : s) });
  }
  return <>
    <div className="row between"><h2>{pad(index + 1)}　{shot.title}</h2><span className="hint">草稿 V1</span></div>
    <div className="row tags"><span>{shot.size}</span><span>{shot.move}</span><span>{shot.end - start} 秒</span></div>
    <p>{shot.observation}</p>
    <label>复刻提示词<textarea rows={4} value={shot.prompt} onChange={e => change({ prompt: e.target.value })} /></label>
    <label>台词 / 旁白<input value={shot.line} placeholder="无台词" onChange={e => change({ line: e.target.value })} /></label>
    <div className="row range">分镜区间 <span>{time(start)}</span>
      <input type="range" aria-label="调整镜头结束时间" disabled={!task.shots[index + 1]}
        min={start + 1} max={(task.shots[index + 1]?.end ?? shot.end + 1) - 1}
        value={shot.end} onChange={e => change({ end: Number(e.target.value) })} /><span>{time(shot.end)}</span></div>
  </>;
}
