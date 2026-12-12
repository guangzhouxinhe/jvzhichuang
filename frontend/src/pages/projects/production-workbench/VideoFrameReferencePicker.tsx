import { Button, Empty, Input, InputNumber, Pagination, Select, Spin } from 'antd';
import { useEffect, useState } from 'react';
import LazyMediaImage from '@/components/LazyMediaImage';
import type { AssetLibraryResponse } from '@/pages/asset-library/service';
import { queryStoryboardVideoFrames, type StoryboardPromptNode } from './service';

export default function VideoFrameReferencePicker({ projectId, onSelect }: {
  projectId: number;
  onSelect: (reference: Extract<StoryboardPromptNode, { type: 'mention' }>) => void;
}) {
  const [episodeNo, setEpisode] = useState<number>();
  const [shotNo, setShot] = useState<number>();
  const [sourceVideoResultId, setVersion] = useState<number>();
  const [keyword, setKeyword] = useState('');
  const [current, setPage] = useState(1);
  const [retry, setRetry] = useState(0);
  const [result, setResult] = useState<AssetLibraryResponse>();
  const [loading, setLoading] = useState(true);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setFailed(false);
    queryStoryboardVideoFrames(projectId, {
      episodeNo, shotNo, sourceVideoResultId, keyword, current, pageSize: 20 }, controller.signal)
      .then(({ success, data, errorMessage }) => {
        if (controller.signal.aborted) return;
        if (!success || !data) throw new Error(errorMessage || 'Video frame query failed');
        setResult(data);
      })
      .catch(() => { if (!controller.signal.aborted) setFailed(true); })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [projectId, episodeNo, shotNo, sourceVideoResultId, keyword, current, retry]);

  return <div style={{ display: 'grid', gap: 8 }}>
    <Select aria-label="视频帧集数" placeholder="全部集数" allowClear value={episodeNo}
      options={result?.episodeNumbers.map(value => ({ value, label: `第${value}集` }))}
      onChange={value => { setEpisode(value); setPage(1); }} />
    <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 8 }}>
      <InputNumber aria-label="视频帧分镜号" placeholder="全部分镜" min={1} precision={0} value={shotNo}
        style={{ width: '100%' }} onChange={value => { setShot(value ?? undefined); setPage(1); }} />
      <InputNumber aria-label="视频帧视频版本" placeholder="视频版本 ID" min={1} precision={0} value={sourceVideoResultId}
        style={{ width: '100%' }} onChange={value => { setVersion(value ?? undefined); setPage(1); }} />
    </div>
    <Input.Search aria-label="搜索视频帧" placeholder="搜索视频帧" allowClear
      onSearch={value => { setKeyword(value); setPage(1); }} />
    <div style={{ height: 280, overflowY: 'auto' }} aria-busy={loading}>
      {loading ? <Spin /> : failed ? <div role="alert">视频帧加载失败
        <Button aria-label="重试" onClick={() => setRetry(value => value + 1)}>重试</Button>
      </div> : !result?.items.data.length ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无视频帧" />
        : result.items.data.map(frame => <div key={frame.id}
          style={{ display: 'grid', gridTemplateColumns: '48px minmax(0, 1fr)', gap: 8, padding: '4px 0' }}>
          <LazyMediaImage src={frame.thumbnailUrl} alt={frame.name} width={48} height={48}
            preview={{ src: frame.previewUrl }} />
          <Button type="text" aria-label={`引用 ${frame.name}`} disabled={frame.resourceType !== 'AI_IMAGE_RESULT' || frame.category !== 'VIDEO_FRAME'}
            style={{ height: 'auto', whiteSpace: 'normal', textAlign: 'left', justifyContent: 'flex-start' }}
            onClick={() => onSelect({ type: 'mention', mediaType: 'IMAGE', sourceType: 'VIDEO_FRAME',
              sourceId: frame.id, displayName: frame.name })}>{frame.name}</Button>
        </div>)}
    </div>
    <Pagination size="small" simple current={current} pageSize={20} total={result?.items.total || 0}
      showSizeChanger={false} disabled={loading || failed} onChange={setPage} />
  </div>;
}
