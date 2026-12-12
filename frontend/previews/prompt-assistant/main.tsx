import { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { ArrowLeftOutlined, ArrowUpOutlined, CheckOutlined, ClockCircleOutlined, CloseOutlined, CommentOutlined, FileTextOutlined, ReloadOutlined, UndoOutlined, VideoCameraOutlined } from '@ant-design/icons';
import { applyCandidate, makeCandidate } from './state.mjs';
import './style.css';

const original = `分镜场景设定在： @酒店化妆间 / 默认场景  @酒店侧廊 / 默认场景

时间：日，门口；紧接前条，末尾切黑。
灯光：门口保持化妆间与侧廊原有光线，末镜直接切为纯黑，不渐暗。

镜头1 3s
[站位] @许知夏 在敞开门槛画左，@周承安 在门外画右，两人相距约一米。
[动作] 从许知夏肩后看周承安的中近景，他放低持手机的右手，询问她为何出来。
[表演] 周承安自然开口，收住挂断时的仓促，试图维持平常神态。
[运镜] 固定过肩中近景，延续既定左右关系。
[声音] 周承安：新娘出来干什么？

镜头2 4s
[动作] 许知夏站门槛画左，左手握存折和手机，右手已离门板，门保持打开。
[表演] 自然开口，语气压稳，在问句落点目光不退。
[运镜] 缓慢推进至头肩近景，强化问题落点。
[声音] 许知夏：我妈的钱，付给了谁？

镜头3 3s
[动作] 周承安握紧手机，短暂停顿，没有回答。
[运镜] 保持近景，末尾直接切黑。`;
const initial = [1, 2, 3].map(id => ({ id, duration: 10, prompt: id === 1 ? original : `分镜${id}\n场景：酒店侧廊\n@许知夏 与 @周承安 保持对视。\n镜头1 5s：固定中景，延续上一条人物位置。\n镜头2 5s：反应近景，保留安静的停顿。` }));
const modes = ['匹配时长', '调整运镜', '增强氛围', '精简纠错'];
function App() {
  const [boards, setBoards] = useState(initial);
  const [active, setActive] = useState(1);
  const board = boards.find(item => item.id === active)!;
  const [open, setOpen] = useState(true);
  const [mode, setMode] = useState('匹配时长');
  const [target, setTarget] = useState(12);
  const [request, setRequest] = useState('');
  const [candidate, setCandidate] = useState<any>(null);
  const [previous, setPrevious] = useState<any>(null);
  const [busy, setBusy] = useState(false);
  const [sync, setSync] = useState(true);
  const [diff, setDiff] = useState(false);
  const [notice, setNotice] = useState('');
  const [sent, setSent] = useState('');
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const input = useRef<HTMLTextAreaElement>(null);
  const opener = useRef<HTMLButtonElement>(null);
  const cancel = () => { if (timer.current) clearTimeout(timer.current); setBusy(false); };
  useEffect(() => () => { if (timer.current) clearTimeout(timer.current); }, []);
  const update = (next: typeof board) => setBoards(items => items.map(item => item.id === next.id ? next : item));
  const close = () => { setOpen(false); opener.current?.focus(); };
  const switchBoard = (id: number) => { cancel(); setActive(id); setCandidate(null); setPrevious(null); setSent(''); setNotice(''); setRequest(''); };
  const generate = () => {
    try {
      const next = makeCandidate(board, mode, target);
      setNotice(''); setCandidate(null); setSent(request.trim() || mode); setBusy(true);
      timer.current = setTimeout(() => { setCandidate(next); setBusy(false); setDiff(false); }, 900);
    } catch (error) { setNotice((error as Error).message); }
  };
  const apply = () => {
    try { const result = applyCandidate(board, candidate, sync); update(result.board); setPrevious(result.previous); setCandidate(null); setNotice('已应用到本地草稿'); }
    catch (error) { setNotice((error as Error).message); }
  };
  return <div className="preview-shell">
    <header className="topbar"><strong>蚂蚁短剧</strong><span className="crumb">项目 / 制作工作台 / 分镜</span><span className="preview-badge">本地交互预览 · 模拟 AI</span></header>
    <div className="projectbar"><div><span className="eyebrow">制作工作台</span><h1>酒店门口的质问 <small>第 01 集</small></h1></div><span className="safe">仅本地草稿 · 不写入服务器</span></div>
    <div className="workspace-tabs"><span>剧本原文</span><span>资产设定</span><strong>分镜制作</strong><span>视频工作台</span></div>
    <div className={`workspace ${open ? 'assistant-open' : ''}`}>
      <nav className="board-nav" aria-label="分镜列表"><h2>分镜 <span>03</span></h2>{boards.map(item => <button type="button" key={item.id} className={item.id === active ? 'selected' : ''} onClick={() => switchBoard(item.id)} aria-current={item.id === active ? 'true' : undefined}><VideoCameraOutlined /><span>分镜 0{item.id}<small>{item.duration}s · 待生成</small></span></button>)}</nav>
      <main className="editor-area"><div className="section-title"><h2>分镜 0{active}</h2><span className="muted">草稿</span><button ref={opener} type="button" className="ai-trigger" aria-expanded={open} onClick={() => { setOpen(true); setTimeout(() => input.current?.focus(), 0); }}><CommentOutlined /> AI 优化提示词</button></div>
        <details className="source"><summary>分镜原文</summary><p>许知夏拿着存折走到门口，质问周承安母亲的钱去了哪里。周承安收起手机，试图掩饰慌乱。</p></details>
        <div className="assets"><span>已引用</span><span className="mention">@ 许知夏</span><span className="mention">@ 周承安</span><span className="mention scene">@ 酒店侧廊</span><span className="mention scene">@ 存折</span></div>
        <div className="prompt-tool"><div className="prompt-label"><label htmlFor="prompt">分镜视频提示词</label><span>2 角色 · 1 场景 · 1 道具</span></div><textarea id="prompt" value={board.prompt} onChange={event => update({ ...board, prompt: event.target.value })} spellCheck={false}/><div className="generation"><span>Seedance 2.5 Flash</span><label><input aria-label="视频生成时长" type="number" min={4} max={15} value={board.duration} onChange={event => { const value = Number(event.target.value); if (Number.isInteger(value) && value >= 4 && value <= 15) update({ ...board, duration: value }); }}/> 秒</label><span>720p</span><button type="button" disabled title="本地预览不生成视频"><VideoCameraOutlined /> 生成视频</button></div></div>
        <div className="editor-footer"><span><CheckOutlined /> 素材引用保留</span>{previous && <button type="button" onClick={() => { update(previous); setPrevious(null); setNotice('已撤销本次修改'); }}><UndoOutlined /> 撤销本次修改</button>}</div>
      </main>
      {open && <aside className="assistant" aria-label="提示词优化助手" onKeyDown={event => { if (event.key === 'Escape') close(); }}><header><div><CommentOutlined /><strong>提示词优化</strong><span>分镜 0{active}</span></div><button type="button" className="icon-button" title="关闭助手" aria-label="关闭助手" onClick={close}><CloseOutlined /></button></header>
        <div className="assistant-body"><div className="assistant-intro"><span className="assistant-mark"><CommentOutlined /></span><h2>让每个镜头更准确</h2><p>分镜 0{active} <span>·</span> {board.duration} 秒 <span>·</span> Seedance 2.5 Flash</p></div>
          <div className="quick-actions">{modes.map(item => <button type="button" disabled={busy} key={item} aria-pressed={mode === item} className={mode === item ? 'chosen' : ''} onClick={() => setMode(item)}>{item === '匹配时长' ? <ClockCircleOutlined /> : item === '调整运镜' ? <VideoCameraOutlined /> : item === '精简纠错' ? <FileTextOutlined /> : <CommentOutlined />}{item}</button>)}</div>
          {mode === '匹配时长' && <label className="target">目标视频时长 <span><input aria-label="目标视频时长" type="number" min={4} max={15} value={target} onChange={event => setTarget(Number(event.target.value))}/> 秒</span></label>}
          {sent && <div className="user-message">{sent}</div>}
          {busy && <div role="status" className="loading">正在准备演示候选… <button type="button" onClick={cancel}>停止</button></div>}
          {candidate && <section className="result"><div className="result-heading"><CheckOutlined /><strong>候选已就绪</strong><span>演示结果</span></div><p>{candidate.mode}：保留原文，在末尾补充镜头执行建议。</p><div className="duration-summary">生成时长 <strong>{board.duration}s {candidate.duration !== board.duration ? `→ ${candidate.duration}s` : '· 保持不变'}</strong></div><button type="button" className="diff-toggle" onClick={() => setDiff(!diff)}>{diff ? '收起差异' : '查看差异'}</button>{diff && <div className="diff"><span>原文保持不变，新增：</span><pre>{candidate.prompt.slice(candidate.source.length)}</pre></div>}<label className="sync"><input type="checkbox" checked={sync} onChange={event => setSync(event.target.checked)}/> 同步视频生成时长</label>{!sync && candidate.duration !== board.duration && <p className="warning">提示词目标与生成时长将不一致。</p>}<div className="result-actions"><button type="button" onClick={() => { setCandidate(null); input.current?.focus(); }}><ReloadOutlined /> 继续调整</button><button type="button" className="primary" onClick={apply}><CheckOutlined /> 应用到草稿</button></div></section>}
          {notice && <p className="notice" role="status">{notice}</p>}
        </div>
        <div className="composer"><div className="context-tags"><details><summary>分镜原文</summary><p>许知夏在酒店门口质问周承安，双方保持对视。</p></details><details><summary>当前提示词</summary><pre>{board.prompt}</pre></details><details><summary>已引用素材 · 4</summary><p>许知夏、周承安、酒店侧廊、存折</p></details></div><label htmlFor="request">优化要求</label><textarea ref={input} id="request" placeholder="例如：对白不变，增加质问后的停顿" value={request} onChange={event => setRequest(event.target.value)}/><div className="composer-bottom"><span>固定演示候选 · 未接入模型</span><button type="button" className="primary icon-button" disabled={busy} aria-label="发送优化要求" title="发送优化要求" onClick={generate}><ArrowUpOutlined /></button></div></div>
      </aside>}
    </div>
  </div>;
}
createRoot(document.getElementById('root')!).render(<App />);
