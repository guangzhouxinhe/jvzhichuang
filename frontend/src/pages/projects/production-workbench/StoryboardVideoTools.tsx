import { FrameCameraIcon } from './VideoFrameCaptureModal';

export function VideoEnhanceIcon() {
  return (
    <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M13 20H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h13a2 2 0 0 1 2 2v8M6.5 8v7m4-7v7m-4-3.5h4M14 8v7h1a2.5 2.5 0 0 0 2.5-2.5v-2A2.5 2.5 0 0 0 15 8z" />
      <path fill="currentColor" stroke="none" d="M19 14q.7 4.3 5 5-4.3.7-5 5-.7-4.3-5-5 4.3-.7 5-5" />
    </svg>
  );
}

export default function StoryboardVideoTools({ enabled, resultId, onCapture, onEnhance, enhanceDisabled, canErase = false, eraseRunning = false, onErase, canExtractAudio = false, onExtractAudio }: {
  enabled: boolean; resultId?: number; onCapture: () => void;
  onEnhance?: () => void; enhanceDisabled?: string;
  canErase?: boolean; eraseRunning?: boolean; onErase?: () => void;
  canExtractAudio?: boolean; onExtractAudio?: () => void;
}) {
  return <div className="storyboard-video-tools" role="toolbar" aria-label="视频操作">
    <button type="button" aria-label="取视频帧" title={!enabled ? '暂无取视频帧权限' : !resultId ? '此视频暂不支持截帧' : '取视频帧'}
      disabled={!enabled || !resultId} onClick={event => { event.stopPropagation(); onCapture(); }}><FrameCameraIcon /></button>
    <button type="button" aria-label="画质增强" title={!enabled ? '暂无画质增强权限' : !resultId ? '此视频暂不支持增强' : enhanceDisabled || '画质增强。如视频中有字幕，建议先擦除字幕'}
      disabled={!enabled || !resultId || !!enhanceDisabled || !onEnhance} onClick={event => { event.stopPropagation(); onEnhance?.(); }}>
      <VideoEnhanceIcon />
    </button>
    <button type="button" aria-label="提取音色" title={!canExtractAudio ? '暂无音色提取权限' : !resultId ? '此视频暂不支持提取音色' : '提取音色并保存到项目音频库'}
      disabled={!canExtractAudio || !resultId || !onExtractAudio} onClick={event => { event.stopPropagation(); onExtractAudio?.(); }}>
      <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="1.7" aria-hidden="true"><path d="M4 9v6m4-10v14m4-16v18m4-16v14m4-10v6" /></svg>
    </button>
    <button type="button" aria-label="擦除字幕" title={!canErase ? '暂无字幕擦除权限' : !resultId ? '此视频暂不支持字幕擦除' : eraseRunning ? '该视频已有字幕擦除任务处理中' : '擦除当前预览视频的字幕'}
      disabled={!canErase || !resultId || eraseRunning || !onErase} onClick={event => { event.stopPropagation(); onErase?.(); }}>
      <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="1.7" aria-hidden="true"><rect x="3" y="4" width="18" height="14" rx="2" /><path d="M6 9h5m-2.5 0v5m6-5h3m-3 3h3M3 22L22 3" /></svg>
    </button>
  </div>;
}
