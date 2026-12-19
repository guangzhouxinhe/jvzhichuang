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
type Row = { execution:number; revision:string; action:string; frozen:number; charge:number; reason:string; scene:string; member:string; project:string;
  memberId:number; issue:string; provider?:string; hours:number; manualBatch:boolean };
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
  const proof=['WAIVE','CHARGE'].includes(action);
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
        {action==='ABSORB' && <span>由平台承担剩余费用，系统自动生成复核单号。</span>}
        {proof && <Input aria-label="核账凭证" maxLength={300} placeholder="填写供应商账单号或核账凭证编号" value={evidence} onChange={e=>setEvidence(e.target.value)} />}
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
      {view.history.map(h=><p key={h.id} className={styles.reviewRecord}><strong>{outcomes[h.outcome] || h.outcome}</strong> · FH-{h.id} · {h.actor?`管理员 #${h.actor}`:'系统'} · {formatCommercialDate(h.created)}<br/>{h.reason}</p>)}
      {!view.history.length && <span>暂无复核记录</span>}
    </>}
  </Drawer>;
}
type Filter = {all:boolean; ids?:number[]; from?:string; to?:string; member?:number; project?:number};
type Progress = {execution:number; action:string; status:string; message?:string};
const labels:Record<string,string>={PENDING:'排队中',RUNNING:'处理中',SKIPPED:'已跳过',UNKNOWN:'待核实',DONE:'已处理'};
const facets = {issue:'异常原因',provider:'供应商',scene:'任务类型',age:'冻结时长'};
type Facet = keyof typeof facets;
const keys = Object.keys(facets) as Facet[];
function category(row:Row,key:Facet) {
  if(key==='age') return row.hours>=72?'72 小时及以上':row.hours>=24?'24 至不足 72 小时':'不足 24 小时';
  return row[key] || '未记录';
}
export function BatchReview({tenant,filter,batch,manual=false,remember,close}:{tenant:number; filter?:Filter; batch?:string; manual?:boolean; remember:(id:string)=>void; close:(refresh:boolean)=>void}) {
  const [rows,setRows]=useState<Row[]>();
  const [progress,setProgress]=useState<Progress[]>();
  const [error,setError]=useState('');
  const [saving,setSaving]=useState(false);
  const [note,setNote]=useState('');
  const [human,setHuman]=useState(manual);
  const [action,setAction]=useState('');
  const [evidence,setEvidence]=useState('');
  const [confirm,setConfirm]=useState(false);
  const [criteria,setCriteria]=useState<Partial<Record<Facet,string>>>({});
  const resetDecision=()=>{setAction('');setNote('');setEvidence('');setConfirm(false);};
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
  const candidates=(rows??[]).filter(r=>r.manualBatch && r.action==='MANUAL' && r.revision && r.frozen>0);
  const visible=human?candidates.filter(r=>keys.every(k=>!criteria[k] || criteria[k]===category(r,k))):rows??[];
  const items=human?visible:visible.filter(r=>eligible.includes(r.action) && r.revision);
  const members=new Set(items.map(r=>r.memberId)).size;
  const money=human?(['ABSORB','WAIVE'].includes(action)?items:[]):items.filter(r=>r.action!=='QUERY');
  const charge=money.reduce((sum,r)=>sum+units(r.charge),0);
  const release=money.reduce((sum,r)=>sum+units(r.frozen),0)-charge;
  const deferred=visible.filter(r=>!money.includes(r));
  const valid=!!items.length && !!note.trim() && !error && (!human || (!!action && (action!=='WAIVE' || !!evidence.trim())));
  const done=progress?.filter(row=>!['PENDING','RUNNING'].includes(row.status)).length??0;
  const submit=async()=>{
    if (!abort.current || !valid || saving || batch) return;
    if (human && !confirm) {setConfirm(true);return;}
    const {signal}=abort.current;
    abort.current=null;
    setSaving(true);
    try {
      const id=await review<string>(tenant,'batches',signal,{items:items.map(r=>({execution:r.execution,revision:r.revision,action:human?action:r.action})),
        note:note.trim(),...(human && action==='WAIVE'?{evidence:evidence.trim()}:{})});
      if (!signal.aborted) remember(id);
    } catch { if (!signal.aborted) setError('提交未确认，请先核对复核记录，避免重复提交。'); }
    finally { if(!signal.aborted) setSaving(false); }
  };
  return <Modal open width={1080} title={batch?'批量复核进度':human?confirm?'确认批量人工复核':'批量人工复核':'批量复核预览'}
    onCancel={()=>{if(!saving){if(confirm && !batch && !error)setConfirm(false);else close(!!batch || !!error);}}}
    mask={{closable:false}} closable={!saving} okText={human?confirm?`确认${action==='DEFER'?'保留冻结':'解冻'} ${items.length} 笔`:'核对处理结果':'确认提交后台'}
    cancelText={confirm?'返回修改':'取消'} onOk={submit} confirmLoading={saving}
    cancelButtonProps={{disabled:saving}} okButtonProps={{disabled:!valid}}
    footer={batch || error?<Button onClick={()=>close(true)}>关闭并刷新</Button>:undefined}>
    {error && <p role="alert">{error}</p>}
    {!error && !batch && !rows && <p role="status">正在核对冻结和调用记录…</p>}
    {batch ? <>
      <p>批次 {batch}</p>
      <p role="status">{progress?`已处理 ${done}/${progress.length} 笔，跳过 ${progress.filter(r=>r.status==='SKIPPED').length} 笔，待核实 ${progress.filter(r=>r.status==='UNKNOWN').length} 笔`:'正在读取进度…'} · 关闭窗口后继续处理，退出登录将跳过未执行项。</p>
      <Table<Progress> rowKey="execution" size="small" dataSource={progress} pagination={{pageSize:10,showSizeChanger:false}} columns={[
        {title:'执行编号',dataIndex:'execution'},{title:'操作',render:(_,r)=>actions[r.action]}, {title:'进度',render:(_,r)=>labels[r.status]},
        {title:'结果',render:(_,r)=>r.message?outcomes[r.message] || r.message:'—'},
      ]}/>
    </> : rows && <>
      {!confirm && <div className={styles.reportControls}>
        <span>{filter?.all?'全部筛选结果':'已选任务'} {rows.length} 笔</span>
        {human && <span>可批量人工复核 {candidates.length} 笔，排除 {rows.length-candidates.length} 笔</span>}
        {(human || candidates.length>0) && <Button onClick={()=>{setHuman(!human);resetDecision();setCriteria({});}}>
          {human?'返回规则复核':`批量人工复核（${candidates.length} 笔）`}</Button>}
      </div>}
      {human && !confirm && <div className={styles.batchFilters}>
        {keys.map(k=><Select key={k} allowClear aria-label={facets[k]} placeholder={facets[k]} value={criteria[k]}
          options={[...new Set(candidates.map(r=>category(r,k)))].map(value=>({value,label:value}))}
          onChange={value=>{setCriteria({...criteria,[k]:value});resetDecision();}}/>)}
        <Button onClick={()=>{setCriteria({});resetDecision();}}>重置筛选</Button>
      </div>}
      {human && <div className={styles.reviewNote}>
        {confirm?<><strong>{actions[action]}</strong> · {keys.map(k=>criteria[k]).filter(Boolean).join(' / ') || '全部可人工复核任务'}
          <p className={styles.reviewRecord}>原因：{note}{action==='WAIVE' && `；凭证：${evidence}`}</p></>:
          <Select aria-label="批量处理方式" placeholder="选择批量处理方式" className={styles.batchChoice} value={action || undefined}
            options={['ABSORB','WAIVE','DEFER'].map(value=>({value,label:actions[value]}))}
            onChange={value=>{resetDecision();setAction(value);}}/>}
        {action==='ABSORB'?'平台承担所列任务剩余费用，全部解冻，已扣不退。':action==='WAIVE'?'确认凭证覆盖本批每笔任务且供应商均未收费。':
          action==='DEFER'?'继续冻结并停止自动复核，后续由管理员处理。':'仅列出待人工核账且金额一致的任务。指定扣款请返回明细逐笔复核。'}
      </div>}
      <div className={styles.reportControls} role="status"><strong>{members} 人 · {items.length} 笔</strong>
        <strong>预计扣款 {points(charge/1e8)}</strong><strong>解冻 {points(release/1e8)}</strong>
        <span>保留冻结 {points(deferred.reduce((sum,r)=>sum+units(r.frozen??0),0)/1e8)}{deferred.some(r=>r.frozen==null)?'（不含无权查看）':''}</span></div>
      {!human && <p>免计 {items.filter(r=>r.action==='RELEASE').length} 笔，按量结算 {items.filter(r=>r.action==='SETTLE').length} 笔，补查 {items.length-money.length} 笔，跳过 {rows.length-items.length} 笔</p>}
      <Table<Row> rowKey="execution" size="small" dataSource={visible} pagination={{pageSize:6,showSizeChanger:false}}
        locale={{emptyText:candidates.length?'没有符合筛选条件的记录':'没有可批量处理的任务'}} columns={[
        {title:'任务 / 执行',width:142,render:(_,r)=>`${r.scene??''} #${r.execution}`},{title:'成员 / 项目',width:185,render:(_,r)=>`${r.member??'—'} / ${r.project??'—'}`},
        {title:'当前冻结',width:124,dataIndex:'frozen',align:'right',render:points},
        {title:human?'供应商':'预计扣款',width:116,align:human?'left':'right',render:(_,r)=>human?category(r,'provider'):points(r.charge)},
        {title:human?'异常 / 冻结时长':'处理方式',width:155,render:(_,r)=>human?`${r.issue} · ${r.hours} 小时`:r.action==='MANUAL' && !r.manualBatch?'需逐笔复核':actions[r.action]},
        {title:'依据',dataIndex:'reason'},
      ]}/>
      {!human && <p className={styles.reviewNote}>补查不重跑、不变更积分。待人工核账的任务可切换到批量人工复核，金额不一致的任务需逐笔核对。</p>}
      {!!items.length && !confirm && <div className={styles.batchInputs}>
        {human && action==='WAIVE' && <Input aria-label="批量核账凭证" maxLength={300} placeholder="填写覆盖本批全部任务的账单号或核账凭证编号" value={evidence} onChange={e=>setEvidence(e.target.value)}/>}
        <Input.TextArea aria-label="批量复核原因" placeholder="填写统一复核原因，系统将逐笔生成复核单号" maxLength={500} value={note} onChange={e=>setNote(e.target.value)} />
      </div>}
    </>}
  </Modal>;
}
