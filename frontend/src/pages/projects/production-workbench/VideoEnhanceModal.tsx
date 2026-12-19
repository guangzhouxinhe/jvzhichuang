import { Modal } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { VideoEnhanceIcon } from './StoryboardVideoTools';
import { createEnhancement, previewEnhancement, type EnhancePreview, type EnhanceTask, type EnhanceSource } from './video-enhance-service';
import './VideoAudioExtractionModal.css';
import './VideoEnhanceModal.css';

export default function VideoEnhanceModal({ projectId, resultId, storyboardNo, videoUrl, coverUrl, onClose, onSubmitted }: EnhanceSource & {
  projectId: number;
  onClose: () => void;
  onSubmitted: (task: EnhanceTask) => void;
}) {
  const [media, setMedia] = useState<EnhancePreview>();
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [key] = useState(() => crypto.randomUUID());
  const mounted = useRef(true);
  useEffect(() => {
    const controller = new AbortController();
    mounted.current = true;
    previewEnhancement(projectId, resultId, controller.signal).then((preview) => {
      if (!controller.signal.aborted) setMedia(preview);
    }).catch((failure) => {
      if (!controller.signal.aborted) setError(failure instanceof Error ? failure.message : '视频信息读取失败');
    });
    return () => { mounted.current = false; controller.abort(); };
  }, [projectId, resultId]);
  const submit = async () => {
    if (!media || busy) return;
    setBusy(true);
    setError('');
    try {
      const task = await createEnhancement(projectId, resultId, key);
      if (mounted.current) onSubmitted(task);
    } catch (failure) {
      if (mounted.current) setError(failure instanceof Error ? failure.message : '画质增强提交失败');
    } finally {
      if (mounted.current) setBusy(false);
    }
  };
  const scale = media ? 1080 / Math.min(media.width, media.height) : 1;
  const side = (value: number) => Math.round(value * scale / 2) * 2;
  return (
    <Modal open centered width={660} className="video-enhance-modal" title={
      <div className="video-audio-heading">
        <span className="video-audio-heading-icon"><VideoEnhanceIcon /></span>
        <div>
          <h2>画质增强</h2>
          <p>分镜 {storyboardNo} · 视频版本 {resultId}</p>
        </div>
      </div>
    } okText="开始增强" cancelText="取消"
      confirmLoading={busy} okButtonProps={{ disabled: !media }} cancelButtonProps={{ disabled: busy }}
      onOk={submit} onCancel={() => { if (!busy) onClose(); }}>
      <div className="video-enhance-content">
        <div className="video-audio-stage">
          <video aria-label="原视频预览" controls muted playsInline preload={coverUrl ? 'none' : 'metadata'} src={videoUrl} poster={coverUrl} />
          <span className="video-audio-original">原视频</span>
        </div>
        <div className="video-enhance-settings">
          {media ? (
            <>
              <dl>
                <dt>增强方式</dt><dd>{media.upscale ? '综合增强 + 超分辨率' : '综合增强'}</dd>
                <dt>视频时长</dt><dd>{Math.round(media.duration * 100) / 100} 秒</dd>
                <dt>原始分辨率</dt><dd>{media.width} × {media.height}</dd>
                <dt>输出分辨率</dt><dd>{media.upscale ? `${side(media.width)} × ${side(media.height)}` : '保持原尺寸'}</dd>
              </dl>
              <p>完成后新增一个视频版本，保留原片和当前选择。</p>
            </>
          ) : !error && <p role="status">正在读取视频信息…</p>}
          {error && <p role="alert">{error}</p>}
        </div>
      </div>
    </Modal>
  );
}
