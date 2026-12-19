import { history, request, useAccess, useModel } from '@umijs/max';
import { Button, Select, Table } from 'antd';
import { useEffect, useState } from 'react';
import type { ApiResponse } from '@/services/account-team/types';
import styles from './index.less';
import { formatCommercialDate } from './purchasePresentation';

type Totals = { label?: string; id?: number; count: number; spent: number; frozen: number; pending: number; review: number };
type Detail = { execution: number; task?: number; member: string; project: string; scene: string; model: string;
  status: string; spent: number; frozen: number; created: string };
type Report = { team: boolean; totals: Totals; groups: Totals[]; rows: Detail[]; total: number };
const states: Record<string, string> = { ALL: '全部状态', RESERVED: '待结算', SETTLEMENT_REVIEW_REQUIRED: '待复核',
  SETTLED: '已结算', RELEASED: '已释放', REFUNDED: '已退款' };
const dimensions: Record<string, string> = { member: '成员', project: '项目', scene: '业务类型', model: '模型', episode: '剧集', shot: '分镜' };
const points = (value: number) => Number(value).toLocaleString('zh-CN', { maximumFractionDigits: 8 });
const numeric = [
  { title: '实际消耗', dataIndex: 'spent', align: 'right' as const, render: points },
  { title: '当前冻结', dataIndex: 'frozen', align: 'right' as const, render: points },
];
function ReportForTeam({ tenant, name }: { tenant: number; name: string }) {
  const access = useAccess();
  const [query, setQuery] = useState(() => ({ from: new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }).slice(0,7)+'-01',
    to: '', page: 1, dimension: 'member', state: 'ALL', mine: false, member: undefined as number | undefined, project: undefined as number | undefined }));
  const [data, setData] = useState<Report>();
  const [error, setError] = useState(false);
  const [loading, setLoading] = useState(true);
  const [focus, setFocus] = useState('');
  const change = (update: Partial<typeof query>) => setQuery(old => ({ ...old, page: 1, ...update }));
  useEffect(() => {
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
  }, [tenant, query]);
  const clear = { member: undefined, project: undefined };
  const totals = data?.totals;
  return <div className={styles.records}>
    <div className={styles.recordsHeading}>
      <h2>积分报表 · {name}</h2>
      <div className={styles.reportControls}>
        {data?.team && <Select aria-label="查询范围" value={query.mine ? 'mine' : 'team'}
          options={[{ value: 'team', label: '全团队' }, { value: 'mine', label: '仅本人' }]}
          onChange={scope => { setFocus(''); change({ ...clear, mine: scope === 'mine' }); }} />}
        任务创建时间 <input type="date" aria-label="开始日期" value={query.from} max={query.to}
          onChange={e => change({ from: e.target.value })} /> 至
        <input type="date" aria-label="结束日期" value={query.to} min={query.from} onChange={e => change({ to: e.target.value })} />
        <Button onClick={() => change({ from: '', to: '' })}>全部时间</Button>
        <Button onClick={() => change({ page: query.page })}>刷新</Button>
      </div>
    </div>
    {error ? <p role="alert">报表加载失败，请检查日期范围或刷新重试。</p> : <>
      <div className={styles.reportControls}>
        <strong>{data?.team && !query.mine ? '团队' : '我的'}消耗 {totals ? points(totals.spent) : '—'}</strong>
        <span>冻结 {totals ? points(totals.frozen) : '—'}</span>
        <Button type="text" onClick={() => change({ state: 'RESERVED' })}>待结算 {totals?.pending ?? '—'} 笔</Button>
        <Button type="text" danger={!!totals?.review} onClick={() => change({ state: 'SETTLEMENT_REVIEW_REQUIRED' })}>待复核 {totals?.review ?? '—'} 笔</Button>
        {focus && <Button onClick={() => { setFocus(''); change(clear); }}>{focus} ×</Button>}
        <Select aria-label="结算状态" value={query.state} options={Object.entries(states).map(([value,label]) => ({value,label}))}
          onChange={state => change({ state })} />
        <Select aria-label="统计维度" value={query.dimension} options={Object.entries(dimensions).map(([value,label]) => ({value,label:'按'+label}))}
          onChange={dimension => change({ dimension })} />
      </div>
      <section className={styles.accountSection}>
        <Table<Totals> rowKey={row => `${row.id}:${row.label}`} size="small" loading={loading} dataSource={data?.groups}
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
        <Table<Detail> rowKey="execution" size="small" loading={loading} dataSource={data?.rows}
          pagination={{ current: query.page, total: data?.total, pageSize: 20, showSizeChanger: false, onChange: page => change({ page }) }}
          columns={[
            { title: '创建时间', dataIndex: 'created', render: formatCommercialDate },
            { title: '成员', dataIndex: 'member' }, { title: '项目', render: (_, row) => row.project || '—' },
            { title: '任务', render: (_, row) => row.task && access.canViewProductionTasks ?
              <Button type="link" onClick={() => history.push(`/tasks?scope=${data?.team && !query.mine ? 'team' : 'mine'}&task=SCRIPT_ANALYSIS:${row.task}`)}>
                {row.scene} #{row.task} · 查看详情</Button> : `${row.scene} #${row.execution}` },
            { title: '模型', dataIndex: 'model' }, ...numeric,
            { title: '结算状态', render: (_, row) => states[row.status] || row.status },
          ]} />
      </section>
    </>}
  </div>;
}
export default function PointsReport() {
  const { initialState } = useModel('@@initialState');
  const tenant = initialState?.currentTenantId;
  return tenant ? <ReportForTeam key={tenant} tenant={tenant} name={initialState?.tenants?.find(t => t.id === tenant)?.name ?? '当前团队'} /> : null;
}
