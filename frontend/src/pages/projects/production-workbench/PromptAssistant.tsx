import { createContext, useContext, useEffect, useRef, useState, type ComponentProps, type ReactNode } from 'react';
import { ArrowUpOutlined, CloseOutlined, ReloadOutlined } from '@ant-design/icons';
import { Select } from 'antd';
import { request } from '@umijs/max';
import type { StoryboardPromptDocument } from './service';
import { decodePrompt, encodePrompt } from './prompt-assistant-document';
import MaterialPromptEditor from './MaterialPromptEditor';
import { refreshPoints } from '@/utils/point-refresh';
import './prompt-assistant.css';

type Target = {
  id: number; shotNo: number; source: string;
  read: () => StoryboardPromptDocument;
  prepare?: (document: StoryboardPromptDocument) => StoryboardPromptDocument;
  apply: (document: StoryboardPromptDocument) => Promise<unknown>;
  editor?: Pick<ComponentProps<typeof MaterialPromptEditor>, 'characters' | 'assetReferences' | 'referenceThumbnails' | 'renderReferencePicker'>;
};
type Options = { models: { id: number; name: string }[]; defaultModelId?: number;
  skills: { code: string; name: string; description: string; revision: string }[] };
type SentRequest = { instruction: string; includeSource: boolean; includePrompt: boolean };
type Payload = SentRequest & { modelId: number; prompt: string; skillCode?: string };
type Session = { instruction: string; modelId?: number; skillCode?: string; source: boolean; prompt: boolean;
  busy?: boolean; saving?: boolean; error?: string; candidate?: StoryboardPromptDocument; snapshot?: string;
  submitted?: StoryboardPromptDocument; sent?: SentRequest;
  executionId?: number; key?: string; payload?: Payload; modelName?: string; skillName?: string; applied?: boolean };
const initial = (): Session => ({ instruction: '', source: true, prompt: true });
const referenceOptions = [
  { field: 'source', sentField: 'includeSource', label: '分镜原文' },
  { field: 'prompt', sentField: 'includePrompt', label: '分镜提示词' },
] as const;
const emptyThumbnails = new Map<string, string>();
const noop = () => {};
const Context = createContext<(target: Target) => void>(() => {});
export const usePromptAssistant = () => useContext(Context);

export function PromptAssistantProvider({ projectId, children }: { projectId: number; children: ReactNode }) {
  const [target, setTarget] = useState<Target>();
  const [currentPrompt, setCurrentPrompt] = useState<{ id: number; document: StoryboardPromptDocument }>();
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
  const preview = session.candidate ?? (!session.sent && currentPrompt?.id === target?.id ? currentPrompt?.document : undefined);
  const previewLabel = session.candidate ? '优化结果' : '当前提示词';
  const patch = (id: number, values: Partial<Session>) => setSessions(previous => ({ ...previous,
    [id]: { ...(previous[id] || initial()), ...values } }));
  const endpoint = (id: number) => `/api/projects/${projectId}/storyboards/${id}/prompt-optimization`;
  const close = () => { setOpen(false); trigger.current?.focus(); };
  useEffect(() => { alive.current = true; return () => { alive.current = false; }; }, []);
  useEffect(() => { setOpen(false); setTarget(undefined); setSessions({}); setOptions(undefined); }, [projectId]);
  useEffect(() => {
    if (!open || !target) return;
    const id = target.id;
    let current = true;
    setOptions(undefined);
    request<{ data: Options }>(`${endpoint(id)}/options`).then(response => {
      if (!current) return;
      setOptions(response.data);
      setSessions(previous => ({ ...previous, [id]: { ...(previous[id] || initial()),
        modelId: previous[id]?.modelId ?? response.data.defaultModelId } }));
    }).catch(() => { if (current) patch(id, { error: '模型与 Skill 加载失败，请关闭后重试。' }); });
    input.current?.focus();
    return () => { current = false; };
  }, [open, target?.id, projectId]);
  useEffect(() => {
    if (!open) return;
    const onEscape = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !event.defaultPrevented) close();
    };
    window.addEventListener('keydown', onEscape);
    return () => window.removeEventListener('keydown', onEscape);
  }, [open]);

  const send = async (retry = false) => {
    if (!target || session.busy || pending.current.has(target.id) || !session.modelId || !session.instruction.trim()) return;
    const captured = target;
    pending.current.add(captured.id);
    const project = projectId;
    const valid = () => alive.current && activeProject.current === project;
    const document = captured.read();
    const snapshot = retry && session.snapshot ? session.snapshot : JSON.stringify(document);
    const submitted = (retry ? session.submitted : undefined) ?? captured.prepare?.(document) ?? document;
    const key = retry && session.key ? session.key : crypto.randomUUID();
    const payload = retry && session.payload ? session.payload : { modelId: session.modelId,
      prompt: encodePrompt(submitted), instruction: session.instruction, includeSource: session.source,
      includePrompt: session.prompt, skillCode: session.skillCode };
    const { instruction, includeSource, includePrompt } = payload;
    patch(captured.id, { busy: true, error: undefined, candidate: undefined, applied: false, snapshot, submitted, key, payload,
      sent: { instruction, includeSource, includePrompt },
      executionId: retry ? session.executionId : undefined,
      modelName: options?.models.find(m => m.id === payload.modelId)?.name,
      skillName: options?.skills.find(s => s.code === payload.skillCode)?.name });
    try {
      const response = retry && session.executionId ? { data: { id: session.executionId } } : await request<{ data: { id: number } }>(endpoint(captured.id), {
        method: 'POST', headers: { 'Idempotency-Key': key }, data: payload,
      });
      if (!valid()) return;
      patch(captured.id, { executionId: response.data.id });
      for (;;) {
        const state = await request<{ data: { status: string; candidate?: string; error_message?: string } }>(
          `${endpoint(captured.id)}/${response.data.id}`);
        if (!valid()) return;
        if (state.data.status === 'SUCCEEDED') {
          const decoded = decodePrompt(state.data.candidate || '', submitted);
          const candidate = captured.prepare?.(decoded) ?? decoded;
          patch(captured.id, { candidate, busy: false, key: undefined, payload: undefined,
            error: JSON.stringify(captured.read()) !== snapshot ? '提示词已修改，未覆盖新内容。请重新优化。' : undefined });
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
    } catch {
      if (valid()) patch(captured.id, { busy: false, error: '请求未完成。重试将核对原请求，不重复提交扣费。' });
    } finally { pending.current.delete(captured.id); }
  };
  const apply = async () => {
    if (!target || !session.candidate || pending.current.has(target.id)) return;
    if (JSON.stringify(target.read()) !== session.snapshot) {
      patch(target.id, { error: '提示词已修改，未覆盖新内容。请重新优化。' }); return;
    }
    pending.current.add(target.id);
    patch(target.id, { saving: true });
    const candidate = session.candidate;
    try {
      if (await target.apply(candidate) === false) throw new Error('Save failed');
      setCurrentPrompt(previous => previous?.id === target.id ? { id: target.id, document: candidate } : previous);
      patch(target.id, { applied: true, error: undefined });
    } catch {
      const attempted = JSON.stringify(candidate);
      patch(target.id, { error: '保存未完成，候选结果已保留，请重试应用。',
        snapshot: JSON.stringify(target.read()) === attempted ? attempted : session.snapshot });
    }
    finally {
      pending.current.delete(target.id);
      patch(target.id, { saving: false });
    }
  };

  return <Context.Provider value={next => {
    trigger.current = document.activeElement as HTMLElement;
    setTarget(next); setOpen(true);
    const current = next.read();
    setCurrentPrompt(current.nodes.some(node => node.type !== 'text') || sessions[next.id]?.candidate
      ? { id: next.id, document: current } : undefined);
    const prepared = next.prepare?.(current);
    if (prepared && prepared !== current && !sessions[next.id]?.candidate && !sessions[next.id]?.sent) {
      patch(next.id, { candidate: prepared, snapshot: JSON.stringify(current) });
    }
  }}>
    {children}
    <aside className={`prompt-assistant ${open ? 'is-open' : ''}`} aria-label="AI 优化提示词" aria-hidden={!open} inert={!open}>
      <header><strong>分镜 {target?.shotNo} · AI 优化提示词</strong><div>
        <button type="button" title="重置会话" aria-label="重置会话" disabled={session.busy || session.saving} onClick={() => {
          if (target && window.confirm('清空当前分镜的优化会话？')) setSessions(previous => ({ ...previous, [target.id]: initial() }));
        }}><ReloadOutlined /></button>
        <button type="button" title="关闭" aria-label="关闭优化侧栏" onClick={close}><CloseOutlined /></button>
      </div></header>
      <div className="prompt-assistant-content">
        {session.sent ? <fieldset className="prompt-assistant-user" aria-label="本次优化要求">
          <div className="prompt-assistant-references">
            {referenceOptions.filter(({ sentField }) => session.sent?.[sentField]).map(({ field, label }) =>
              <span key={field} className="prompt-assistant-reference">{label}</span>)}
          </div>
          <p className="prompt-assistant-request">{session.sent.instruction}</p>
        </fieldset> : <>
          <h3>{preview ? previewLabel : '提示词优化'}</h3>
          {!session.candidate && <div className="prompt-assistant-suggestions">
            {['增强环境氛围', '调整运镜', '保持剧情，优化动作衔接'].map(value =>
              <button type="button" key={value} onClick={() => target && patch(target.id, { instruction: value })}>{value}</button>)}
          </div>}
        </>}
        <div className="prompt-assistant-agent">
          {session.sent && <div className="prompt-assistant-agent-label">Agent</div>}
          {session.busy && <div className="prompt-assistant-waiting" role="status" aria-label="Agent 正在生成">
            <span className="prompt-assistant-sr-only">正在生成</span>
            <span className="prompt-assistant-dots" aria-hidden="true"><i /><i /><i /></span>
          </div>}
          {preview && <>
            {session.candidate && session.modelName && <p className="prompt-assistant-meta">{session.modelName} · {session.skillName || '基础优化'}</p>}
            <div className={session.sent ? 'prompt-assistant-result' : undefined}>
              <MaterialPromptEditor key={`${target?.id}:${previewLabel}`} label={previewLabel} value="" document={preview}
                projectId={projectId} storyboardId={target?.id} referenceThumbnails={emptyThumbnails}
                renderReferencePicker={() => null} {...target?.editor} readOnly={!session.candidate || session.applied || session.saving}
                onChange={(_, candidate) => target && patch(target.id, { candidate })}
                onCommit={noop} onFocus={noop} onBlur={noop} />
            </div>
            {session.candidate && <button type="button" className="prompt-assistant-apply" onClick={() => void apply()} disabled={session.applied || session.saving}>
              {session.applied ? '已应用' : session.saving ? '应用中…' : '应用到提示词'}</button>}
          </>}
          {session.error && <p role="alert">{session.error}</p>}
          {session.error && session.key && <button type="button" disabled={session.busy} onClick={() => void send(true)}>重试原请求</button>}
        </div>
      </div>
      <div className="prompt-assistant-composer">
        <fieldset className="prompt-assistant-references" aria-label="优化引用">
          {referenceOptions.map(({ field, label }) => {
            const included = session[field];
            const action = `${included ? '移除' : '添加'}${label}`;
            return <button key={field} type="button" className={`prompt-assistant-reference${included ? '' : ' is-excluded'}`}
              title={field === 'source' && included && target?.source ? `${action}：${target.source}` : action}
              aria-label={action} disabled={session.busy} onClick={() => target && patch(target.id, { [field]: !included })}>
              {label}<span aria-hidden="true">{included ? '×' : '+'}</span>
            </button>;
          })}
        </fieldset>
        <label className="prompt-assistant-label" htmlFor="prompt-assistant-skill">Skill</label>
        <Select id="prompt-assistant-skill" aria-label="优化 Skill" allowClear placeholder="基础优化" value={session.skillCode}
          disabled={session.busy || !options} options={options?.skills.map(s => ({ value: s.code, label: s.name, title: s.description }))}
          onChange={skillCode => target && patch(target.id, { skillCode })} />
        <label className="prompt-assistant-label" htmlFor="prompt-assistant-instruction">优化要求</label>
        <textarea id="prompt-assistant-instruction" ref={input} maxLength={2000} value={session.instruction} placeholder="告诉我你想怎么优化提示词"
          disabled={session.busy} onChange={e => target && patch(target.id, { instruction: e.target.value })} />
        <footer><Select aria-label="优化文本模型" placeholder="选择文本模型" value={session.modelId}
          disabled={session.busy || !options} options={options?.models.map(m => ({ value: m.id, label: m.name }))}
          onChange={modelId => target && patch(target.id, { modelId })} />
          <button type="button" title="发送优化要求" aria-label="发送优化要求" disabled={session.busy || session.saving || Boolean(session.error && session.key) || !options || !session.modelId || !session.instruction.trim()}
            onClick={() => void send()}><ArrowUpOutlined /></button></footer>
      </div>
    </aside>
  </Context.Provider>;
}
