import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import PointsReport from './PointsReport';

const api = vi.hoisted(() => ({ request: vi.fn(), tenant: 10, detail: vi.fn(), review: vi.fn(), admin: true }));
beforeEach(() => {
  vi.resetAllMocks();
  sessionStorage.clear();
  api.tenant = 10;
  api.admin = true;
});
vi.mock('@umijs/max', () => ({
  request: api.request, useAccess: () => ({ canViewProductionTasks: true, canReviewPoints: api.admin }),
  useModel: () => ({ initialState: { currentTenantId: api.tenant } }),
}));
vi.mock('../tasks/service', () => ({ taskDetail: api.detail, reviewScriptSettlement: api.review }));
vi.mock('../tasks/ScriptTaskRecovery', () => ({ default: () => <div>复核操作</div> }));

async function openFrozen() {
  const rows = Array.from({ length: 10 }, (_, i) => ({
    task: i === 7 ? undefined : i + 1, execution: 100 + i, scene: i === 7 ? '视频' : '剧本解析',
    status: i === 8 ? 'RESERVED' : 'SETTLEMENT_REVIEW_REQUIRED', spent: 1, frozen: i === 9 ? 0 : 1.25,
  }));
  api.request.mockResolvedValue({ data: { team: true, totals: {review:9,spent:1,frozen:8}, groups: [], rows, total: rows.length } });
  const view = render(<PointsReport />);
  await screen.findByText('团队消耗');
  fireEvent.click(screen.getByText('冻结与待复核'));
  await screen.findByText(/任务明细 · 冻结与待复核/);
  return view;
}

it('displays rounded report totals without hiding a small hold', async () => {
  const totals = { spent: 5492297.2983631, frozen: 0.00000001, pending: 0, review: 1 };
  api.request.mockResolvedValue({ data: { team: true, totals, groups: [{ ...totals, label: '项目' }], rows: [], total: 0 } });
  render(<PointsReport />);
  await screen.findByText('团队消耗 5,492,297');
  expect(screen.getByText('冻结 <1')).toBeInTheDocument();
  expect(screen.getByText('5,492,297')).toBeInTheDocument();
  expect(screen.getByText('<1')).toBeInTheDocument();
});

it('previews across pages and submits only the eligible immutable decisions', async () => {
  await openFrozen();
  expect(await screen.findByLabelText('选择执行 #108')).toBeDisabled();
  expect(screen.getByLabelText('选择执行 #109')).toBeDisabled();
  const rows=['RELEASE','SETTLE','QUERY','MANUAL'].map((action,i)=>({execution:i+1,action,revision:'v'+i,frozen:2,charge:i===1?0.75:0}));
  api.request.mockResolvedValueOnce({success:true,data:rows}).mockResolvedValueOnce({success:true,data:'batch-1'})
    .mockResolvedValueOnce({success:true,data:[{execution:1,status:'DONE',message:'RELEASED'},{execution:2,status:'SKIPPED'},{execution:3,status:'UNKNOWN'}]});
  fireEvent.click(screen.getByText('复核全部筛选结果'));
  await screen.findByText('预计扣款 1');
  expect(screen.getByText('解冻 3')).toBeInTheDocument();
  expect(api.request).toHaveBeenLastCalledWith('/api/tenants/10/points/review/preview',expect.objectContaining({data:expect.objectContaining({all:true})}));
  expect(screen.getByRole('button',{name:'确认提交后台'})).toBeDisabled();
  fireEvent.change(screen.getByLabelText('批量复核原因'),{target:{value:'核查'}});
  fireEvent.click(screen.getByRole('button',{name:'确认提交后台'}));
  await screen.findByText(/已处理 3\/3 笔，跳过 1 笔，待核实 1 笔/);
  expect(api.request).toHaveBeenCalledWith('/api/tenants/10/points/review/batches',expect.objectContaining({data:{note:'核查',
    items:rows.slice(0,3).map(({execution,action,revision})=>({execution,action,revision}))}}));
  expect(api.request).toHaveBeenLastCalledWith('/api/tenants/10/points/review/batches/batch-1',expect.anything());
});

it('stops a pending preview on team switch and hides batch actions without permission', async () => {
  const view=await openFrozen();
  await screen.findByLabelText('选择执行 #100');
  api.request.mockImplementationOnce(()=>new Promise(()=>{}));
  fireEvent.click(screen.getByLabelText('选择执行 #100'));
  fireEvent.click(screen.getByText('批量复核解冻'));
  await screen.findByText('正在核对冻结和调用记录…');
  const options=api.request.mock.calls.at(-1)?.[1];
  expect(options.data.ids).toEqual([100]);
  api.tenant=20;
  api.admin=false;
  view.rerender(<PointsReport />);
  expect(options.signal.aborted).toBe(true);
  await screen.findByText('团队消耗');
  fireEvent.click(screen.getByText('冻结与待复核'));
  await screen.findByText(/任务明细 · 冻结与待复核/);
  expect(screen.queryByText('批量复核解冻')).toBeNull();
  expect(screen.queryByText(/批量人工复核/)).toBeNull();
});

it('filters the skipped manual rows across pages, requires evidence and confirms only the displayed holds',async()=>{
  await openFrozen();
  const rows=Array.from({length:10},(_,i)=>({execution:200+i,action:'MANUAL',revision:'r'+i,manualBatch:i!==9,
    frozen:1.25,charge:0,scene:'视频生成',memberId:i%2,member:'成员',hours:i<7?12:75,provider:'GPTPROTO',issue:'查询超时'}));
  api.request.mockResolvedValueOnce({success:true,data:rows}).mockResolvedValueOnce({success:true,data:'batch-2'})
    .mockResolvedValueOnce({success:true,data:[{execution:207,status:'DONE',message:'WAIVED'}]});
  fireEvent.click(screen.getByText('复核全部筛选结果'));
  fireEvent.click(await screen.findByText('批量人工复核（9 笔）'));
  await screen.findByText('2 人 · 9 笔');
  const choose=async(field:string,value:string)=>{
    fireEvent.mouseDown(screen.getByRole('combobox',{name:field}));
    fireEvent.click((await screen.findAllByText(value)).at(-1) as HTMLElement);
  };
  await choose('冻结时长','72 小时及以上');
  await screen.findByText('2 人 · 2 笔');
  await choose('批量处理方式','凭证确认未收费');
  fireEvent.change(screen.getByLabelText('批量复核原因'),{target:{value:'核对供应商账单'}});
  expect(screen.getByRole('button',{name:'核对处理结果'})).toBeDisabled();
  fireEvent.change(screen.getByLabelText('批量核账凭证'),{target:{value:'bill-7'}});
  fireEvent.click(screen.getByRole('button',{name:'核对处理结果'}));
  expect(screen.getByText('解冻 3')).toBeInTheDocument();
  expect(api.request).toHaveBeenLastCalledWith('/api/tenants/10/points/review/preview',expect.anything());
  fireEvent.click(screen.getByRole('button',{name:'确认解冻 2 笔'}));
  await screen.findByText(/已处理 1\/1/);
  expect(api.request).toHaveBeenCalledWith('/api/tenants/10/points/review/batches',expect.objectContaining({data:{
    note:'核对供应商账单',evidence:'bill-7',items:[{execution:207,revision:'r7',action:'WAIVE'},{execution:208,revision:'r8',action:'WAIVE'}]}}));
});

it('opens a video without a script id and requires confirmation before querying the original receipt',async()=>{
  await openFrozen();
  await screen.findByText(/视频 #107/);
  api.request.mockResolvedValueOnce({success:true,data:{action:'QUERY',execution:107,revision:'v1',frozen:1.25,settled:2,reserved:3.25,
    taskStatus:'FAILED',receipt:'original',reason:'待核账',usage:{},calls:[],history:[]}}).mockResolvedValueOnce({success:true,data:'QUERY_FAILED'});
  fireEvent.click(screen.getByText(/视频 #107/));
  await screen.findByText(/供应商原单：original/);
  expect(screen.getByText('核对处理结果').closest('button')).toBeDisabled();
  fireEvent.change(screen.getByLabelText('复核原因'),{target:{value:'核账'}});
  fireEvent.click(screen.getByText('核对处理结果'));
  expect(api.request).toHaveBeenLastCalledWith('/api/tenants/10/points/review/107',expect.objectContaining({method:'GET'}));
  fireEvent.click(await screen.findByText('确认处理'));
  await screen.findByText(/原任务失败，待核账/);
  expect(api.request).toHaveBeenCalledWith('/api/tenants/10/points/review/107',expect.objectContaining({data:expect.objectContaining({action:'QUERY',revision:'v1',note:'核账'})}));
});

it('opens all frozen tasks, rejects stale task details and resets admin data on team change', async () => {
  api.admin=false;
  api.request.mockImplementation(async (url: string) => {
    if (url.endsWith('/reviews')) return { data: { total: 1, rows: [
      { id: 2, automatic: true, outcome: 'DEFERRED', task: 51, execution: 90 },
    ] } };
    return { data: { team: api.tenant === 10, groups: [], rows: api.tenant === 10 ? [
      { task: 51, execution: 90, scene: '剧本解析', status: 'SETTLEMENT_REVIEW_REQUIRED', spent: 0, frozen: 3 },
    ] : [], total: 1 } };
  });
  api.detail.mockResolvedValue({ scriptRecovery: { executionId: 91 } });
  const view = render(<PointsReport />);
  await screen.findByText('团队消耗');
  fireEvent.click(screen.getByText('冻结与待复核'));
  await waitFor(() => expect(api.request).toHaveBeenLastCalledWith('/api/tenants/10/points/report',
    expect.objectContaining({ params: expect.objectContaining({ state: 'FROZEN', from: undefined, mine: false }) })));
  fireEvent.click(await screen.findByText(/查看复核/));
  expect(await screen.findByRole('alert')).toHaveTextContent('执行记录已变更');
  expect(screen.queryByText('复核操作')).toBeNull();
  fireEvent.click(screen.getByText('复核记录'));
  expect(await screen.findByText('保留冻结')).toBeInTheDocument();
  api.tenant = 20;
  view.rerender(<PointsReport />);
  await waitFor(() => expect(api.request).toHaveBeenLastCalledWith('/api/tenants/20/points/report', expect.anything()));
  expect(screen.queryByText('保留冻结')).toBeNull();
  expect(screen.queryByText('复核记录')).toBeNull();
  expect(screen.queryByText('团队消耗')).toBeNull();
});
