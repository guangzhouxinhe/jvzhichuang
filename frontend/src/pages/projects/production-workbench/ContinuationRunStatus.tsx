import {
  PauseOutlined,
  PlayCircleOutlined,
  ReloadOutlined,
  StopOutlined,
} from '@ant-design/icons';
import { Button } from 'antd';
import { useState } from 'react';
import { formatPoints } from '@/utils/points';
import ContinuationConflictPreview from './ContinuationConflictPreview';
import type { ContinuationRun } from './video-continuation-run-service';

const labels: Record<string, string> = {
  PENDING: '等待开始',
  RUNNING: '运行中',
  PAUSED: '已暂停',
  CANCELING: '取消中',
  CANCELED: '已取消',
  SUCCEEDED: '已完成',
  WAITING: '等待前序',
  PREPARING: '准备参考',
  SUBMITTED: '已提交',
  SUBMIT_UNKNOWN: '提交结果待确认',
  RESULT_CONFLICT: '选版冲突',
  REUSED: '已复用',
  FAILED: '失败',
  SKIPPED: '已跳过',
};

export default function ContinuationRunStatus({
  projectId,
  run,
  busy,
  onControl,
  onReload,
  selections = {},
  onResolve,
  onRetry,
  onRetryPreparation,
}: {
  projectId?: number;
  run: ContinuationRun;
  busy: boolean;
  onControl: (action: 'PAUSE' | 'RESUME' | 'CANCEL') => void;
  onReload: () => void;
  onRetry?: (storyboardId: number, taskId: number) => void;
  onRetryPreparation?: (storyboardId: number) => void;
  selections?: Record<number, number | null>;
  onResolve?: (
    storyboardId: number,
    selected: number | null,
    accept: boolean,
  ) => void;
}) {
  const [confirmCancel, setConfirmCancel] = useState(false);
  const [retryTask, setRetryTask] = useState<number>();
  const active = !['SUCCEEDED', 'CANCELED'].includes(run.status);
  return (
    <section aria-label="连续生成进度">
      <p>
        任务 #{run.id} · {labels[run.status] || run.status}
      </p>
      <p>
        累计预占 {formatPoints(run.reservedPoints)} / 预算{' '}
        {formatPoints(run.budgetLimit)} 积分
      </p>
      {run.status === 'PAUSED' && (
        <div role="status">
          {run.steps.some((step) => step.status === 'RESULT_CONFLICT') ? (
            <p>选版已变化，请先确认当前版或候选版，再继续队列。</p>
          ) : run.steps.some((step) => step.preparationUnavailable) ? (
            <p>尾部片段素材已不可用，后续镜头已停止。</p>
          ) : run.steps.some((step) => step.preparationFailed) ? (
            <p>尾部片段准备失败，后续镜头已停止，等待重试准备。</p>
          ) : run.steps.some((step) =>
              ['FAILED', 'CANCELED'].includes(step.status),
            ) ? (
            <p>生成任务失败或已取消，后续镜头已停止，等待确认重试。</p>
          ) : run.steps.some((step) => step.status === 'SUBMIT_UNKNOWN') ? (
            <p>提交结果待确认；继续后仅查询原任务，不会重新提交。</p>
          ) : (
            <p>队列已暂停，暂停原因未记录。</p>
          )}
          {!run.available && <p>连续生成功能当前未启用。</p>}
          {!run.canGenerate && <p>当前账号不可继续生成。</p>}
        </div>
      )}
      <div className="storyboard-batch-video-footer">
        <Button
          aria-label="刷新队列"
          icon={<ReloadOutlined aria-hidden />}
          disabled={busy}
          onClick={onReload}
        />
        {['PENDING', 'RUNNING'].includes(run.status) && (
          <Button
            aria-label="暂停队列"
            icon={<PauseOutlined aria-hidden />}
            disabled={busy || !run.canEdit}
            onClick={() => onControl('PAUSE')}
          >
            暂停
          </Button>
        )}
        {run.status === 'PAUSED' && (
          <Button
            aria-label="继续队列"
            icon={<PlayCircleOutlined aria-hidden />}
            disabled={
              busy ||
              !run.canGenerate ||
              !run.available ||
              run.steps.some(
                (step) =>
                  step.preparationFailed ||
                  step.preparationUnavailable ||
                  ['RESULT_CONFLICT', 'FAILED', 'CANCELED'].includes(
                    step.status,
                  ),
              )
            }
            onClick={() => onControl('RESUME')}
          >
            继续
          </Button>
        )}
        {active && run.status !== 'CANCELING' && (
          <Button
            aria-label="取消队列"
            icon={<StopOutlined aria-hidden />}
            danger
            disabled={busy || !run.canEdit}
            onClick={() => setConfirmCancel(true)}
          >
            取消队列
          </Button>
        )}
      </div>
      {confirmCancel && (
        <div role="alert">
          <p>取消后不再生成后续镜头，已提交任务仍需等待结果。</p>
          <Button
            danger
            disabled={busy || !run.canEdit}
            onClick={() => {
              setConfirmCancel(false);
              onControl('CANCEL');
            }}
          >
            确认取消后续镜头
          </Button>
          <Button disabled={busy} onClick={() => setConfirmCancel(false)}>
            返回
          </Button>
        </div>
      )}
      {run.steps.map((step) => (
        <div className="continuation-shot-row" key={step.storyboardId}>
          <span>
            第 {step.position + 1} 项 · 镜头 #{step.storyboardId}
          </span>
          <span>{labels[step.status] || step.status}</span>
          {step.preparationFailed && (
            <div role="alert">
              <p>上一镜尾部 2 秒准备失败</p>
              {run.status === 'PAUSED' && onRetryPreparation && (
                <Button
                  icon={<ReloadOutlined aria-hidden />}
                  disabled={busy || !run.canGenerate}
                  onClick={() => onRetryPreparation(step.storyboardId)}
                >
                  重试准备后继续生成
                </Button>
              )}
            </div>
          )}
          {!!step.attempts?.length && (
            <details>
              <summary>历史尝试（{step.attempts.length}）</summary>
              {step.attempts.map((attempt) => (
                <p key={attempt.taskId}>
                  任务 #{attempt.taskId} ·{' '}
                  {labels[attempt.status] || attempt.status} · 预占{' '}
                  {formatPoints(attempt.reservedPoints)} 积分
                </p>
              ))}
            </details>
          )}
          {run.status === 'PAUSED' &&
            ['FAILED', 'CANCELED'].includes(step.status) &&
            step.taskId != null &&
            onRetry && (
              <div>
                {retryTask === step.taskId ? (
                  <div role="alert">
                    <p>
                      重试将创建新任务并重新预占积分，仍受本次预算上限约束。
                    </p>
                    <Button
                      aria-label={`确认重试任务${step.taskId}`}
                      disabled={busy || !run.available || !run.canGenerate}
                      onClick={() => {
                        setRetryTask(undefined);
                        if (step.taskId != null)
                          onRetry(step.storyboardId, step.taskId);
                      }}
                    >
                      确认重试
                    </Button>
                    <Button
                      disabled={busy}
                      onClick={() => setRetryTask(undefined)}
                    >
                      返回
                    </Button>
                  </div>
                ) : (
                  <Button
                    aria-label={`镜头${step.storyboardId} 重试失败任务`}
                    icon={<ReloadOutlined aria-hidden />}
                    disabled={busy || !run.available || !run.canGenerate}
                    onClick={() => setRetryTask(step.taskId ?? undefined)}
                  >
                    重试失败任务
                  </Button>
                )}
              </div>
            )}
          {step.status === 'RESULT_CONFLICT' &&
            onResolve &&
            step.storyboardId in selections && (
              <div>
                <p>
                  当前版 #{selections[step.storyboardId] ?? '无'} · 候选版 #
                  {step.resultId}
                </p>
                {projectId != null && (
                  <div style={{ display: 'flex', flexWrap: 'wrap', gap: 16 }}>
                    {[
                      { label: '当前版', id: selections[step.storyboardId] },
                      { label: '候选版', id: step.resultId },
                    ].map(
                      (version) =>
                        version.id != null && (
                          <ContinuationConflictPreview
                            key={`${projectId}:${run.id}:${step.storyboardId}:${version.label}:${version.id}`}
                            projectId={projectId}
                            runId={run.id}
                            storyboardId={step.storyboardId}
                            resultId={version.id}
                            label={version.label}
                          />
                        ),
                    )}
                  </div>
                )}
                <Button
                  aria-label={`镜头${step.storyboardId} 保留当前版`}
                  disabled={
                    busy ||
                    !run.canEdit ||
                    selections[step.storyboardId] == null
                  }
                  onClick={() =>
                    onResolve(
                      step.storyboardId,
                      selections[step.storyboardId],
                      false,
                    )
                  }
                >
                  保留当前版
                </Button>
                <Button
                  aria-label={`镜头${step.storyboardId} 采用候选版`}
                  disabled={busy || !run.canEdit}
                  onClick={() =>
                    onResolve(
                      step.storyboardId,
                      selections[step.storyboardId],
                      true,
                    )
                  }
                >
                  采用候选版
                </Button>
              </div>
            )}
        </div>
      ))}
    </section>
  );
}
