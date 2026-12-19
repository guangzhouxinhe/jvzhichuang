import { request } from '@umijs/max';
import { Button, Drawer, Input, Modal, Select, Table } from 'antd';
import { useEffect, useRef, useState } from 'react';
import type { ApiResponse } from '@/services/account-team/types';
import styles from './index.less';
import { formatCommercialDate } from './purchasePresentation';

export const outcomes: Record<string,string> = {
  RELEASED: '已解冻', SETTLED: '已按量结算', WAIVED: '确认未收费，已解冻', ABSORBED: '平台承担，已解冻',
  MANUAL_SETTLED: '已凭证结算', DEFERRED: '保留冻结', NEEDS_REVIEW: '待人工核账', OVERDUE: '超期未核账',
  QUERY_SUCCEEDED: '补查成功，待核账', QUERY_FAILED: '原任务失败，待核账', QUERY_PENDING: '原任务处理中', QUERY_UNKNOWN: '补查结果未知',
};
const actions: Record<string,string> = { SETTLE:'按用量结算', RELEASE:'确认免计解冻', QUERY:'补查原任务', MANUAL:'待人工核账',
  WAIVE:'凭证确认未收费', ABSORB:'平台承担剩余费用', CHARGE:'凭证指定本次扣款', DEFER:'保留冻结', VIEW:'仅查看' };
const taskStatus: Record<string,string> = { FAILED:'失败', CANCELED:'已取消', TIMED_OUT:'超时', SUCCEEDED:'成功' };
const points = (value: number) => value == null ? '—' : Number(value).toLocaleString('zh-CN',{maximumFractionDigits:8});
const units = (n:number) => Math.round(n*1e8);
const eligible = ['RELEASE','SETTLE','QUERY'];
type Row = { execution:number; revision:string; action:string; frozen:number; charge:number; reason:string; scene:string; member:string; project:string };
type Call = { id:number; provider:string; model:string; status:string; externalId?:string; inputTokens?:number; outputTokens?:number };
type View = Row & { reserved:number; settled:number; taskStatus:string; receipt?:string; calls:Call[]; usage:Record<string,number>;
  history:{id:number; outcome:string; reason:string; actor?:number; created:string}[] };
async function review<T>(tenant:number,path:string,signal:AbortSignal,data?:unknown) {
  const result = await request<ApiResponse<T>>(`/api/tenants/${tenant}/points/review/${path}`,{
    method:data?'POST':'GET', signal, skipErrorHandler:true, data, timeout:60000,
  });
  if (!result.success || result.data == null) throw new Error(result.errorMessage || '无法完成复核，请刷新再试');
  return result.data;
}
export function ReviewDrawer({tenant,execution,scene,close,refresh}:{tenant:number; execution:number; scene:string; close:()=>void; refresh:()=>void}) {
  const [view,setView]=useState<View>();
  const [action,setAction]=useState('');
  const [amount,setAmount]=useState('');
  const [note,setNote]=useState('');
  const [evidence,setEvidence]=useState('');
  const [error,setError]=useState('');
  const [confirm,setConfirm]=useState(false);
  const [saving,setSaving]=useState(false);
  const [result,setResult]=useState('');
  const abort=useRef<AbortController | null>(null);
  useEffect(()=>{
    const controller=new AbortController();
    abort.current=controller;
    review<View>(tenant,String(execution),controller.signal).then(data=>{
      if (controller.signal.aborted) return;
      if (data.execution!==execution) throw new Error();
      setView(data);
      if (eligible.includes(data.action)) setAction(data.action);
    }).catch(()=>{if (!controller.signal.aborted) setError('无法读取复核依据，请刷新并检查项目权限。');});
    return ()=>controller.abort();
  },[tenant,execution]);
  const options = view ? [view.action==='SETTLE' && 'SETTLE',view.action==='RELEASE' && 'RELEASE',view.receipt && 'QUERY',
    view.action!=='SETTLE' && 'WAIVE','ABSORB',view.action!=='RELEASE' && 'CHARGE','DEFER'].filter((s):s is string=>!!s) : [];
  const proof=['WAIVE','ABSORB','CHARGE'].includes(action);
  const change=!!action && !['DEFER','QUERY'].includes(action);
  const charge=action==='CHARGE'?Number(amount):action==='SETTLE'?view?.charge??0:0;
  const remaining=units(view?.frozen??0)-units(charge);
  const valid=!!view && options.includes(action) && !!note.trim() && (!proof || !!evidence.trim()) &&
    (action!=='CHARGE' || (/^\d{1,10}(\.\d{1,8})?$/.test(amount) && charge>0 && remaining>=0 && (view.action!=='SETTLE' || charge<=view.charge)));
  const summary=change ? `本次扣款 ${points(charge)} · 解冻 ${points(remaining/1e8)} · 剩余冻结 0` : `本次不扣款、不解冻，保留冻结 ${points(view?.frozen??0)}`;
  async function submit() {
    if (!valid || !view || !abort.current || saving) return;
    const {signal}=abort.current;
    abort.current=null;
    setSaving(true);
    try {
      const outcome=await review<string>(tenant,String(execution),signal,{revision:view.revision,action,note:note.trim(),
        evidence:proof?evidence.trim():undefined,charge:action==='CHARGE'?amount:undefined});
      if (!signal.aborted) setResult(outcomes[outcome] || outcome);
    } catch { if (!signal.aborted) setError('操作未确认，请关闭后核对复核记录和余额，再决定是否重试。'); }
    finally { if (!signal.aborted) {setConfirm(false);setSaving(false);refresh();} }
  }
  return <Drawer open size={640} title={`${scene} · 执行 #${execution}`} onClose={()=>{if(!saving) close();}} loading={!view && !error}>
    {error && <p role="alert">{error}</p>}
    {result && <p role="status" className={styles.reviewNote}>{result} · {summary} <Button type="link" onClick={close}>返回报表</Button></p>}
    {view && !result && <>
      <div className={styles.reportControls}><strong>冻结 {points(view.frozen)}</strong><span>预占 {points(view.reserved)}</span><span>已扣 {points(view.settled)}</span></div>
      <p className={styles.reviewNote}>{taskStatus[view.taskStatus] || view.taskStatus} · {view.reason}</p>
      {view.receipt && <p>供应商原单：{view.receipt}</p>}
      {Object.keys(view.usage).length>0 && <p>已核实用量：{Object.entries(view.usage).map(([k,v])=>`${k} ${points(v)}`).join(' · ')}</p>}
      {view.action!=='VIEW' && !error && <section className={styles.reviewForm}>
        <h3>复核处理</h3>
        <Select aria-label="复核操作" placeholder="选择处理方式" value={action || undefined} options={options.map(value=>({value,label:actions[value]}))}
          onChange={value=>{setAction(value);setEvidence('');setAmount('');}} />
        {action==='QUERY' && <span>只查询原单状态，不重新生成。即使任务失败，仍需核对费用。</span>}
        {action==='CHARGE' && <Input aria-label="本次扣款" placeholder={`仅填本次新增扣款，最多 ${points(view.action==='SETTLE'?view.charge:view.frozen)}`} value={amount} onChange={e=>setAmount(e.target.value)} />}
        {proof && <Input aria-label="核账凭证" maxLength={300} placeholder={action==='ABSORB'?'填写平台承担的审批单号':'填写供应商账单号或核账凭证编号'} value={evidence} onChange={e=>setEvidence(e.target.value)} />}
        <Input.TextArea aria-label="复核原因" placeholder="填写复核原因，记录将保留在本笔历史中" maxLength={500} value={note} onChange={e=>setNote(e.target.value)} />
        {action && <strong>{action==='CHARGE' && (!Number.isFinite(charge) || remaining<0 || !(charge>0))?'请核对扣款金额':summary}</strong>}
        <Button type="primary" disabled={!valid || saving} onClick={()=>setConfirm(true)}>核对处理结果</Button>
        <Modal open={confirm} title={`${actions[action]} · 执行 #${execution}`} okText="确认处理" cancelText="返回修改" confirmLoading={saving} onOk={submit} onCancel={()=>{if(!saving)setConfirm(false);}}>
          <p>{summary}</p><p>此前已扣 {points(view.settled)} 积分保持不变。{note}</p>{proof && <p>凭证：{evidence}</p>}
        </Modal>
      </section>}
      <h3>调用记录 · 最近 12 次</h3>
      <Table<Call> rowKey="id" size="small" pagination={false} dataSource={view.calls} columns={[
        {title:'编号',dataIndex:'id'},{title:'供应商 / 模型',render:(_,c)=>`${c.provider} / ${c.model}`},{title:'状态',dataIndex:'status'},
        {title:'原单 / 输入与输出',render:(_,c)=>c.externalId || `${c.inputTokens??'—'} / ${c.outputTokens??'—'}`},
      ]} />
      <h3>复核记录 · 最近 20 次</h3>
      {view.history.map(h=><p key={h.id} className={styles.reviewRecord}><strong>{outcomes[h.outcome] || h.outcome}</strong> · {h.actor?`管理员 #${h.actor}`:'系统'} · {formatCommercialDate(h.created)}<br/>{h.reason}</p>)}
      {!view.history.length && <span>暂无复核记录</span>}
    </>}
  </Drawer>;
}
type Filter = {all:boolean; ids?:number[]; from?:string; to?:string; member?:number; project?:number};
type Progress = {execution:number; action:string; status:string; message?:string};
const labels:Record<string,string>={PENDING:'排队中',RUNNING:'处理中',SKIPPED:'已跳过',UNKNOWN:'待核实',DONE:'已处理'};
export function BatchReview({tenant,filter,batch,remember,close}:{tenant:number; filter?:Filter; batch?:string; remember:(id:string)=>void; close:(refresh:boolean)=>void}) {
  const [rows,setRows]=useState<Row[]>();
  const [progress,setProgress]=useState<Progress[]>();
  const [error,setError]=useState('');
  const [saving,setSaving]=useState(false);
  const [note,setNote]=useState('');
  const abort=useRef<AbortController|null>(null);
  useEffect(()=>{
    const controller=new AbortController();
    abort.current=controller;
    const {signal}=controller;
    let timer:number;
    async function load() {
      try {
        if (batch) {
          const list=await review<Progress[]>(tenant,`batches/${batch}`,signal);
          if(signal.aborted) return;
          setProgress(list);
          if(list.some(row=>['PENDING','RUNNING'].includes(row.status))) timer=window.setTimeout(load,2500);
        } else if(filter) {
          const preview=await review<Row[]>(tenant,'preview',signal,filter);
          if (!signal.aborted) setRows(preview);
        }
      } catch(e) { if (!signal.aborted) setError(batch?'进度读取失败，请重新打开最近批次。':e instanceof Error?e.message:'无法预览，请刷新重试'); }
    }
    void load();
    return ()=>{controller.abort();window.clearTimeout(timer);};
  },[tenant,batch,filter]);
  const items=(rows??[]).filter(r=>eligible.includes(r.action) && r.revision);
  const money=items.filter(r=>r.action!=='QUERY');
  const charge=money.reduce((sum,r)=>sum+units(r.charge),0);
  const release=money.reduce((sum,r)=>sum+units(r.frozen),0)-charge;
  const deferred=(rows??[]).filter(r=>!money.includes(r));
  const done=progress?.filter(row=>!['PENDING','RUNNING'].includes(row.status)).length??0;
  const submit=async()=>{
    if (!abort.current || !items.length || !note.trim() || saving) return;
    const {signal}=abort.current;
    abort.current=null;
    setSaving(true);
    try {
      const id=await review<string>(tenant,'batches',signal,{items:items.map(({execution,revision,action})=>({execution,revision,action})),note:note.trim()});
      if (!signal.aborted) remember(id);
    } catch { if (!signal.aborted) setError('提交未确认，请先核对复核记录，避免重复提交。'); }
    finally { if(!signal.aborted) setSaving(false); }
  };
  return <Modal open width={960} title={batch?'批量复核进度':'批量复核预览'} onCancel={()=>{if(!saving)close(!!batch || !!error);}}
    mask={{closable:false}} closable={!saving} okText="确认提交后台" cancelText="取消" onOk={submit} confirmLoading={saving}
    cancelButtonProps={{disabled:saving}} okButtonProps={{disabled:!items.length || !note.trim() || !!error}}
    footer={batch || error?<Button onClick={()=>close(true)}>关闭并刷新</Button>:undefined}>
    {error && <p role="alert">{error}</p>}
    {!error && !batch && !rows && <p role="status">正在核对冻结和调用记录…</p>}
    {batch ? <>
      <p role="status">{progress?`已处理 ${done}/${progress.length} 笔，跳过 ${progress.filter(r=>r.status==='SKIPPED').length} 笔，待核实 ${progress.filter(r=>r.status==='UNKNOWN').length} 笔`:'正在读取进度…'} · 关闭窗口后继续处理，退出登录将跳过未执行项。</p>
      <Table<Progress> rowKey="execution" size="small" dataSource={progress} pagination={{pageSize:10,showSizeChanger:false}} columns={[
        {title:'执行编号',dataIndex:'execution'},{title:'操作',render:(_,r)=>actions[r.action]}, {title:'进度',render:(_,r)=>labels[r.status]},
        {title:'结果',render:(_,r)=>r.message?outcomes[r.message] || r.message:'—'},
      ]}/>
    </> : rows && <>
      <div className={styles.reportControls} role="status"><strong>预计扣款 {points(charge/1e8)}</strong><strong>解冻 {points(release/1e8)}</strong>
        <span>保留冻结 {points(deferred.reduce((sum,r)=>sum+units(r.frozen??0),0)/1e8)}{deferred.some(r=>r.frozen==null)?'（不含无权查看）':''}</span></div>
      <p>{filter?.all?'全部筛选结果':'已选任务'} · 免计 {items.filter(r=>r.action==='RELEASE').length} 笔，按量结算 {items.filter(r=>r.action==='SETTLE').length} 笔，补查 {items.length-money.length} 笔，跳过 {rows.length-items.length} 笔</p>
      <Table<Row> rowKey="execution" size="small" dataSource={rows} pagination={{pageSize:8,showSizeChanger:false}} columns={[
        {title:'任务 / 执行',render:(_,r)=>`${r.scene??''} #${r.execution}`},{title:'成员 / 项目',render:(_,r)=>`${r.member??'—'} / ${r.project??'—'}`},
        {title:'当前冻结',dataIndex:'frozen',align:'right',render:points},{title:'预计扣款',dataIndex:'charge',align:'right',render:points},
        {title:'处理方式',render:(_,r)=>actions[r.action]},{title:'依据',dataIndex:'reason'},
      ]}/>
      <p className={styles.reviewNote}>仅处理有依据的待复核冻结。补查不重跑、不变更积分。需人工核账的记录请返回明细逐笔处理。</p>
      {!!items.length && <Input.TextArea aria-label="批量复核原因" placeholder="填写原因，将逐笔记录" maxLength={500} value={note} onChange={e=>setNote(e.target.value)} />}
    </>}
  </Modal>;
}
