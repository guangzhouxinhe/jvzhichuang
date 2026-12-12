import { CalculatorOutlined, PlayCircleOutlined } from '@ant-design/icons';
import { Button, Modal, Segmented } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { formatPoints } from '@/utils/points';
import ContinuationRunStatus from './ContinuationRunStatus';
import ContinuationShotSelection from './ContinuationShotSelection';
import type { StoryboardShot } from './service';
import { useVideoContinuationRun } from './useVideoContinuationRun';
import type {
  ContinuationChoice,
  ContinuationPreview,
} from './video-continuation-run-service';

export default function ContinuationRunModal({
  projectId,
  episodeNo,
  open,
  shots,
  busy,
  onClose,
  onPreview,
  onStart,
  onFinished,
  onIndependent,
}: {
  projectId: number;
  episodeNo: number;
  open: boolean;
  shots: StoryboardShot[];
  busy: boolean;
  onClose: () => void;
  onPreview: (choices: ContinuationChoice[]) => Promise<ContinuationPreview>;
  onStart: (choices: ContinuationChoice[], budget: number) => Promise<void>;
  onFinished?: () => void;
  onIndependent?: () => void;
}) {
  const queue = useVideoContinuationRun(projectId, episodeNo, open);
  const notified = useRef<string | undefined>(undefined);
  useEffect(() => {
    if (
      !open ||
      queue.loading ||
      !queue.run ||
      !['SUCCEEDED', 'CANCELED'].includes(queue.run.status)
    )
      return;
    const identity = `${projectId}:${episodeNo}:${queue.run.id}`;
    if (notified.current === identity) return;
    notified.current = identity;
    onFinished?.();
  }, [open, projectId, episodeNo, queue.loading, queue.run, onFinished]);
  const existing =
    queue.run != null && !['SUCCEEDED', 'CANCELED'].includes(queue.run.status);
  const [choices, setChoices] = useState<ContinuationChoice[]>([]);
  const [preview, setPreview] = useState<ContinuationPreview>();
  const [working, setWorking] = useState(false);
  const [error, setError] = useState<string>();
  const version = useRef(0);
  const lock = useRef(false);
  useEffect(() => {
    version.current++;
    lock.current = false;
    setWorking(false);
    setPreview(undefined);
    setError(undefined);
    setChoices(
      [...shots]
        .sort((a, b) => a.shotNo - b.shotNo || a.id - b.id)
        .map((shot) => ({
          storyboardId: shot.id,
          regenerate: false,
          breakBefore: false,
          keepAudio: false,
          sourceResultId: null,
        })),
    );
    return () => {
      version.current++;
    };
  }, [open, shots, projectId, episodeNo]);
  const perform = async (start: boolean) => {
    if (
      lock.current ||
      busy ||
      !queue.available ||
      !queue.canStart ||
      queue.loading ||
      queue.busy ||
      queue.error ||
      existing ||
      !open ||
      !choices.length ||
      (start && !preview?.sufficient)
    )
      return;
    lock.current = true;
    setWorking(true);
    setError(undefined);
    const requestVersion = ++version.current;
    try {
      if (start && preview) {
        setPreview(undefined);
        try {
          await onStart(choices, preview.totalPoints);
        } finally {
          queue.reload();
        }
      } else {
        const result = await onPreview(choices);
        if (version.current === requestVersion) setPreview(result);
      }
    } catch (cause) {
      if (version.current === requestVersion) {
        setPreview(undefined);
        setError(cause instanceof Error ? cause.message : '操作失败');
      }
    } finally {
      if (version.current === requestVersion) {
        lock.current = false;
        setWorking(false);
      }
    }
  };
  const disabled = busy || working || queue.busy;
  const locked =
    disabled ||
    !queue.available ||
    !queue.canStart ||
    queue.loading ||
    Boolean(queue.error) ||
    existing;
  return (
    <Modal
      title="整集连续生成"
      open={open}
      width={760}
      centered
      destroyOnHidden
      className="storyboard-batch-video-modal"
      onCancel={onClose}
      closable={!disabled}
      keyboard={!disabled}
      mask={{ closable: !disabled }}
      footer={
        <div className="storyboard-batch-video-footer">
          <Button disabled={disabled} onClick={onClose}>
            关闭
          </Button>
          <Button
            aria-label="预览费用"
            icon={<CalculatorOutlined aria-hidden />}
            disabled={locked || !choices.length}
            onClick={() => void perform(false)}
          >
            预览费用
          </Button>
          <Button
            aria-label="确认预算并启动"
            type="primary"
            icon={<PlayCircleOutlined aria-hidden />}
            loading={disabled}
            disabled={locked || !preview?.sufficient || !choices.length}
            onClick={() => void perform(true)}
          >
            确认预算并启动
          </Button>
        </div>
      }
    >
      {onIndependent && (
        <Segmented
          aria-label="批量生成模式"
          options={['独立生成', '连续承接']}
          value="连续承接"
          disabled={disabled}
          onChange={(value) => {
            if (value === '独立生成') onIndependent();
          }}
          style={{ marginBottom: 16 }}
        />
      )}
      {queue.loading && <p role="status">正在恢复运行状态…</p>}
      {!queue.loading && queue.available === false && (
        <p role="status">整集连续生成尚未启用</p>
      )}
      {!queue.loading && queue.available && !queue.canStart && (
        <p role="status">当前账号无权启动连续生成，可查看已有运行。</p>
      )}
      {queue.error && (
        <div role="alert">
          {queue.error}
          <Button onClick={queue.reload}>重新加载运行</Button>
        </div>
      )}
      {queue.run && (
        <ContinuationRunStatus
          projectId={projectId}
          run={queue.run}
          busy={queue.busy}
          selections={Object.fromEntries(
            queue.run.steps.map((step) => [
              step.storyboardId,
              step.currentSelectedResultId,
            ]),
          )}
          onResolve={(id, selected, accept) =>
            void queue.resolveConflict(id, selected, accept)
          }
          onRetry={(id, taskId) => void queue.retry(id, taskId)}
          onRetryPreparation={(id) => void queue.retryPreparation(id)}
          onControl={(action) => void queue.control(action)}
          onReload={queue.reload}
        />
      )}
      {!existing && (
        <ContinuationShotSelection
          projectId={projectId}
          shots={shots}
          choices={choices}
          disabled={locked}
          onChange={(value) => {
            version.current++;
            setChoices(value);
            setPreview(undefined);
            setError(undefined);
          }}
        />
      )}
      {error && <p role="alert">{error}</p>}
      {preview && (
        <div aria-live="polite">
          <p>
            预估上限：{formatPoints(preview.totalPoints)} 积分 · 付费余额：
            {formatPoints(preview.paidBalance)} 积分
          </p>
          {!preview.sufficient && <p role="alert">付费积分不足</p>}
          {preview.steps.map((step) => (
            <p key={step.storyboardId}>
              分镜
              {shots.find((shot) => shot.id === step.storyboardId)
                ?.storyboardNo ||
                shots.find((shot) => shot.id === step.storyboardId)?.shotNo}
              ：
              {step.reusedResultId != null
                ? '复用'
                : `${formatPoints(step.points)} 积分`}
              {step.pendingTail ? '（尾片段按模型上限预估）' : ''}
            </p>
          ))}
        </div>
      )}
    </Modal>
  );
}
