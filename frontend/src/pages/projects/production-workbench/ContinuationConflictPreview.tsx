import { useEffect, useState } from 'react';
import ClickToPlayVideo from '@/components/ClickToPlayVideo';
import { videoContinuationRunApi } from './video-continuation-run-service';

export default function ContinuationConflictPreview({
  projectId,
  runId,
  storyboardId,
  resultId,
  label,
}: {
  projectId: number;
  runId: number;
  storyboardId: number;
  resultId: number;
  label: string;
}) {
  const [url, setUrl] = useState<string>();
  const [error, setError] = useState<string>();
  useEffect(() => {
    let active = true;
    setUrl(undefined);
    setError(undefined);
    void videoContinuationRunApi(projectId)
      .conflictPreview(runId, storyboardId, resultId)
      .then(({ data }) => {
        if (active) setUrl(data.url);
      })
      .catch((cause: unknown) => {
        if (active)
          setError(cause instanceof Error ? cause.message : '视频预览失败');
      });
    return () => {
      active = false;
    };
  }, [projectId, runId, storyboardId, resultId]);
  return (
    <div style={{ flex: '1 1 220px', minWidth: 0, maxWidth: '100%' }}>
      <p>
        {label} · 版本 #{resultId}
      </p>
      {error ? (
        <p role="alert">{error}</p>
      ) : url ? (
        <ClickToPlayVideo
          src={url}
          active
          alt={label}
          style={{ width: '100%', aspectRatio: '16 / 9' }}
        />
      ) : (
        <p role="status">加载视频预览…</p>
      )}
    </div>
  );
}
