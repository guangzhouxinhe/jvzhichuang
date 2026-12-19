import { useEffect, useRef, useState, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import {
  AppstoreOutlined, ArrowRightOutlined, BellOutlined, CloseOutlined, CloudUploadOutlined,
  DownOutlined, DownloadOutlined, GoldOutlined, LinkOutlined, MenuOutlined, ShoppingOutlined,
  PlayCircleFilled, RightOutlined, SearchOutlined, ThunderboltFilled, UnorderedListOutlined,
} from '@ant-design/icons';
import FlowIcon from '../../src/pages/short-drama-creation/FlowIcon';
import { attachTide } from '../../src/pages/short-drama-creation/tide';
import { catalog, defaults, example, media, platforms, status, time, type Selection, type Task } from './demo';
import { dramas, Models, Platform, Products, Projects } from './library';
import { Workspace } from './workspace';

const groups = [
  { title: '创作', items: ['短剧创作', '自由创作', '视频拆剧', '剧本审核', '爆款复刻'],
    icons: ['drama', 'free', 'video', 'review', 'spark'] },
  { title: '我的', items: ['项目列表', '产品库', '资产库', '任务中心'], icons: ['projects', 'assets', 'assets', 'tasks'] },
] as const;

function Tide() {
  const ref = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const reduced = matchMedia('(prefers-reduced-motion: reduce)');
    const wave = attachTide(ref.current!);
    const sync = () => wave?.play(!reduced.matches);
    sync();
    reduced.addEventListener('change', sync);
    return () => { reduced.removeEventListener('change', sync); wave?.dispose(); };
  }, []);
  return <div className="tide" aria-hidden="true"><canvas ref={ref} /></div>;
}

const pages = ['爆款复刻','项目列表','产品库'];
const teams = ['新禾','云帆'];
function Sidebar({ page,go,team,switchTeam }: { page:string;go:(p:string)=>void;team:number;switchTeam:(n:number)=>void }) {
  const [collapsed, collapse] = useState(false);
  const [mobile, show] = useState(false);
  return <>
    <div className="mobile"><button type="button" title="打开菜单" onClick={() => show(true)}><MenuOutlined /></button>
      <img src="./logo.png" alt="" />剧小助</div>
    {mobile && <button type="button" className="scrim" aria-label="关闭菜单" onClick={() => show(false)} />}
    <aside className={`${collapsed ? 'collapsed' : ''} ${mobile ? 'open' : ''}`}>
      <div className="logo"><img src="./logo.png" alt="" /><b>剧小助</b></div>
      <div className="tenant"><i>{teams[team][0]}</i><span>{teams[team]}</span><DownOutlined />
        <select aria-label="切换演示团队" value={team} onChange={e=>{switchTeam(+e.target.value);show(false);}}>
          {teams.map((s,i)=><option value={i} key={s}>{s}</option>)}</select></div>
      <nav>{groups.map(group => <section key={group.title}>
        <small>{group.title}</small>
        {group.items.map((label, i) => {
          const active = label === page;
          return <button type="button" key={label} disabled={!pages.includes(label)} title={label} className={active ? 'active' : ''}
            onClick={() => { go(label); show(false); }}>{label==='产品库'?<ShoppingOutlined className="shop"/>:<FlowIcon name={group.icons[i]} />}<span>{label}</span></button>;
        })}
      </section>)}<hr />
        <button type="button" disabled><FlowIcon name="admin" /><span>管理</span><DownOutlined /></button>
        <button type="button" disabled><FlowIcon name="business" /><span>商业</span><DownOutlined /></button>
      </nav>
      <div className="profile"><div className="row"><GoldOutlined /> 12,680 积分</div>
        <div className="row"><i>{teams[team][1]}</i><span>{teams[team]}创作组</span></div></div>
    </aside>
    <div className="bar row"><button type="button" className="icon" title="切换侧栏" onClick={() => collapse(!collapsed)}><FlowIcon name="menu" /></button>
      {page===pages[0]?'创作':'我的'} <RightOutlined /><button type="button" onClick={()=>go(page)}>{page}</button>
      <small>设计预览</small><DownloadOutlined /><BellOutlined />
    </div>
  </>;
}

export function Modal({ title, children, close }: { title: string; children: ReactNode; close: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => { dialog.current?.showModal(); }, []);
  return <dialog ref={dialog} onCancel={close} aria-label={title}>
    <div className="row between"><h2>{title}</h2><button type="button" className="icon" title="关闭" onClick={close}><CloseOutlined /></button></div>
    {children}
  </dialog>;
}

function Import({ file, close, start, link,platform,projects,models }: {
  file?: File; close: () => void; start: (task: Task) => void; link: string; platform:string;projects:string[];models:string[];
}) {
  const [project, select] = useState('');
  const [name, rename] = useState(file?.name.replace(/\.[^.]+$/, '') || (link ? `${platform}视频复刻` : '听见夏天 · 复刻版'));
  const [agree, accept] = useState(!file && !link);
  const [progress, set] = useState(0);
  const [video] = useState(() => file && URL.createObjectURL(file));
  const [duration, setDuration] = useState(video ? 0 : 18);
  useEffect(() => {
    if (!progress) return;
    if (progress >= 100) {
      const task = example();
      if (video) {
        task.shots = task.shots.slice(0, Math.min(6, duration)).map((s, i) => ({
          ...s, end: Math.round(duration * (i + 1) / Math.min(6, duration)),
          title: `画面 ${i + 1}`, observation: '本地视频 · 模拟分镜', prompt: `${s.size}，${s.move}。`, line: '',
        }));
      }
      start({ ...task, id: Date.now(), video, name: name.trim(), project: project || name.trim(), models,platform:link?platform:video?'本地上传':'样片' });
      return;
    }
    const timer = setTimeout(() => set(progress + 5), 95);
    return () => clearTimeout(timer);
  }, [progress]);
  return <Modal title={progress ? '正在拆解视频' : '新建复刻'} close={() => {
    if (video) URL.revokeObjectURL(video);
    close();
  }}>
    <div className={`sample ${progress ? 'scanning' : ''}`}>
      {video ? <video src={video} muted controls onLoadedMetadata={e => setDuration(Math.ceil(e.currentTarget.duration))}
        onError={() => setDuration(-1)} /> : <img alt="耳机广告样片" src={media('s3')} />}
    </div>
    {progress ? <>
      <div className="row between"><b>{progress < 35 ? '识别场景与主体' : progress < 75 ? '提取镜头节奏' : '整理分镜草稿'}</b>{progress}%</div>
      <progress value={progress} max="100" />
    </> : <>
      <label>复刻名称<input value={name} onChange={e => rename(e.target.value)} maxLength={45} /></label>
      <label>目标项目<select value={project} onChange={e => select(e.target.value)}>
        <option value="">创建同名复刻项目</option>
        {projects.map(p => <option key={p}>{p}</option>)}</select></label>
      {!project && projects.includes(name.trim()) && <small className="warn">已有同名项目，请选择已有项目或修改名称。</small>}
      <p className="hint">{models.join(' · ')}</p>
      <label className="row consent"><input type="checkbox" checked={agree} onChange={e => accept(e.target.checked)} />我拥有该视频的使用权限</label>
      <p className="hint">{duration < 0 ? '视频无法播放，请更换文件。' : link ? '链接解析暂未接入，将使用耳机样片演示。' : '本地演示，模拟分析，不上传、不扣费。'}</p>
      <div className="row between"><span>预计 {Math.max(duration, 0) * 2} 积分</span>
        <button type="button" className="primary" disabled={!agree || !name.trim() || (!project && projects.includes(name.trim())) || duration <= 0 || !Number.isFinite(duration)} onClick={() => set(5)}>
          <ThunderboltFilled />开始分析</button></div>
    </>}
  </Modal>;
}

type Props = { tasks: Task[]; open: (task: Task) => void; selection?:Selection;clear:()=>void };
function Home({ tasks, open, selection,clear }: Props) {
  const [platform,changePlatform]=useState(platforms[0]);
  const [models,setModels]=useState(defaults);
  const [query, search] = useState('');
  const [list, setList] = useState(false);
  const [filter, filterBy] = useState('全部');
  const [link, setLink] = useState('');
  const [error, warn] = useState('');
  const [source, prepare] = useState<{ file?: File; link: string }>();
  const upload = useRef<HTMLInputElement>(null);
  const filtered = tasks.filter(task => task.name.includes(query.trim()) &&
    (filter === '全部' || filter === status(task) || (filter === '进行中' && status(task).startsWith('待'))));
  const sample = () => prepare({ link: '' });
  function local(file?: File) {
    if (!file) return;
    if (!file.type.startsWith('video/')) return warn('请选择视频文件');
    warn('');
    prepare({ file, link: '' });
  }
  function submit() {
    if (!link.trim()) return upload.current?.click();
    const urls = link.match(/https?:\/\/[^\s]+/gi);
    if (urls?.length !== 1 || !URL.canParse(urls[0]) || !urls[0].startsWith('https://')) {
      return warn(`请粘贴一条${platform} HTTPS 分享链接，或上传本地视频。`);
    }
    prepare({ link });
  }
  return <main className="home">
    <div className="hero" onDragOver={e => e.preventDefault()} onDrop={e => { e.preventDefault(); local(e.dataTransfer.files[0]); }}>
      <Tide />
      <div className="wide heroInner">
        <div className="compose">
          <h1>爆款视频<span>复刻</span><em aria-hidden="true">✦</em></h1>
          <div className="row path">导入视频 <RightOutlined /> AI 拆分镜头 <RightOutlined /> 替换素材 <RightOutlined /> 生成视频</div>
          <div className="composer">
            <div className="row"><Platform value={platform} change={p=>{changePlatform(p);warn('');}}/><LinkOutlined />
              <input aria-label="分享链接" placeholder="粘贴分享链接或分享文案" value={link}
                onChange={e => { setLink(e.target.value); warn(''); }} onKeyDown={e => { if (e.key === 'Enter') submit(); }} />
            </div>
            {selection && <button type="button" className="selectedProduct" title="移除已选产品" onClick={clear}><img alt="" src={selection.product.skus[selection.variant].images[0]}/>{selection.product.name} · {selection.product.skus[selection.variant].name}<CloseOutlined/></button>}
            <div className="row between sourceTools">
              <input type="file" hidden ref={upload} accept="video/*" onChange={e => { local(e.target.files?.[0]); e.target.value = ''; }} />
              <button type="button" className="upload" onClick={() => upload.current?.click()}><CloudUploadOutlined />本地上传</button>
              <Models value={models} change={setModels}/>
              <button type="button" className="primary" onClick={submit}>开始复刻<ArrowRightOutlined /></button>
            </div>
          </div>
          <div className="row try">{error ? <span role="alert">{error}</span> : <>
            <span>没有参考视频？</span><button type="button" onClick={sample}><PlayCircleFilled />用样片体验</button>
          </>}</div>
        </div>
        <button type="button" className="duo" aria-label="查看样片对比" onClick={() => open({ ...example(), id: Date.now(), stage: 3,
          name: '听见夏天 · 成片示例', shots: example().shots.map(s => ({ ...s, result: '已完成' })) })}>
          <span><img src={media('s0')} alt="橙色耳机原片" /><b>参考原片</b></span>
          <span><img src={media('v0')} alt="紫色耳机复刻" /><b>复刻效果</b></span>
          <i><ArrowRightOutlined /></i>
        </button>
      </div>
    </div>
    <div className="wide history">
      <div className="row between toolbar"><h2>我的复刻 <small>{tasks.length}</small></h2>
        <div className="tabs">{['全部', '进行中', '已完成', '部分失败'].map(t => <button type="button" key={t} aria-pressed={t === filter} onClick={() => filterBy(t)}>{t}</button>)}</div>
        <div className="row tools"><div className="row search"><SearchOutlined /><input type="search" placeholder="搜索复刻名称" aria-label="搜索复刻名称" value={query} onChange={e => search(e.target.value)} /></div>
          <div className="switch"><button type="button" title="网格" aria-pressed={!list} onClick={() => setList(false)}><AppstoreOutlined /></button>
            <button type="button" title="列表" aria-pressed={list} onClick={() => setList(true)}><UnorderedListOutlined /></button></div></div>
      </div>
      <div className={`tasks ${list ? 'list' : ''}`}>
        {filtered.map(task => <button type="button" key={task.id} className="task" onClick={() => open(task)}>
          <div className="cover">
            {task.video ? <video muted src={task.video} /> : <img src={task.cover} alt="" />}
            <span data-state={status(task)}>{status(task)}</span>
            <small>{time(task.shots[task.shots.length - 1].end)}</small><PlayCircleFilled />
          </div>
          <div className="info"><h3>{task.name}</h3><div className="row">{task.shots.length} 个镜头 <i />{task.date}</div></div>
          <span className="resume">{status(task) === '已完成' ? '查看成片' : status(task) === '部分失败' ? '处理失败' : ['','继续编辑','继续替换','继续生成'][task.stage]}<RightOutlined /></span>
        </button>)}
      </div>
      {!filtered.length && <div className="empty">没有匹配的复刻任务 <button type="button" onClick={() => { search(''); filterBy('全部'); }}>清除筛选</button></div>}
    </div>
    {source && <Import {...source} platform={platform} models={models} projects={[...new Set(tasks.map(t=>t.project))]} close={() => prepare(undefined)} start={task=>{
      if(selection){
        task.product=selection.product.name;
        task.skus=selection.product.skus;
        task.shots=task.shots.map(s=>({...s,sku:selection.variant}));
        task.stage=2;
      }
      open(task);
    }} />}
  </main>;
}

function App() {
  const [team,switchTeam]=useState(0);
  const [spaces,setSpaces]=useState(()=>[
    {tasks:[0,1,2,3].map(example),products:catalog(),shorts:dramas},
    {tasks:[] as Task[],products:catalog().slice(-1),shorts:dramas.slice(-2)},
  ]);
  const space=spaces[team];
  const {tasks,products,shorts}=space;
  const save=(patch:Partial<typeof space>)=>setSpaces(prev=>prev.map((s,i)=>i===team?{...s,...patch}:s));
  const [page,navigate]=useState(pages[1]);
  const [viral,toggle]=useState(true);
  const [selection,pick]=useState<Selection>();
  const [current, select] = useState<number>();
  const task = tasks.find(t => t.id === current);
  const go = (next:string) => { select(undefined);pick(undefined);navigate(next);window.scrollTo(0,0); };
  const home = () => go(page);
  function update(next: Task) {
    save({tasks:[{ ...next, date: '刚刚' }, ...tasks.filter(t => t.id !== next.id)]});
    select(next.id);
  }
  const open=(t:Task)=>{update(t);window.scrollTo(0,0);};
  return task ? <Workspace task={task} update={update} home={home} /> :
    <><Sidebar page={page} go={go} team={team} switchTeam={i=>{go(page);switchTeam(i);}}/>
      <div key={team}>
        {page===pages[0]?<Home tasks={tasks} open={open} selection={selection} clear={()=>pick(undefined)}/>:
          page===pages[1]?<Projects tasks={tasks} open={open} create={()=>go(pages[0])} shorts={shorts} add={d=>save({shorts:[d,...shorts]})} viral={viral} toggle={toggle}/>:
          <Products team={teams[team]} products={products} save={p=>save({products:[p,...products.filter(v=>v.id!==p.id)]})}
            onUseProduct={s=>{go(pages[0]);pick(s);}}/>}
      </div>
    </>;
}
createRoot(document.getElementById('root')!).render(<App />);
