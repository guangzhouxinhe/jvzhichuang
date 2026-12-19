import { useState } from 'react';
import { ArrowRightOutlined, CameraOutlined, CheckOutlined, CloseOutlined, DownOutlined, EditOutlined, PlusOutlined, SearchOutlined, SettingOutlined, ShoppingOutlined, TeamOutlined } from '@ant-design/icons';
import { defaults, modelOptions, platforms, status, views, type Product, type Selection, type Task } from './demo';
import { Modal } from './main';
import FlowIcon from '../../src/pages/short-drama-creation/FlowIcon';

export function Models({ value = defaults, change }: { value?: string[]; change: (v:string[]) => void }) {
  const [draft,set] = useState<string[]>();
  return <>
    <button type="button" className="modelButton" title={value.join(' · ')} onClick={() => set(value)}><SettingOutlined /><span>模型选用</span></button>
    {draft && <Modal title="模型选用" close={() => set(undefined)}>
      {['文本模型','图片模型','视频模型'].map((label,i) => <label key={label}>{label}
        <select value={draft[i]} onChange={e => set(draft.map((s,j) => i === j ? e.target.value : s))}>
          {modelOptions[i].map(m => <option key={m}>{m}</option>)}
        </select></label>)}
      <p className="hint">示例模型 · 仅用于当前复刻</p>
      <div className="row between"><button type="button" className="text" onClick={() => set(defaults)}>恢复默认</button>
        <button type="button" className="primary" onClick={() => { change(draft); set(undefined); }}>确定</button></div>
    </Modal>}
  </>;
}

export function Platform({value,change}:{value:string;change:(s:string)=>void}) {
  const [open,show] = useState(false);
  const [filter,search] = useState('');
  const matches = platforms.filter(p => p.toLowerCase().replaceAll(' ','').includes(filter.toLowerCase().replaceAll(' ','')));
  return <>
    <button type="button" className="platform" onClick={() => {show(true); search('');}} title="选择平台">{value.split(' ')[0]} <DownOutlined /></button>
    {open && <Modal title="选择视频平台" close={() => show(false)}>
      <label><input aria-label="搜索平台" type="search" placeholder="搜索平台" value={filter} onChange={e => search(e.target.value)} /></label>
      <div className="platforms">{matches.map(p => <button type="button" key={p} aria-pressed={p === value} onClick={() => {change(p);show(false);}}>
        {p}{value === p && <CheckOutlined />}</button>)}</div>
      {!matches.length && <p>未找到该平台</p>}
      <small>设计预览 · 平台链接仅演示导入流程</small>
    </Modal>}
  </>;
}

export type Drama = {name:string;cover:string;state:string};
export const dramas = ['未命名短剧','离婚后，大小姐不再回头','被遗忘的盛夏','单集','这个老太不好惹','半途','暮色将至','长夜之后']
  .map((name,i)=>({name,cover:`./poster-${[2,18,19,23,26,28,39,43][i]}.webp`,state:i%3===0?'进行中':'未开始'}));

export function Projects({tasks,open,create,shorts,add,viral,toggle}:{
  tasks:Task[];open:(t:Task)=>void;create:()=>void;shorts:Drama[];add:(d:Drama)=>void;viral:boolean;toggle:(v:boolean)=>void;
}) {
  const [filter,setFilter] = useState('全部状态');
  const [active,show] = useState('');
  const [name,rename] = useState('');
  const groups = [...new Set(tasks.map(t => t.project))].map(project => {
    const list = tasks.filter(t => t.project === project);
    return {name:project,cover:list[0].cover,list,state:list.every(t=>status(t)==='已完成')?'已完成':'进行中'};
  });
  const items: (Drama & {list?: Task[]})[] = (viral ? groups : shorts).filter(p => filter === '全部状态' || filter === p.state);
  const current = groups.find(p => p.name === active);
  return <main className="shelf">
    <div className="shelfHead">
      <div><h2>项目列表</h2><small>共 {items.length} 个项目</small></div>
      <div className={`projectTabs ${viral?'viral':''}`}>
        {['短剧创作','爆款复刻'].map((s,i)=><button type="button" key={s} aria-pressed={viral===!!i} onClick={()=>{toggle(!!i);setFilter('全部状态');}}>
          <FlowIcon name={i?'spark':'drama'}/>{s}</button>)}
      </div>
      <div className="row actions">
        <select aria-label="项目状态" value={filter} onChange={e=>setFilter(e.target.value)}>
          {['全部状态','未开始','进行中','已完成'].map(f=><option key={f}>{f}</option>)}</select>
        <button type="button" className="primary" onClick={()=>viral?create():show('创建短剧项目')}><PlusOutlined />创建项目</button>
      </div>
    </div>
    <div className="projectGrid" key={String(viral)}>
      {items.map((p,i)=><button type="button" className="projectCard" style={{animationDelay:`${Math.min(i,8)*35}ms`}} key={p.name}
        onClick={()=>p.list?.length===1 ? open(p.list[0]) : show(p.name)}>
        <div className="visual">{p.list?.[0].video ? <video src={p.list[0].video} muted />:<img src={p.cover} alt="" />}
          <small data-progress={p.state}>{p.state}</small>{p.list && <span>{p.list.length} 条复刻</span>}</div>
        <div className="meta"><h3>{p.name}</h3><div className="row between"><small><TeamOutlined /> 团队项目</small>
          <small>{p.list?.[0].date ?? '短剧创作'}</small></div></div>
      </button>)}
    </div>
    {!items.length && <div className="empty">暂无符合条件的项目</div>}
    {active && <Modal title={active} close={()=>show('')}>
      {viral && current ? current.list.map(t=><button type="button" className="projectRow" key={t.id} onClick={()=>open(t)}>{t.name}<small>{status(t)}</small></button>) :
        active==='创建短剧项目'? <>
          <label>项目名称<input maxLength={36} value={name} onChange={e=>rename(e.target.value)} /></label>
          <div className="row end"><button type="button" className="primary" disabled={!name.trim() || shorts.some(d=>d.name===name.trim())} onClick={()=>{
            add({name:name.trim(),cover:'./poster-43.webp',state:'未开始'});show('');rename('');setFilter('全部状态');
          }}>创建项目</button></div></>:<><img className="dramaPreview" src={shorts.find(s=>s.name===active)?.cover} alt="项目封面" /><p>短剧创作 · {shorts.find(s=>s.name===active)?.state}</p></>}
    </Modal>}
  </main>;
}

function ProductForm({item,save,close}:{item:Product;save:(p:Product)=>void;close:()=>void}) {
  const [draft,set] = useState(() => ({
    ...item, skus: item.skus.map(sku => ({ ...sku, editId: crypto.randomUUID() })),
  }));
  const [selected,select] = useState(0);
  const sku = draft.skus[selected];
  const valid = draft.name.trim() && draft.skus.every(s=>s.name.trim() && s.images.every(Boolean)) &&
    new Set(draft.skus.map(s=>s.name.trim())).size===draft.skus.length;
  const update = (patch:Partial<typeof sku>)=>set({...draft,skus:draft.skus.map((s,i)=>i===selected?{...s,...patch}:s)});
  return <Modal title={item.name?'编辑产品':'添加产品'} close={close}>
    <label>产品名称<input value={draft.name} maxLength={35} onChange={e=>set({...draft,name:e.target.value})}/></label>
    <label>产品介绍<textarea value={draft.description} rows={2} onChange={e=>set({...draft,description:e.target.value})}/></label>
    <div className="swatches">
      {draft.skus.map((s,i)=><button type="button" key={s.editId} aria-pressed={selected===i} onClick={()=>select(i)}>{i?s.name||`SKU ${i}`:'主款'}</button>)}
      <button type="button" onClick={()=>{select(draft.skus.length);set({...draft,skus:[...draft.skus,{editId:crypto.randomUUID(),name:'',color:'#9ab9d1',images:['','','']}]});}}><PlusOutlined />新增 SKU</button>
    </div>
    <div className="row variantInput">
      <input type="color" aria-label="款式颜色" value={sku.color} onChange={e=>update({color:e.target.value})} />
      <input placeholder="款式名称" maxLength={14} value={sku.name} onChange={e=>update({name:e.target.value})}/>
      {selected>=item.skus.length && <button type="button" title="移除新增款式" onClick={()=>{set({...draft,skus:draft.skus.filter((_,i)=>i!==selected)});select(0);}}><CloseOutlined /></button>}
    </div>
    <label>款式介绍<input value={sku.description || ''} onChange={e=>update({description:e.target.value})}/></label>
    <div className="uploadViews" key={selected}>{views.map((v,i)=><label key={v}>
      {sku.images[i]?<img src={sku.images[i]} alt={v}/>:<CameraOutlined />}{v}
      <input type="file" accept="image/*" hidden onChange={e=>{
        const file=e.target.files?.[0];
        if(file?.type.startsWith('image/')) update({images:sku.images.map((img,j)=>j===i?URL.createObjectURL(file):img)});
      }}/></label>)}</div>
    <p className="hint">本地预览 · 仅本次会话保留，未上传 COS</p>
    <div className="row end"><button type="button" className="secondary" onClick={close}>取消</button>
      <button type="button" className="primary" disabled={!valid} onClick={()=>save({...draft,name:draft.name.trim(),skus:draft.skus.map(({editId,...sku})=>sku)})}>保存产品</button></div>
  </Modal>;
}

export function Products({products,save,onUseProduct,team}:{products:Product[];save:(p:Product)=>void;onUseProduct:(s:Selection)=>void;team:string}) {
  const [query,search]=useState('');
  const [current,show]=useState<Product>();
  const [edit,form]=useState<Product>();
  const [variant,select]=useState(0);
  const [angle,view]=useState(0);
  const filtered=products.filter(p=>[p.name,...p.skus.map(s=>s.name)].some(n=>n.includes(query.trim())));
  const sku=current?.skus[variant];
  return <main className="shelf">
    <div className="shelfHead">
      <div><h2>产品库</h2><small>{team} · {filtered.length} 款产品</small></div>
      <div className="row actions"><div className="search row"><SearchOutlined/><input aria-label="搜索产品" type="search" placeholder="搜索产品或 SKU" value={query} onChange={e=>search(e.target.value)} /></div>
        <button type="button" className="primary" onClick={()=>form({id:Date.now(),name:'',description:'',skus:[{name:'主款',color:'#67ede0',images:['','','']}]})}><PlusOutlined />添加产品</button>
      </div>
    </div>
    <div className="projectGrid inventory">{filtered.map(p=><button type="button" key={p.id} className="projectCard" onClick={()=>{show(p);select(0);view(0);}}>
      <div className="visual"><img src={p.skus[0].images[0]} alt={p.name}/><small>{p.skus.length} SKU</small></div>
      <div className="meta"><h3>{p.name}</h3><small>{p.description}</small>
        <div className="row dots">{p.skus.slice(0,7).map(s=><i key={s.name} style={{background:s.color}}/>)}<ArrowRightOutlined/></div>
      </div></button>)}</div>
    {!filtered.length && <div className="empty">暂无产品</div>}
    {edit ? <ProductForm item={edit} close={()=>form(undefined)} save={p=>{save(p);show(p);select(0);view(0);form(undefined);search('');}}/> :
      current && sku && <Modal title="产品详情" close={()=>show(undefined)}>
        <div className="productDetail">
          <div><img className="productHero" key={sku.images[angle]} src={sku.images[angle]} alt={views[angle]} />
            <div className="angles" key={variant}>{sku.images.map((img,i)=><button type="button" key={views[i]} aria-pressed={angle===i} onClick={()=>view(i)}><img alt="" src={img}/>{views[i]}</button>)}</div>
          </div>
          <div><h2>{current.name}</h2><p>{current.description}</p><small>款式选择 · {current.skus.length} SKU</small>
            <div className="swatches">{current.skus.map((s,i)=><button type="button" key={s.name} aria-pressed={variant===i} onClick={()=>select(i)}><i style={{background:s.color}}/>{s.name}{!i && ' · 主款'}</button>)}</div>
            {sku.description && <p>{sku.description}</p>}
            <div className="row"><button type="button" className="secondary" onClick={()=>form(current)}><EditOutlined />编辑产品</button>
              <button type="button" className="primary" onClick={()=>onUseProduct({product:current,variant})}><ShoppingOutlined />用于复刻</button></div>
          </div>
        </div>
      </Modal>}
  </main>;
}
