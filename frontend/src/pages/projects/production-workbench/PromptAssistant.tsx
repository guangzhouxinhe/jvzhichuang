import { createContext, useContext, useEffect, useRef, useState, type ComponentProps, type ReactNode } from 'react';
import { ArrowUpOutlined, CloseOutlined, DownOutlined, ReloadOutlined, UndoOutlined } from '@ant-design/icons';
import { Select } from 'antd';
import { request } from '@umijs/max';
import type { StoryboardAssetReference, StoryboardPromptDocument, StoryboardPromptNode } from './service';
import { decodePrompt, promptLength, type PromptRange, rebindPrompt, replacePromptRange, slicePrompt } from './prompt-assistant-document';
import MaterialPromptEditor from './MaterialPromptEditor';
import { refreshPoints } from '@/utils/point-refresh';
import './prompt-assistant.css';

type Target = {
  id: number; shotNo: number; videoModelId?: number; textModelId?: number; selection?: PromptRange; canEdit?: boolean;
  editVersion?: () => string | undefined;
  bindings?: () => StoryboardAssetReference[] | undefined;
  read: () => StoryboardPromptDocument;
  prepare?: (document: StoryboardPromptDocument) => StoryboardPromptDocument;
  apply: (document: StoryboardPromptDocument) => Promise<unknown>;
  editor?: Pick<ComponentProps<typeof MaterialPromptEditor>, 'characters' | 'assetReferences' | 'referenceThumbnails' | 'referenceOriginals' | 'renderReferencePicker'>;
};
type Options = { models: { id: number; name: string }[]; defaultModelId?: number };
type Payload = { modelId: number; videoModelId?: number; document: StoryboardPromptDocument;
  instruction: string; parentId?: number; selection?: PromptRange };
const kinds = { DRAFT: '优化草稿', APPLY: '应用', UNDO: '撤销', CONFIRM: '确认', RESTORE: '恢复' };
type Action = Exclude<keyof typeof kinds, 'DRAFT'>;
type Version = { id: number; parentId?: number; instruction: string; author: string; createdAt: string;
  document: StoryboardPromptDocument; initial: StoryboardPromptDocument; kind: keyof typeof kinds;
  ranges: PromptRange[]; notes: string[]; requirements: string[];
  questions: { question: string; start?: number; end?: number; options: { label: string; node?: StoryboardPromptNode }[] }[] };
type Session = { instruction: string; modelId?: number; sent?: string; modelName?: string;
  busy?: boolean; saving?: boolean; error?: string; candidate?: StoryboardPromptDocument; snapshot?: string;
  version?: Version; ranges?: PromptRange[]; selection?: PromptRange; full?: boolean; answers?: Record<number, number>;
  undo?: StoryboardPromptDocument; applied?: boolean; executionId?: number; key?: string; payload?: Payload };
const initial = (): Session => ({ instruction: '' });
const snapshotOf = (target: Target, document = target.read()) => JSON.stringify([target.editVersion?.(), document]);
const resizeSelection = (range: PromptRange | undefined, previous: StoryboardPromptDocument, next: StoryboardPromptDocument) =>
  range && { start: range.start, end: range.end + promptLength(next.nodes) - promptLength(previous.nodes) };
const stale = '提示词已修改，未覆盖新内容。请基于最新内容重新优化。';
const emptyThumbnails = new Map<string, string>();
const noop = () => {};
const Context = createContext<(target: Target) => void>(() => {});
export const usePromptAssistant = () => useContext(Context);

export function PromptAssistantProvider({ projectId, children }: { projectId: number; children: ReactNode }) {
  const [target, setTarget] = useState<Target & { selectedDocument?: string }>();
  const [historyOpen, setHistoryOpen] = useState(false);
  const [history, setHistory] = useState<Version[]>();
  const [comparison, setComparison] = useState<Version>();
  const [historyError, setHistoryError] = useState(false);
  const [open, setOpen] = useState(false);
  const [options, setOptions] = useState<Options>();
  const [sessions, setSessions] = useState<Record<number, Session>>({});
  const alive = useRef(true);
  const pending = useRef(new Set<number>());
  const trigger = useRef<HTMLElement | null>(null);
  const input = useRef<HTMLTextAreaElement>(null);
  const activeProject = useRef(projectId);
  activeProject.current = projectId;
  const session = target ? sessions[target.id] || initial() : initial();
  const editable = target && target.canEdit !== false;
  const locked = session.busy || session.saving || Boolean(session.key);
  const { candidate, version, ranges, selection } = session;
  const update = (values: Partial<Session>) => target && patch(target.id, values);
  const patch = (id: number, values: Partial<Session>) => setSessions(previous => ({ ...previous,
    [id]: { ...(previous[id] || initial()), ...values } }));
  const endpoint = (id: number) => `/api/projects/${projectId}/storyboards/${id}/prompt-optimization`;
  const close = () => { setOpen(false); trigger.current?.focus(); };
  useEffect(() => { alive.current = true; return () => { alive.current = false; }; }, []);
  useEffect(() => { setOpen(false); setTarget(undefined); setSessions({}); setOptions(undefined); }, [projectId]);
  useEffect(() => {
    if (!open || !target || !editable) return;
    const id = target.id;
    let current = true;
    setOptions(undefined);
    request<{ data: Options }>(`${endpoint(id)}/options`).then(response => {
      if (!current) return;
      setOptions(response.data);
      setSessions(previous => ({ ...previous, [id]: { ...(previous[id] || initial()),
        modelId: previous[id]?.modelId ?? target.textModelId ?? response.data.defaultModelId } }));
    }).catch(() => { if (current) patch(id, { error: '文本模型加载失败，请关闭后重试。' }); });
    input.current?.focus();
    return () => { current = false; };
  }, [open, target?.id, projectId, editable]);
  useEffect(() => {
    if (!open || !target || !historyOpen) return;
    let active = true;
    setHistory(undefined); setHistoryError(false); setComparison(undefined);
    request<{ data: Version[] }>(`${endpoint(target.id)}/history`).then(response => {
      if (active) setHistory(response.data);
    }).catch(() => { if (active) setHistoryError(true); });
    return () => { active = false; };
  }, [open, target?.id, projectId, historyOpen]);
  useEffect(() => {
    if (!open) return;
    const onEscape = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !event.defaultPrevented) close();
    };
    window.addEventListener('keydown', onEscape);
    return () => window.removeEventListener('keydown', onEscape);
  }, [open]);

  const send = async (retry = false) => {
    if (!target || !editable || session.busy || pending.current.has(target.id) || !session.modelId || !session.instruction.trim()) return;
    if (!retry && session.instruction.trim() === '重新来' && version && !session.applied) {
      reset(version.initial);
      return;
    }
    const captured = target;
    pending.current.add(captured.id);
    const project = projectId;
    const valid = () => alive.current && activeProject.current === project;
    const document = captured.read();
    const snapshot = (candidate || retry ? session.snapshot : undefined) ?? snapshotOf(captured, document);
    if (selection && !candidate && !retry && captured.selectedDocument !== JSON.stringify(document)) {
      pending.current.delete(captured.id);
      update({ error: stale });
      return;
    }
    if (!retry && snapshot !== snapshotOf(captured, document)) {
      pending.current.delete(captured.id);
      update({ error: stale });
      return;
    }
    const submitted = session.applied || !candidate ? (selection ? document : captured.prepare?.(document) ?? document) : candidate;
    const key = retry && session.key ? session.key : crypto.randomUUID();
    const payload = retry && session.payload ? session.payload : { modelId: session.modelId,
      document: submitted, instruction: session.instruction, videoModelId: captured.videoModelId,
      selection, parentId: session.applied ? undefined : version?.id };
    patch(captured.id, { busy: true, error: undefined, snapshot, key, payload,
      sent: payload.instruction,
      executionId: retry ? session.executionId : undefined,
      modelName: options?.models.find(m => m.id === payload.modelId)?.name });
    let submittedId = retry ? session.executionId : undefined;
    try {
      const response = retry && session.executionId ? { data: { id: session.executionId } } : await request<{ data: { id: number } }>(endpoint(captured.id), {
        method: 'POST', headers: { 'Idempotency-Key': key }, data: payload, skipErrorHandler: true,
      });
      if (!valid()) return;
      submittedId = response.data.id;
      patch(captured.id, { executionId: response.data.id });
      for (;;) {
        const state = await request<{ data: { status: string; version?: Version; candidate?: string; error_message?: string } }>(
          `${endpoint(captured.id)}/${response.data.id}`);
        if (!valid()) return;
        if (state.data.status === 'SUCCEEDED') {
          const result = state.data.version;
          const next = result?.document ?? decodePrompt(state.data.candidate || '', payload.document);
          patch(captured.id, { candidate: next, version: result, ranges: result?.ranges, full: false, answers: undefined,
            busy: false, key: undefined, payload: undefined, instruction: '', applied: false, undo: undefined,
            selection: payload.selection && (result?.ranges?.[0] ?? resizeSelection(payload.selection, payload.document, next)),
            error: snapshotOf(captured) !== snapshot ? stale : undefined });
          refreshPoints();
          break;
        }
        if (['FAILED', 'TIMED_OUT', 'CANCELED'].includes(state.data.status)) {
          patch(captured.id, { busy: false, key: undefined, payload: undefined,
            error: state.data.error_message || '优化未完成，请修改要求后重新发送。' });
          refreshPoints();
          break;
        }
        await new Promise(resolve => setTimeout(resolve, 2000));
        if (!valid()) return;
      }
    } catch (failure) {
      if (!valid()) return;
      const detail = failure as { info?: { errorMessage?: string }; response?: { status?: number; data?: { errorMessage?: string } } };
      const message = detail?.info?.errorMessage || detail?.response?.data?.errorMessage;
      if (!submittedId && message && (detail.response?.status ?? 400) < 500)
        patch(captured.id, { busy: false, error: message, payload: undefined, key: undefined });
      else patch(captured.id, { busy: false, error: '请求未完成。重试将核对原请求，不重复提交扣费。' });
    } finally { pending.current.delete(captured.id); }
  };
  const reset = (original?: StoryboardPromptDocument) => {
    if (!target) return;
    setSessions(previous => ({ ...previous, [target.id]: { ...initial(), modelId: session.modelId,
      candidate: original, snapshot: original ? session.snapshot : undefined } }));
    setHistoryOpen(false);
    input.current?.focus();
  };
  const save = async (kind: Action, document: StoryboardPromptDocument, parent = version,
    instruction: string = kinds[kind], snapshot = session.snapshot) => {
    if (!target || !editable || pending.current.has(target.id)) return;
    const before = target.read();
    if (snapshotOf(target, before) !== snapshot) { update({ error: stale }); return; }
    pending.current.add(target.id);
    update({ saving: true, error: undefined });
    const confirm = kind === 'CONFIRM';
    let saved = false;
    try {
      if (!confirm) {
        if (await target.apply(document) === false) throw new Error('Save failed');
        saved = true;
        update({ candidate: document, undo: kind === 'UNDO' ? undefined : before, applied: true,
          snapshot: snapshotOf(target, document), selection: undefined, ranges: [], answers: undefined,
          version: parent, sent: kind === 'APPLY' ? session.sent : instruction });
      }
      if (parent) {
        const result = await request<{ data: Version }>(`${endpoint(target.id)}/history`, {
          method: 'POST', data: { parentId: parent.id, document, kind, instruction },
        });
        update({ version: result.data, candidate: document, ranges: [], answers: undefined,
          selection: confirm && candidate ? resizeSelection(selection, candidate, document) : undefined });
      }
      if (activeProject.current === projectId) setHistoryOpen(false);
    } catch {
      if (saved) update({ error: '提示词已保存，但历史记录写入失败。' });
      else if (confirm) update({ error: '确认未保存，请重试。' });
      else update({ error: '保存未完成，候选结果已保留，请重试应用。',
        snapshot: JSON.stringify(target.read()) === JSON.stringify(document) ? snapshotOf(target) : session.snapshot });
    }
    finally {
      pending.current.delete(target.id);
      update({ saving: false });
    }
  };
  const fromHistory = (item: Version, restore: boolean) => {
    if (!target || !editable) return;
    const current = target.read();
    if (snapshotOf(target, current) !== session.snapshot) { update({ error: stale }); return; }
    try {
      const rebound = rebindPrompt(item.document, target.prepare?.(current) ?? current, target.bindings?.());
      if (restore) void save('RESTORE', rebound, item, `恢复版本 #${item.id}`);
      else {
        update({ version: { ...item, document: rebound }, candidate: rebound, ranges: item.ranges, full: false, error: undefined,
          instruction: '', sent: item.instruction, applied: false, undo: undefined, selection: undefined, answers: undefined });
        setHistoryOpen(false);
      }
    } catch (error) { update({ error: (error as Error).message }); }
  };
  const confirmAnswers = () => {
    if (!version || !candidate) return;
    let next = candidate;
    const labels: string[] = [];
    const entries = Object.entries(session.answers || {}).map(([i, choice]) => ({ question: version.questions[Number(i)], choice }));
    entries.sort((a, b) => (b.question.start ?? 0) - (a.question.start ?? 0));
    for (const { question, choice } of entries) {
      const { start, end } = question;
      const option = question.options[choice];
      labels.push(`${question.question}：${option?.label ?? '保留原样'}`);
      if (option?.node && start != null && end != null) next = replacePromptRange(next, { start, end }, [option.node]);
    }
    void save('CONFIRM', next, version, labels.join('\n'));
  };
  const edit = (next: StoryboardPromptDocument, range?: PromptRange) => {
    if (!candidate) return;
    const delta = range ? promptLength(next.nodes) - (range.end - range.start) : 0;
    const document = range ? replacePromptRange(candidate, range, next.nodes) : next;
    update({ candidate: document, selection: resizeSelection(selection, candidate, document),
      ranges: range ? ranges?.map(part => part === range ? { ...part, end: part.end + delta } :
        part.start >= range.end ? { start: part.start + delta, end: part.end + delta } : part) : [],
      answers: undefined });
  };
  const editor = (label: string, document: StoryboardPromptDocument, writable = false, range?: PromptRange) =>
    <div key={`${target?.id}:${label}`} className="prompt-assistant-result">
      <MaterialPromptEditor label={label} value="" document={document}
        projectId={projectId} storyboardId={target?.id} referenceThumbnails={emptyThumbnails}
        renderReferencePicker={() => null} {...target?.editor} readOnly={!editable || !writable || session.applied || locked}
        onChange={(_, next) => edit(next, range)} onCommit={noop} onFocus={noop} onBlur={noop} />
    </div>;
  const questions = candidate === version?.document && !session.applied ? version?.questions : undefined;

  return <Context.Provider value={next => {
    trigger.current = document.activeElement as HTMLElement;
    setTarget({ ...next, selectedDocument: next.selection && JSON.stringify(next.read()) });
    setHistoryOpen(false); setOpen(true);
    const previous = sessions[next.id];
    if (next.selection && !pending.current.has(next.id)) {
      setSessions(all => ({ ...all, [next.id]: { ...initial(), modelId: previous?.modelId, selection: next.selection, snapshot: snapshotOf(next) } }));
    } else if (!previous?.candidate && !previous?.key) {
      patch(next.id, { selection: undefined, snapshot: snapshotOf(next) });
    }
  }}>
    {children}
    <aside className={`prompt-assistant ${open ? 'is-open' : ''}`} aria-label="AI 优化提示词" aria-hidden={!open} inert={!open}>
      <header><strong>分镜 {target?.shotNo} · AI 优化提示词</strong><div>
        {editable && <button type="button" title="重新来" aria-label="重新来" disabled={session.busy || session.saving}
          onClick={() => reset(session.applied || session.error === stale ? undefined : version?.initial)}><ReloadOutlined /></button>}
        <button type="button" title="关闭" aria-label="关闭优化侧栏" onClick={close}><CloseOutlined /></button>
      </div></header>
      <div className="prompt-assistant-content">
        <button type="button" className="prompt-assistant-toggle" aria-expanded={historyOpen}
          onClick={() => setHistoryOpen(!historyOpen)}>历史记录<DownOutlined aria-hidden /></button>
        {historyOpen && <div className="prompt-assistant-history">
          {historyError ? <p role="alert">历史加载失败，请重新展开。</p> : !history ? <p>加载中…</p> :
            !history.length ? <p>暂无记录</p> : history.map(item => <article key={item.id}>
              <p className="prompt-assistant-meta">#{item.id} · {kinds[item.kind]} · {item.author} · {item.createdAt}</p>
              <p>{item.instruction}</p>
              {item.requirements?.length > 0 && <p className="prompt-assistant-meta">有效要求：{item.requirements.join('；')}</p>}
              <div className="prompt-assistant-suggestions">
                <button type="button" aria-expanded={comparison === item}
                  onClick={() => setComparison(comparison === item ? undefined : item)}>{comparison === item ? '收起对比' : '对比'}</button>
                {editable && <button type="button" disabled={locked} onClick={() => fromHistory(item, false)}>从此继续</button>}
              </div>
              {comparison === item && target && <>
                <strong>历史提示词</strong>{editor('历史提示词', item.document)}
                <strong>当前提示词</strong>{editor('当前提示词', target.read())}
                {item.notes?.map(note => <p key={note}>{note}</p>)}
                {item.questions?.map(({ question }) => <p key={question}>{question}</p>)}
                {editable && <button type="button" disabled={locked} onClick={() => fromHistory(item, true)}>恢复此版本</button>}
              </>}
            </article>)}
        </div>}
        {!historyOpen && <>
        {session.sent ? <fieldset className="prompt-assistant-user" aria-label="本次优化要求">
          <p className="prompt-assistant-request">{session.sent}</p>
        </fieldset> : !candidate && target && <>
          <h3>{selection ? '已选片段' : '当前提示词'}</h3>
          {editable && <div className="prompt-assistant-suggestions">
            {['增强环境氛围', '调整运镜', '保持剧情，优化动作衔接'].map(value =>
              <button type="button" key={value} onClick={() => target && patch(target.id, { instruction: value })}>{value}</button>)}
          </div>}
          {selection ? editor('已选片段', slicePrompt(target.read(), selection)) : editor('当前提示词', target.read())}
        </>}
        <div className="prompt-assistant-agent">
          {session.sent && <div className="prompt-assistant-agent-label">Agent</div>}
          {session.busy && <div className="prompt-assistant-waiting" role="status" aria-label="Agent 正在生成">
            <span className="prompt-assistant-sr-only">正在生成</span>
            <span className="prompt-assistant-dots" aria-hidden="true"><i /><i /><i /></span>
          </div>}
          {!session.busy && candidate && <>
            {session.modelName && <p className="prompt-assistant-meta">{session.modelName}</p>}
            {version?.requirements?.length ? <details><summary>有效要求</summary>{version.requirements.map(text => <p key={text}>{text}</p>)}</details> : null}
            {ranges?.length ? <button type="button" className="prompt-assistant-toggle" aria-expanded={Boolean(session.full)}
              onClick={() => update({ full: !session.full })}>{session.full ? '仅看本轮改动' : '查看完整提示词'}<DownOutlined aria-hidden /></button> : null}
            {ranges?.length && !session.full ? ranges.map((range, i) => editor(`本轮改动 ${i + 1}`,
              slicePrompt(candidate, range), true, range)) : editor('优化结果', candidate, true)}
            {version?.notes?.map(note => <p key={note}>{note}</p>)}
            {questions?.map((q, i) => <div key={q.question}>
              <p>{q.question}</p>
              <div className="prompt-assistant-suggestions">
                {q.options?.map((option, j) => <button key={option.label} type="button" disabled={locked}
                  aria-pressed={session.answers?.[i] === j} onClick={() => {
                    if (option.node && q.start != null && q.end != null) update({ answers: { ...session.answers, [i]: j } });
                    else { update({ instruction: `${session.instruction}\n${q.question}：${option.label}`.trim() }); input.current?.focus(); }
                  }}>{option.label}</button>)}
                <button type="button" disabled={locked} aria-pressed={session.answers?.[i] === -1}
                  onClick={() => update({ answers: { ...session.answers, [i]: -1 } })}>保留原样</button>
              </div>
            </div>)}
            {session.answers && <button type="button" disabled={locked} onClick={confirmAnswers}>确认所选</button>}
            {editable && <button type="button" className="prompt-assistant-apply" onClick={() => void save('APPLY', candidate)}
              disabled={session.applied || locked || session.error === stale}>
              {session.applied ? '已应用' : session.saving ? '应用中…' : '应用到提示词'}</button>}
            {editable && session.undo && <button type="button" disabled={locked}
              onClick={() => session.undo && void save('UNDO', session.undo)}><UndoOutlined /> 撤销应用</button>}
          </>}
        </div>
        </>}
        {session.error && <p role="alert">{session.error}</p>}
        {session.error === stale && <button type="button" onClick={() => reset()}>基于最新内容重新优化</button>}
        {session.error && session.key && <button type="button" disabled={session.busy} onClick={() => void send(true)}>重试原请求</button>}
      </div>
      {editable && !historyOpen && <div className="prompt-assistant-composer">
        {selection && <button type="button" className="prompt-assistant-scope" disabled={locked}
          aria-label="取消选区" title="取消选区" onClick={() => update({ selection: undefined })}>仅优化选区 <CloseOutlined /></button>}
        <label className="prompt-assistant-label" htmlFor="prompt-assistant-instruction">优化要求</label>
        <textarea id="prompt-assistant-instruction" ref={input} maxLength={2000} value={session.instruction} placeholder="告诉我你想怎么优化提示词"
          disabled={locked} onChange={e => update({ instruction: e.target.value })} />
        <footer><Select aria-label="优化文本模型" placeholder="选择文本模型" value={session.modelId}
          disabled={locked || !options} options={options?.models.map(m => ({ value: m.id, label: m.name }))}
          onChange={modelId => target && patch(target.id, { modelId })} />
          <button type="button" title="发送优化要求" aria-label="发送优化要求" disabled={session.busy || session.saving || Boolean(session.error && session.key) || !options || !session.modelId || !session.instruction.trim()}
            onClick={() => void send()}><ArrowUpOutlined /></button></footer>
      </div>}
    </aside>
  </Context.Provider>;
}
