import { history, request, useAccess, useModel } from '@umijs/max';
import { Button, Drawer, Input, Modal, Select, Table, Tabs } from 'antd';
import { useEffect, useRef, useState } from 'react';
import type { ApiResponse } from '@/services/account-team/types';
import ScriptTaskRecovery from '../tasks/ScriptTaskRecovery';
import { reviewScriptSettlement, type ScriptRecovery, taskDetail } from '../tasks/service';
import styles from './index.less';
import { formatCommercialDate } from './purchasePresentation';

type Totals = { label?: string; id?: number; count: number; spent: number; frozen: number; pending: number; review: number };
type Detail = { execution: number; task?: number; member: string; project: string; scene: string; model: string;
  status: string; spent: number; frozen: number; created: string };
type Report = { team: boolean; totals: Totals; groups: Totals[]; rows: Detail[]; total: number };
const states: Record<string, string> = { ALL: '全部状态', FROZEN: '冻结与待复核', RESERVED: '待结算', SETTLEMENT_REVIEW_REQUIRED: '待复核',
  SETTLED: '已结算', RELEASED: '已释放', REFUNDED: '已退款' };
const dimensions: Record<string, string> = { member: '成员', project: '项目', scene: '业务类型', model: '模型', episode: '剧集', shot: '分镜' };
const points = (value: number) => Number(value).toLocaleString('zh-CN', { maximumFractionDigits: 8 });
const numeric = [
  { title: '实际消耗', dataIndex: 'spent', align: 'right' as const, render: points },
  { title: '当前冻结', dataIndex: 'frozen', align: 'right' as const, render: points },
];
type Review = { id: number; time: string; automatic: boolean; outcome: string; execution: number;
  task: number; member?: string; project?: string };
type Selection = { task: number; execution: number };

type Check = { row: Detail; message: string; version?: number; outcome?: 'released' | 'unknown' };
async function checkRelease(tenant: number, row: Detail, signal: AbortSignal): Promise<Check> {
  if (!row.task) return { row, message: '非剧本解析或已不是当前执行' };
  const key = `SCRIPT_ANALYSIS:${row.task}`;
  try {
    const detail = await taskDetail(tenant, key, signal);
    const recovery = detail.scriptRecovery;
    if (detail.taskKey !== key || recovery?.executionId !== row.execution) return { row, message: '执行已变更或无权查看' };
    const s = recovery.settlement;
    if (s.status !== 'SETTLEMENT_REVIEW_REQUIRED' || s.frozenPoints !== row.frozen) return { row, message: '状态或冻结积分已变更' };
    if (!s.canReview) return { row, message: '无复核权限' };
    if (s.reason === 'SETTLE') return { row, message: '需按用量结算，请单笔复核' };
    if (s.reason !== 'RELEASE' || !s.version) return { row, message: '用量未核实，保留冻结' };
    return { row, message: '工具协议明确拒绝，可解冻', version: s.version };
  } catch {
    return { row, message: '读取失败，请检查权限或刷新' };
  }
}

function BatchRelease({ tenant, rows, close }: {
  tenant: number; rows: Detail[]; close: (refresh: boolean) => void;
}) {
  const [checks, setChecks] = useState<Check[]>([]);
  const [note, setNote] = useState('');
  const [phase, setPhase] = useState<'checking' | 'ready' | 'saving' | 'done'>('checking');
  const controller = useRef<AbortController | null>(null);
  useEffect(() => {
    const abort = new AbortController();
    controller.current = abort;
    async function preview() {
      for (const row of rows) {
        const check = await checkRelease(tenant, row, abort.signal);
        if (abort.signal.aborted) return;
        setChecks(old => [...old, check]);
      }
      setPhase('ready');
    }
    void preview();
    return () => abort.abort();
  }, [tenant, rows]);

  const eligible = checks.filter(item => item.version !== undefined);
  const amount = eligible.reduce((sum, item) => sum + item.row.frozen, 0);
  const saving = phase === 'saving';
  const done = phase === 'done';
  const canSubmit = phase === 'ready' && eligible.length > 0 && !!note.trim();
  const submit = async () => {
    if (!controller.current || !canSubmit) return;
    const { signal } = controller.current;
    controller.current = null;
    setPhase('saving');
    for (const { row, version } of eligible) {
      if (signal.aborted) return;
      const current = await checkRelease(tenant, row, signal);
      if (signal.aborted) return;
      let result: Check = { row, message: current.version ? '复核依据已变化，已跳过' : current.message };
      if (version !== undefined && current.version === version) {
        const key = `SCRIPT_ANALYSIS:${row.task}`;
        try {
          const updated = await reviewScriptSettlement(tenant, key, {
            executionId: row.execution, version, action: 'RELEASE', note: `批量解冻：${note.trim()}`,
          });
          const recovery = updated.scriptRecovery;
          result = updated.taskKey === key && recovery?.executionId === row.execution &&
            recovery.settlement.status === 'RELEASED' && recovery.settlement.frozenPoints === 0
            ? { row, outcome: 'released', message: '已解冻' }
            : { row, outcome: 'unknown', message: '结果待核实，请刷新查看' };
        } catch {
          result = { row, outcome: 'unknown', message: '提交未确认，请核对复核记录' };
        }
      }
      setChecks(old => old.map(item => item.row.execution === row.execution ? result : item));
    }
    setPhase('done');
  };
  const released = checks.filter(item => item.outcome === 'released').length;
  const unknown = checks.filter(item => item.outcome === 'unknown').length;
  return <Modal open title="批量复核解冻" width={720} onCancel={() => { if (!saving) close(done); }}
    closable={!saving} keyboard={!saving} mask={{ closable: false }}
    footer={done ? <Button type="primary" onClick={() => close(true)}>完成并刷新</Button> : undefined}
    cancelButtonProps={{ disabled: saving }} okButtonProps={{ disabled: !canSubmit }} confirmLoading={saving}
    okText="确认解冻" cancelText="取消" onOk={submit}>
    <p role="status"><strong>
      {phase === 'checking' ? `正在复核 ${checks.length}/${rows.length} 笔` :
        done ? `已解冻 ${released} 笔，跳过 ${rows.length - released - unknown} 笔，待核实 ${unknown} 笔` :
        saving ? `正在处理，剩余 ${eligible.length} 笔` :
        `可解冻 ${eligible.length} 笔，共 ${points(amount)} 积分，跳过 ${rows.length - eligible.length} 笔`}
    </strong></p>
    <Table<Check> size="small" rowKey={item => item.row.execution} dataSource={checks} pagination={false}
      scroll={{ y: 320 }} columns={[
        { title: '任务', render: (_, { row }) => `${row.scene} #${row.task ?? row.execution}` },
        { title: '成员', render: (_, { row }) => row.member },
        { title: '原冻结积分', align: 'right', render: (_, { row }) => points(row.frozen) },
        { title: '复核结果', dataIndex: 'message' },
      ]} />
    {phase === 'ready' && eligible.length > 0 && <>
      <p>仅解冻已确认免计的剩余积分，保留此前已扣积分。复核原因将逐笔记录。</p>
      <Input.TextArea aria-label="批量复核原因" placeholder="填写复核原因" maxLength={495}
        value={note} onChange={event => setNote(event.target.value)} />
    </>}
  </Modal>;
}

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

function ReviewHistory({ tenant, open, revision }: { tenant: number; open?: (row: Selection) => void; revision: number }) {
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
      <span>按复核时间倒序，显示本团队全部时间的剧本解析复核结果。</span>
    </div>
    {error ? <p role="alert">复核记录加载失败，请刷新重试。</p> :
      <Table<Review> rowKey="id" size="small" loading={!data} dataSource={data?.rows}
        locale={{ emptyText: '暂无符合条件的复核记录' }}
        pagination={{ current: query.page, total: data?.total, pageSize: 20, showSizeChanger: false,
          onChange: page => setQuery({ ...query, page }) }}
        columns={[
          { title: '复核时间', dataIndex: 'time', render: formatCommercialDate },
          { title: '复核方式', render: (_, row) => row.automatic ? '自动复核' : '人工复核' },
          { title: '成员', render: (_, row) => row.member || '—' },
          { title: '项目', render: (_, row) => row.project || '—' },
          { title: '任务', render: (_, row) => open ?
            <Button type="link" onClick={() => open(row)}>剧本解析 #{row.task}</Button> : `剧本解析 #${row.task}` },
          { title: '复核结果', render: (_, row) => row.outcome === 'DEFERRED' ? '保留冻结' : states[row.outcome] || row.outcome },
        ]} />}
  </>;
}

function ReportForTeam({ tenant, name }: { tenant: number; name: string }) {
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
  const [batch, setBatch] = useState(false);
  const active = tab === 'team' && !data?.team ? 'mine' : tab || (data?.team ? 'team' : 'mine');
  const frozen = active === 'frozen';
  const canBatch = frozen && data?.team && access.canReviewScriptSettlement;
  const change = (update: Partial<typeof query>) => {
    setSelected([]);
    setBatch(false);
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
    {row && <SettlementDrawer key={row.execution} tenant={tenant} row={row} close={() => setRow(undefined)}
      refresh={() => active === 'history' ? setRevision(n => n + 1) : change({ page: 1 })} />}
    {active === 'history' ? <ReviewHistory tenant={tenant} revision={revision} open={access.canViewProductionTasks ? setRow : undefined} /> : <>
      <div className={styles.reportControls}>
        任务创建时间 <input type="date" aria-label="开始日期" value={query.from} max={query.to}
          onChange={e => change({ from: e.target.value })} /> 至
        <input type="date" aria-label="结束日期" value={query.to} min={query.from} onChange={e => change({ to: e.target.value })} />
        <Button onClick={() => change({ from: '', to: '' })}>全部时间</Button>
        <Button onClick={() => change({ page: query.page })}>刷新</Button>
      </div>
    {frozen && <p className={styles.reviewNote}>剧本解析会自动复核近期新增的待复核任务。历史任务需人工复核，用量未核实前保留冻结。</p>}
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
          <Button type="primary" disabled={loading || !selected.length} onClick={() => setBatch(true)}>批量复核解冻</Button>
          <span>本页已选 {selected.length} 笔。仅解冻已确认免计的剧本解析，其他任务会列出跳过原因。</span>
          {batch && <BatchRelease tenant={tenant} rows={selected} close={refresh => {
            setBatch(false);
            setSelected([]);
            if (refresh) change({ page: 1 });
          }} />}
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
            { title: '任务', render: (_, row) => row.task && access.canViewProductionTasks ?
              <Button type="link" onClick={() => setRow({ task: Number(row.task), execution: row.execution })}>
                {row.scene} #{row.task} · {row.status === 'SETTLEMENT_REVIEW_REQUIRED' ? '查看复核' : '查看结算'}</Button> : `${row.scene} #${row.execution}` },
            { title: '模型', dataIndex: 'model' }, ...numeric,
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
  return tenant ? <ReportForTeam key={tenant} tenant={tenant} name={initialState?.tenants?.find(t => t.id === tenant)?.name ?? '当前团队'} /> : null;
}
