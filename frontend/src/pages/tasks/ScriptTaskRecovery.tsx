import { Alert, Button, Descriptions, Input, Modal } from 'antd';
import { useEffect, useState } from 'react';
import { displayEnum, displayTime } from './presentation';
import {
  controlScriptDispatch,
  type DispatchPreview,
  previewScriptDispatch,
  reviewScriptSettlement,
  type ScriptRecovery,
  type Task,
} from './service';

const dispatchLabels: Record<string, string> = {
  OLD_VERSION: '历史剧本版本',
  ARCHIVED: '项目已归档',
  PAUSED: '管理员暂停',
  WAITING_ANALYSIS: '等待解析完成',
  WAITING_NORMALIZATION: '等待资产归一完成',
  BLOCKED_FUNDS: '积分不足',
  DEFERRED: '等待下次派发（可能有历史暂缓）',
  PENDING: '等待派发',
  GENERATION_FAILED: '已派发，生成有失败',
  DISPATCH_FAILED: '派发遇到异常',
  DISPATCHED: '派发已处理',
  NOT_RECORDED: '没有派发事件',
};
const points = (value: number) => value.toLocaleString('zh-CN', { maximumFractionDigits: 8 });
type Operation = 'pause' | 'resume' | 'review';

export default function ScriptTaskRecovery({ tenant, task, recovery, onUpdated }: {
  tenant: number;
  task: string;
  recovery: ScriptRecovery;
  onUpdated: (task: Task) => void;
}) {
  const { analysis, settlement, dispatch, executionId } = recovery;
  const [dialog, setDialog] = useState<{ operation: Operation; snapshot: ScriptRecovery }>();
  const [note, setNote] = useState('');
  const [preview, setPreview] = useState<DispatchPreview>();
  const [previewError, setPreviewError] = useState('');
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);
  const open = (operation: Operation) => {
    setDialog({ operation, snapshot: recovery });
    setNote('');
    setError('');
    setPreview(undefined);
    setPreviewError('');
  };
  const operation = dialog?.operation;
  useEffect(() => {
    if (operation !== 'resume') return;
    const request = new AbortController();
    previewScriptDispatch(tenant, task, request.signal).then((value) => {
      if (!request.signal.aborted) setPreview(value);
    }).catch((failure: unknown) => {
      if (!request.signal.aborted) setPreviewError(failure instanceof Error ? failure.message : '积分预估失败');
    });
    return () => request.abort();
  }, [operation, tenant, task]);

  const submit = async () => {
    if (!dialog || saving || !note.trim()) return;
    const { operation: selected, snapshot } = dialog;
    if (selected === 'resume' && !preview) return;
    setSaving(true);
    setError('');
    try {
      let updated: Task;
      if (selected === 'review') {
        if (!snapshot.executionId) return;
        updated = await reviewScriptSettlement(tenant, task, {
          executionId: snapshot.executionId,
          note: note.trim(),
          version: snapshot.settlement.version,
          action: snapshot.settlement.reason === 'SETTLE' || snapshot.settlement.reason === 'RELEASE'
            ? snapshot.settlement.reason : 'DEFER',
        });
      } else {
        if (!snapshot.dispatch) return;
        updated = await controlScriptDispatch(tenant, task, {
          version: snapshot.dispatch.version,
          revision: snapshot.dispatch.controlRevision,
          paused: selected === 'pause',
          reason: note.trim(),
        });
      }
      onUpdated(updated);
      setDialog(undefined);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : '操作未完成，请刷新后重试');
    } finally {
      setSaving(false);
    }
  };
  const review = settlement.status === 'SETTLEMENT_REVIEW_REQUIRED';
  const ready = settlement.reason === 'SETTLE' || settlement.reason === 'RELEASE';
  const actionTitle = operation === 'pause' ? '暂停自动分镜' :
    operation === 'resume' ? '恢复自动分镜' :
    dialog?.snapshot.settlement.reason === 'RELEASE' ? '确认释放预占' :
    dialog?.snapshot.settlement.reason === 'SETTLE' ? '确认积分结算' : '记录复核意见';

  return (
    <section aria-label="剧本解析与恢复">
      {analysis && <Descriptions size="small" column={1} title="剧本解析" items={[
        { key: 'state', label: '解析状态', children: `${displayEnum(analysis.status)} · ${analysis.progress}%` },
        { key: 'assets', label: '资产识别', children: `${analysis.recognized}/${analysis.total} 集有自动分镜记录` },
        { key: 'normalization', label: '资产归一', children: analysis.normalizationStatus === 'NOT_RECORDED' ? '无记录' : displayEnum(analysis.normalizationStatus) },
      ]} />}
      <Descriptions size="small" column={1} title="积分结算" extra={review && settlement.canReview && executionId ?
        <Button size="small" onClick={() => open('review')}>复核积分</Button> : undefined} items={[
        { key: 'state', label: '结算状态', children: review ? (ready ? '待复核 · 用量已齐' : '待复核 · 用量未核实') :
          ({ SETTLED: '已结算', RELEASED: '已释放', REFUNDED: '已退款', RESERVED: '已冻结', PENDING: '待结算', NOT_RECORDED: '无记录' } as Record<string, string>)[settlement.status] ?? settlement.status },
        { key: 'points', label: '积分', children: `冻结 ${points(settlement.frozenPoints)} · 已扣 ${points(settlement.settledPoints)}` },
        ...(review ? [{ key: 'usage', label: '用量记录', children: `已核实 ${settlement.confirmedCalls}/${settlement.recordedCalls} 次调用${settlement.unverifiedAttempts ? ` · ${settlement.unverifiedAttempts} 次执行缺记录` : ''}` }] : []),
        ...(settlement.exemptCalls?.length ? [{ key: 'exempt', label: '工具协议拒绝 · 免计', children: settlement.exemptCalls.join('、') }] : []),
        ...(settlement.history ?? []).map((row, i) => ({ key: 'audit'+i, label: i ? '历史复核' : '最近复核',
          children: [displayTime(row.time), row.actor ? '管理员 #'+row.actor : '系统',
            ({ SETTLED: '已结算', RELEASED: '已释放', DEFERRED: '保留冻结' } as Record<string,string>)[row.outcome], row.reason].join(' · ') })),
      ]} />
      {dispatch && <Descriptions size="small" column={1} title="自动分镜" extra={dispatch.canControl ?
        <Button size="small" onClick={() => open(dispatch.status === 'PAUSED' ? 'resume' : 'pause')}>
          {dispatch.status === 'PAUSED' ? '恢复派发' : '暂停派发'}
        </Button> : undefined} items={[
        { key: 'status', label: '派发状态', children: dispatchLabels[dispatch.status] ?? dispatch.status },
        { key: 'count', label: '集数', children: `已派发 ${dispatch.dispatched}/${dispatch.total} · 待派发 ${dispatch.pending} · 派发中 ${dispatch.inFlight}` },
        ...(dispatch.protectedCount ? [{ key: 'protected', label: '保留已有分镜', children: `${dispatch.protectedCount} 集` }] : []),
        ...(dispatch.generationFailed ? [{ key: 'generation', label: '已派发后生成失败', children: `${dispatch.generationFailed} 集` }] : []),
        ...(dispatch.dispatchFailed ? [{ key: 'failed', label: '派发未成功', children: `${dispatch.dispatchFailed} 集` }] : []),
        ...(dispatch.blockedFunds ? [{ key: 'funds', label: '积分不足', children: `${dispatch.blockedFunds} 集` }] : []),
        ...(dispatch.reason ? [{ key: 'audit', label: '最近操作', children: `${dispatch.reason} · ${dispatch.operator ?? '—'} · ${displayTime(dispatch.changedAt)}` }] : []),
      ]} />}
      <Modal open={!!dialog} title={actionTitle} confirmLoading={saving}
        okText={actionTitle} cancelText="取消" okButtonProps={{ disabled: !note.trim() || (operation === 'resume' && !preview) }}
        onCancel={() => { if (!saving) setDialog(undefined); }} onOk={() => void submit()}>
        {operation === 'pause' && <p>待派发 {dialog?.snapshot.dispatch?.pending ?? 0} 集。已进入派发的任务会继续执行。</p>}
        {operation === 'resume' && (preview ?
          <p>当前版本预计影响 {preview.episodes} 集，预计消耗 {points(preview.estimatedPoints)} 积分。派发仍需满足解析、归一和积分条件。</p> :
          previewError ? <Alert type="error" title={previewError} /> : <p>正在预估集数和积分…</p>)}
        {operation === 'review' && <p>{dialog?.snapshot.settlement.reason === 'RELEASE' ?
          '全部调用均已确认因工具协议不兼容被拒绝，仅释放剩余预占，保留此前已扣积分。' : dialog?.snapshot.settlement.reason === 'SETTLE' ?
          '按已核实的供应商用量结算，不触发重新解析或分镜派发。' : '证据不足。保存意见后继续保留冻结。'}</p>}
        <Input.TextArea aria-label="操作原因" placeholder="填写操作原因" maxLength={500}
          value={note} onChange={(event) => setNote(event.target.value)} />
        {error && <Alert type="error" title={error} />}
      </Modal>
    </section>
  );
}
