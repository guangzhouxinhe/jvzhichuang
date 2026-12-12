import { useEffect, useState } from 'react';
import ClickToPlayVideo from '@/components/ClickToPlayVideo';
import { videoContinuationApi } from './video-continuation-service';

export default function ContinuationSourcePreview({ projectId, storyboardId, resultId }: {
  projectId: number; storyboardId: number; resultId: number;
}) {
  const [url, setUrl] = useState<string>();
  const [error, setError] = useState<string>();
  useEffect(() => {
    let active = true;
    setUrl(undefined);
    setError(undefined);
    void videoContinuationApi(projectId, storyboardId).sourcePreview(resultId).then(({ data }) => {
      if (active) setUrl(data.url);
    }).catch((cause: unknown) => {
      if (active) setError(cause instanceof Error ? cause.message : '来源预览失败');
    });
    return () => { active = false; };
  }, [projectId, storyboardId, resultId]);
  return <div>
    <p>来源视频 · 版本 #{resultId}</p>
    {error ? <p role="alert">{error}</p> : url ? <ClickToPlayVideo src={url} active alt="上一镜来源视频"
      style={{ width: '100%', maxWidth: 360, aspectRatio: '16 / 9' }} /> : <p role="status">加载来源预览…</p>}
  </div>;
}
