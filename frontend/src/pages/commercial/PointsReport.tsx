import { history, request, useAccess, useModel } from '@umijs/max';
import { Button, Drawer, Select, Table, Tabs } from 'antd';
import { useEffect, useState } from 'react';
import type { ApiResponse } from '@/services/account-team/types';
import ScriptTaskRecovery from '../tasks/ScriptTaskRecovery';
import { type ScriptRecovery, taskDetail } from '../tasks/service';
import { BatchReview, outcomes, ReviewDrawer } from './PointReview';
import styles from './index.less';
import { formatCommercialDate } from './purchasePresentation';

type Totals = { label?: string; id?: number; count: number; spent: number; frozen: number; pending: number; review: number };
type Detail = { execution: number; task?: number; member: string; project: string; scene: string; model: string;
  status: string; spent: number; frozen: number; created: string; issue?:string; frozenSince?:string };
type Report = { team: boolean; totals: Totals; groups: Totals[]; rows: Detail[]; total: number };
const states: Record<string, string> = { ALL: '全部状态', FROZEN: '冻结与待复核', RESERVED: '待结算', SETTLEMENT_REVIEW_REQUIRED: '待复核',
  SETTLED: '已结算', RELEASED: '已释放', REFUNDED: '已退款' };
const dimensions: Record<string, string> = { member: '成员', project: '项目', scene: '业务类型', model: '模型', episode: '剧集', shot: '分镜' };
const points = (value: number) => Number(value).toLocaleString('zh-CN', { maximumFractionDigits: 8 });
function age(row:Detail) {
  if (row.status!=='SETTLEMENT_REVIEW_REQUIRED' || !(row.frozen>0) || !row.frozenSince) return '—';
  const hours=Math.max(0,Math.floor((Date.now()-Date.parse(row.frozenSince.replace(' ','T')+'+08:00'))/3600000));
  return <span>{row.issue} · {hours>=72?<strong>超期 {Math.floor(hours/24)} 天</strong>:hours>=24?'超过 24 小时':hours?hours+' 小时':'不到 1 小时'}</span>;
}
const numeric = [
  { title: '实际消耗', dataIndex: 'spent', align: 'right' as const, render: points },
  { title: '当前冻结', dataIndex: 'frozen', align: 'right' as const, render: points },
];
type Review = { id: number; time: string; automatic: boolean; outcome: string; execution: number;
  task: number; script?:boolean; scene:string; member?: string; project?: string };
type Selection = { task: number; execution: number; scene:string };

function SettlementDrawer({ tenant, row, close, refresh }: {
  tenant: number; row: Selection; close: () => void; refresh: () => void;
}) {
  const key = `SCRIPT_ANALYSIS:${row.task}`;
  const [recovery, setRecovery] = useState<ScriptRecovery>();
  const [error, setError] = useState('');
  useEffect(() => {
    const abort = new AbortController();
    taskDetail(tenant, key, abort.signal).then(detail => {
      if (abort.signal.aborted) return;
      if (detail.scriptRecovery?.executionId !== row.execution) {
        setError('当前执行记录已变更或无权查看，请关闭后刷新报表。');
        return;
      }
      setRecovery(detail.scriptRecovery);
    }).catch(() => {
      if (!abort.signal.aborted) setError('无法加载积分结算，请检查任务和项目权限后重试。');
    });
    return () => abort.abort();
  }, [tenant, key, row.execution]);
  return <Drawer open size={520} onClose={close} title={`剧本解析 #${row.task}`} loading={!recovery && !error}>
    {error && <p role="alert">{error}</p>}
    <Button type="link" onClick={() => history.push(`/tasks?task=${key}`)}>在任务中心查看详情</Button>
    {recovery && <ScriptTaskRecovery tenant={tenant} task={key}
      recovery={{ executionId: recovery.executionId, settlement: recovery.settlement }}
      onUpdated={updated => {
        if (updated.scriptRecovery?.executionId === row.execution) setRecovery(updated.scriptRecovery);
        else close();
        refresh();
      }} />}
  </Drawer>;
}

function ReviewHistory({ tenant, open, revision, all }: { all:boolean; tenant: number; open?: (row: Selection) => void; revision: number }) {
  const [query, setQuery] = useState({ source: 'ALL', page: 1 });
  const [data, setData] = useState<{ rows: Review[]; total: number }>();
  const [error, setError] = useState(false);
  useEffect(() => {
    const abort = new AbortController();
    setData(undefined);
    setError(false);
    request<ApiResponse<{ rows: Review[]; total: number }>>(`/api/tenants/${tenant}/points/reviews`, {
      params: query, signal: abort.signal,
    }).then(response => {
      if (!abort.signal.aborted) {
        setData(response.data);
        setError(!response.data);
      }
    }).catch(() => { if (!abort.signal.aborted) setError(true); });
    return () => abort.abort();
  }, [tenant, query, revision]);
  return <>
    <div className={styles.reportControls}>
      <Select aria-label="复核方式" value={query.source} onChange={source => setQuery({ source, page: 1 })}
        options={[{ value: 'ALL', label: '全部方式' }, { value: 'AUTO', label: '自动复核' }, { value: 'MANUAL', label: '人工复核' }]} />
      <Button onClick={() => setQuery({ ...query })}>刷新</Button>
      <span>按复核时间倒序，显示本团队全部业务的复核结果。</span>
    </div>
    {error ? <p role="alert">复核记录加载失败，请刷新重试。</p> :
      <Table<Review> rowKey="id" size="small" loading={!data} dataSource={data?.rows}
        locale={{ emptyText: '暂无符合条件的复核记录' }}
        pagination={{ current: query.page, total: data?.total, pageSize: 20, showSizeChanger: false,
          onChange: page => setQuery({ ...query, page }) }}
        columns={[
          { title: '复核单号', render: (_, row) => `FH-${row.id}` },
          { title: '复核时间', dataIndex: 'time', render: formatCommercialDate },
          { title: '复核方式', render: (_, row) => row.automatic ? '自动复核' : '人工复核' },
          { title: '成员', render: (_, row) => row.member || '—' },
          { title: '项目', render: (_, row) => row.project || '—' },
          { title: '任务', render: (_, row) => open && (all || row.script) ?
            <Button type="link" onClick={() => open(row)}>{row.scene} #{row.script ? row.task : row.execution}</Button> : `${row.scene} #${row.script ? row.task : row.execution}` },
          { title: '复核结果', render: (_, row) => outcomes[row.outcome] || states[row.outcome] || row.outcome },
        ]} />}
  </>;
}

function ReportForTeam({ tenant, name, storage }: { tenant: number; name: string; storage:string }) {
  const access = useAccess();
  const [query, setQuery] = useState(() => ({ from: new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }).slice(0,7)+'-01',
    to: '', page: 1, dimension: 'member', state: 'ALL', mine: false, member: undefined as number | undefined, project: undefined as number | undefined }));
  const [data, setData] = useState<Report>();
  const [error, setError] = useState(false);
  const [loading, setLoading] = useState(true);
  const [focus, setFocus] = useState('');
  const [row, setRow] = useState<Selection>();
  const [revision, setRevision] = useState(0);
  const [tab, setTab] = useState('');
  const [selected, setSelected] = useState<Detail[]>([]);
  const [batch,setBatch]=useState<{filter?:Parameters<typeof BatchReview>[0]['filter']; id?:string; manual?:boolean}>();
  const selectedFilter={all:false,ids:selected.map(s=>s.execution)};
  const allFilter={all:true,from:query.from || undefined,to:query.to || undefined,member:query.member,project:query.project};
  const [last,setLast]=useState(()=>sessionStorage.getItem(storage));
  const active = tab === 'team' && !data?.team ? 'mine' : tab || (data?.team ? 'team' : 'mine');
  const frozen = active === 'frozen';
  const canReview=!!data?.team && access.canReviewPoints;
  const canBatch=frozen && canReview;
  const change = (update: Partial<typeof query>) => {
    setSelected([]);
    setBatch(undefined);
    setQuery(old => ({ ...old, page: 1, ...update }));
  };
  useEffect(() => {
    if (tab === 'history') return;
    const abort = new AbortController();
    setLoading(true);
    setError(false);
    request<ApiResponse<Report>>(`/api/tenants/${tenant}/points/report`, {
      params: { ...query, from: query.from || undefined, to: query.to || undefined }, signal: abort.signal,
    }).then(response => {
      if (!abort.signal.aborted) {
        setData(response.data);
        setError(!response.data);
      }
    }).catch(() => { if (!abort.signal.aborted) setError(true); })
      .finally(() => { if (!abort.signal.aborted) setLoading(false); });
    return () => abort.abort();
  }, [tenant, query, tab]);
  const clear = { member: undefined, project: undefined };
  const totals = loading ? undefined : data?.totals;
  const switchTab = (key: string) => {
    setFocus('');
    setTab(key);
    setRow(undefined);
    change({ ...clear, mine: key === 'mine', state: key === 'frozen' ? 'FROZEN' : 'ALL',
      ...(key === 'frozen' ? { from: '', to: '' } : {}), dimension: 'member' });
  };
  return <div className={styles.billingReport}>
    <Tabs aria-label="计费报表分类" activeKey={active} onChange={switchTab} items={[
      { key: 'mine', label: '个人消耗' },
      ...(data?.team ? [{ key: 'team', label: '团队消耗' }] : []),
      { key: 'frozen', label: '冻结与待复核' },
      ...(data?.team ? [{ key: 'history', label: '复核记录' }] : []),
    ]} tabBarExtraContent={name} />
    {row && canReview && <ReviewDrawer key={row.execution} tenant={tenant} scene={row.scene} execution={row.execution} close={()=>setRow(undefined)}
      refresh={()=>active==='history'?setRevision(n=>n+1):change({page:query.page})} />}
    {row && !canReview && !!row.task && <SettlementDrawer key={row.execution} tenant={tenant} row={row} close={() => setRow(undefined)}
      refresh={() => active === 'history' ? setRevision(n => n + 1) : change({ page: 1 })} />}
    {active === 'history' ? <ReviewHistory all={canReview} tenant={tenant} revision={revision} open={access.canViewProductionTasks ? setRow : undefined} /> : <>
      <div className={styles.reportControls}>
        任务创建时间 <input type="date" aria-label="开始日期" value={query.from} max={query.to}
          onChange={e => change({ from: e.target.value })} /> 至
        <input type="date" aria-label="结束日期" value={query.to} min={query.from} onChange={e => change({ to: e.target.value })} />
        <Button onClick={() => change({ from: '', to: '' })}>全部时间</Button>
        <Button onClick={() => change({ page: query.page })}>刷新</Button>
      </div>
    {frozen && <p className={styles.reviewNote}>待结算是正常预占。新增剧本解析、图片及视频异常会自动核对，历史异常需人工复核。未确认费用前保留冻结。</p>}
    {error ? <p role="alert">报表加载失败，请检查日期范围或刷新重试。</p> : <>
      <div className={styles.reportControls}>
        <strong>{data?.team && !query.mine ? '团队' : '我的'}消耗 {totals ? points(totals.spent) : '—'}</strong>
        <span>冻结 {totals ? points(totals.frozen) : '—'}</span>
        <Button type="text" onClick={() => change({ state: 'RESERVED' })}>待结算 {totals?.pending ?? '—'} 笔</Button>
        <Button type="text" danger={!!totals?.review} onClick={() => change({ state: 'SETTLEMENT_REVIEW_REQUIRED' })}>待复核 {totals?.review ?? '—'} 笔</Button>
        {focus && <Button onClick={() => { setFocus(''); change(clear); }}>{focus} ×</Button>}
        <Select aria-label="结算状态" value={query.state} options={Object.entries(states)
          .filter(([value]) => frozen ? ['FROZEN', 'RESERVED', 'SETTLEMENT_REVIEW_REQUIRED'].includes(value) : value !== 'FROZEN')
          .map(([value,label]) => ({value,label}))}
          onChange={state => change({ state })} />
        <Select aria-label="统计维度" value={query.dimension} options={Object.entries(dimensions).map(([value,label]) => ({value,label:'按'+label}))}
          onChange={dimension => change({ dimension })} />
      </div>
      <section className={styles.accountSection}>
        <Table<Totals> rowKey={row => `${row.id}:${row.label}`} size="small" loading={loading} dataSource={loading ? [] : data?.groups}
          pagination={{ pageSize: 8, hideOnSinglePage: true, showSizeChanger: false }} columns={[
            { title: dimensions[query.dimension], render: (_, row) => {
              const label = row.label || '未关联'+dimensions[query.dimension];
              return row.id && ['member','project'].includes(query.dimension) ?
                <Button type="link" onClick={() => { setFocus(label); change({ ...clear, [query.dimension]: row.id }); }}>{label}</Button> : label;
            } },
            { title: '任务数', dataIndex: 'count' }, ...numeric,
            { title: '待结算', dataIndex: 'pending' }, { title: '待复核', dataIndex: 'review' },
          ]} />
        <h3>任务明细 · {states[query.state]}（{data?.total ?? 0}）</h3>
        {canBatch && <div className={styles.reportControls}>
          <Button type="primary" disabled={loading || !selected.length} onClick={()=>setBatch({filter:selectedFilter})}>批量复核解冻</Button>
          <Button disabled={loading || query.state==='RESERVED' || !totals?.review} onClick={()=>setBatch({filter:allFilter})}>复核全部筛选结果</Button>
          <Button disabled={loading || query.state==='RESERVED' || !totals?.review}
            onClick={()=>setBatch({manual:true,filter:selected.length?selectedFilter:allFilter})}>批量人工复核 · {selected.length?`已选 ${selected.length} 笔`:'全部筛选结果'}</Button>
          {last && <Button onClick={()=>setBatch({id:last})}>最近批次进度</Button>}
          <span>本页已选 {selected.length} 笔 · 仅处理待复核且仍有冻结的任务，每批最多 500 笔。</span>
          {batch && <BatchReview tenant={tenant} filter={batch.filter} batch={batch.id} manual={batch.manual} remember={id=>{
            setLast(id);setBatch({id});sessionStorage.setItem(storage,id);
          }} close={refresh=>{setBatch(undefined);setSelected([]);if(refresh)change({page:query.page});}}/>}
        </div>}
        <Table<Detail> rowKey="execution" size="small" loading={loading} dataSource={loading ? [] : data?.rows}
          rowSelection={canBatch ? {
            selectedRowKeys: selected.map(item => item.execution),
            onChange: (_, items) => setSelected(items),
            getCheckboxProps: item => ({
              disabled: item.status !== 'SETTLEMENT_REVIEW_REQUIRED' || !(item.frozen > 0),
              'aria-label': `选择执行 #${item.execution}`,
            }),
          } : undefined}
          pagination={{ current: query.page, total: data?.total, pageSize: 20, showSizeChanger: false, onChange: page => change({ page }) }}
          columns={[
            { title: '创建时间', dataIndex: 'created', render: formatCommercialDate },
            { title: '成员', dataIndex: 'member' }, { title: '项目', render: (_, row) => row.project || '—' },
            { title: '任务', render: (_, row) => canReview || (row.task && access.canViewProductionTasks) ?
              <Button type="link" onClick={() => setRow({ task: Number(row.task || 0), execution: row.execution, scene:row.scene })}>
                {row.scene} #{row.task || row.execution} · {row.status === 'SETTLEMENT_REVIEW_REQUIRED' && row.frozen>0 ? '查看复核' : '查看结算'}</Button> : `${row.scene} #${row.execution}` },
            { title: '模型', dataIndex: 'model' }, ...numeric,
            ...(frozen?[{title:'异常 / 预占时长',render:(_:unknown,row:Detail)=>age(row)}]:[]),
            { title: '结算状态', render: (_, row) => states[row.status] || row.status },
          ]} />
      </section>
    </>}
    </>}
  </div>;
}
export default function PointsReport() {
  const { initialState } = useModel('@@initialState');
  const tenant = initialState?.currentTenantId;
  const storage='point-review:'+tenant+':'+initialState?.currentUser?.userid;
  return tenant ? <ReportForTeam key={storage} storage={storage} tenant={tenant} name={initialState?.tenants?.find(t => t.id === tenant)?.name ?? '当前团队'} /> : null;
}
