import {
  DisconnectOutlined,
  LinkOutlined,
  ReloadOutlined,
} from '@ant-design/icons';
import { Button, Modal, Select } from 'antd';
import { useEffect, useId, useState } from 'react';
import ClickToPlayVideo from '@/components/ClickToPlayVideo';
import ContinuationSourcePreview from './ContinuationSourcePreview';
import { useVideoContinuation } from './useVideoContinuation';
import './video-continuation.css';

export default function VideoContinuationControl({
  projectId,
  storyboardId,
  disabled,
  modelSupported = true,
  open: controlledOpen,
  onOpenChange,
}: {
  projectId: number;
  storyboardId: number;
  disabled: boolean;
  modelSupported?: boolean;
  open?: boolean;
  onOpenChange?: (open: boolean) => void;
}) {
  const [localOpen, setLocalOpen] = useState(false);
  const open = controlledOpen ?? localOpen;
  const setOpen = (value: boolean) => {
    setLocalOpen(value);
    onOpenChange?.(value);
  };
  const state = useVideoContinuation(projectId, storyboardId, open);
  const [sourceResultId, setSourceResultId] = useState<number>();
  const [keepAudio, setKeepAudio] = useState(false);
  const sourceId = useId();
  useEffect(() => {
    if (open && state.settings) {
      setSourceResultId(
        state.settings.sourceResultId ??
          state.sources.find((source) => source.selected)?.resultId,
      );
      setKeepAudio(state.settings.keepAudio);
    }
  }, [open, state.settings, state.sources]);
  const status =
    state.progress?.clip?.status ?? state.progress?.preparation.status;
  const labels: Record<string, string> = {
    PENDING: '等待准备',
    PROBING: '探测源视频',
    PREPARED: '等待裁剪',
    CUTTING: '裁剪尾部 2 秒',
    UPLOADED: '已上传，等待复制',
    COPYING: '复制入库中',
    READY: '尾部 2 秒已就绪',
    REGISTERING: '参考视频正在火山入库',
    REGISTRATION_REQUIRED: '请重新确认承接',
    FAILED: '片段准备失败',
  };
  const error =
    state.error ??
    state.progress?.clip?.errorMessage ??
    state.progress?.preparation.errorMessage;
  const busy = state.loading || state.busy;
  const selected = state.sources.find(
    (source) => source.resultId === sourceResultId,
  );
  const savedSource = state.sources.find(
    (source) => source.resultId === state.settings?.sourceResultId,
  );
  return (
    <>
      <span className="video-continuation-summary">
        <button
          type="button"
          className="storyboard-director-label"
          aria-haspopup="dialog"
          disabled={disabled}
          onClick={() => setOpen(true)}
        >
          <LinkOutlined aria-hidden="true" />
          <span>承接上一镜头</span>
        </button>
        {state.settings?.enabled && (
          <span>
            承接上一镜{savedSource ? ` ${savedSource.shotNo}` : ''} · 版本 #
            {state.settings.sourceResultId} · 尾部 2 秒
            {state.settings.keepAudio ? ' · 保留原声' : ' · 静音'}
            {savedSource && !savedSource.selected
              ? ' · 上一镜当前版已更新'
              : ''}
            {status ? ` · ${labels[status] ?? status}` : ' · 尚未准备'}
          </span>
        )}
        {!open && error && <span role="alert">{error}</span>}
      </span>
      <Modal
        title="上一镜尾部 2 秒"
        open={open}
        onCancel={() => setOpen(false)}
        footer={null}
        destroyOnHidden
        width={480}
      >
        <div className="video-continuation-form" aria-busy={busy}>
          {!state.loading && !state.available && (
            <div role="status">视频续写暂未开放</div>
          )}
          {!modelSupported && <div role="status">当前模型不支持视频参考</div>}
          <label htmlFor={sourceId}>上一镜视频版本</label>
          <Select
            id={sourceId}
            value={sourceResultId}
            loading={state.loading}
            disabled={busy}
            onChange={setSourceResultId}
            placeholder="选择上一镜视频"
            notFoundContent="上一镜暂无可用视频"
            options={state.sources.map((source) => ({
              value: source.resultId,
              label: `镜头 ${source.shotNo} · 版本 #${source.resultId}${source.selected ? ' · 当前选用' : ''}`,
            }))}
          />
          <label className="video-continuation-audio">
            <input
              type="checkbox"
              checked={keepAudio}
              disabled={busy}
              onChange={(event) => setKeepAudio(event.target.checked)}
            />
            保留参考原声
          </label>
          <div role="status" aria-live="polite">
            {state.loading
              ? '加载中'
              : status
                ? labels[status]
                : state.settings?.enabled
                  ? '已启用承接，片段尚未准备'
                  : '未启用承接'}
          </div>
          {error && <div role="alert">{error}</div>}
          {open && selected && (
            <ContinuationSourcePreview
              key={`${projectId}:${storyboardId}:${selected.resultId}`}
              projectId={projectId}
              storyboardId={storyboardId}
              resultId={selected.resultId}
            />
          )}
          {state.progress?.previewUrl && (
            <ClickToPlayVideo
              src={state.progress.previewUrl}
              active={open}
              alt="上一镜尾部 2 秒预览"
              style={{ width: '100%', aspectRatio: '16 / 9', maxHeight: 280 }}
            />
          )}
          <div className="video-continuation-actions">
            {state.error && (
              <Button
                icon={<ReloadOutlined aria-hidden="true" />}
                disabled={busy}
                onClick={state.reload}
              >
                重新加载
              </Button>
            )}
            <Button
              type="primary"
              loading={state.busy}
              disabled={
                busy || !selected || !state.available || !modelSupported
              }
              onClick={() =>
                sourceResultId != null &&
                void state.saveAndPrepare({
                  enabled: true,
                  sourceResultId,
                  keepAudio,
                })
              }
            >
              保存并准备
            </Button>
            {state.settings?.enabled && (
              <Button
                icon={<DisconnectOutlined aria-hidden="true" />}
                disabled={busy}
                onClick={() =>
                  void state.saveAndPrepare({
                    enabled: false,
                    sourceResultId: null,
                    keepAudio: false,
                  })
                }
              >
                解除承接
              </Button>
            )}
            {(status === 'FAILED' || (state.error && state.progress)) && (
              <Button
                icon={<ReloadOutlined aria-hidden="true" />}
                disabled={busy || !state.available}
                onClick={() => void state.retry()}
              >
                重试片段准备
              </Button>
            )}
          </div>
        </div>
      </Modal>
    </>
  );
}
