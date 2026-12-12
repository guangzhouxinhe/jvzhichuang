import { Select } from 'antd';
import { useEffect, useRef, useState } from 'react';
import ContinuationSourcePreview from './ContinuationSourcePreview';
import { type ContinuationSource, videoContinuationApi } from './video-continuation-service';

export default function ContinuationSourceSelect({ projectId, storyboardId, value, disabled, onChange }: {
  projectId: number;
  storyboardId: number;
  value: number | null;
  disabled: boolean;
  onChange: (value: number | null) => void;
}) {
  const [sources, setSources] = useState<ContinuationSource[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const live = useRef(true);
  const pending = useRef(false);
  useEffect(() => {
    live.current = true;
    return () => { live.current = false; };
  }, []);
  const load = async () => {
    if (pending.current || disabled) return;
    pending.current = true;
    setLoading(true);
    setError(undefined);
    try {
      const { data } = await videoContinuationApi(projectId, storyboardId).sources();
      if (live.current) setSources(data);
    } catch (cause) {
      if (live.current) setError(cause instanceof Error ? cause.message : '来源加载失败');
    } finally {
      pending.current = false;
      if (live.current) setLoading(false);
    }
  };
  return <div>
    <Select aria-label={`镜头${storyboardId} 上一镜历史版本`} placeholder="选择上一镜历史版本"
      style={{ width: '100%', minWidth: 200 }} allowClear disabled={disabled} loading={loading}
      value={value ?? undefined} onChange={selected => onChange(selected ?? null)}
      onOpenChange={open => { if (open) void load(); }}
      notFoundContent={loading ? '加载中' : error || '上一镜暂无可用视频'}
      options={sources.map(source => ({ value: source.resultId,
        label: `分镜${source.shotNo} · 版本 #${source.resultId}${source.selected ? ' · 当前选用' : ''}` }))} />
    {error && <p role="alert">{error}</p>}
    {value != null && <ContinuationSourcePreview key={`${projectId}:${storyboardId}:${value}`}
      projectId={projectId} storyboardId={storyboardId} resultId={value} />}
  </div>;
}
