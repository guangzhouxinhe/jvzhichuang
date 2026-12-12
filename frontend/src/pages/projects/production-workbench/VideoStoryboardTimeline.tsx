import { useEffect, useRef, useState } from 'react';
import type { TimelineSegment, TimelineSeekTarget } from './video-timeline-state';
import StableImage from './StableImage';
import { VideoCameraOutlined } from '@ant-design/icons';

type Props = {
  segments: TimelineSegment[];
  selectedId?: number;
  currentTime: number;
  statuses: Record<number, string>;
  labels?: Record<number, string | number>;
  covers?: Record<number, string[]>;
  zoom?: number;
  onZoomChange?: (zoom: number) => void;
  onSelect: (storyboardId: number) => void;
  onSeek: (target: TimelineSeekTarget) => void;
};

const statusLabels: Record<string, string> = {
  ready: '已就绪', generating: '生成中', pending: '待生成', failed: '生成失败',
};

function TimelineCover({ sources, alt }: { sources: string[]; alt: string }) {
  const [index, setIndex] = useState(0);
  const src = sources[index];
  return (
    <StableImage
      key={src}
      src={src}
      alt={alt}
      fallback={<VideoCameraOutlined />}
      onError={src ? () => setIndex(index + 1) : undefined}
    />
  );
}

function timelineTickStep(total: number) {
  if (total <= 20) return 1;
  if (total <= 60) return 5;
  if (total <= 180) return 10;
  return 30;
}

export default function VideoStoryboardTimeline({
  segments,
  selectedId,
  currentTime,
  statuses,
  labels = {},
  covers = {},
  zoom: controlledZoom,
  onZoomChange,
  onSelect,
  onSeek,
}: Props) {
  const railRef = useRef<HTMLDivElement>(null);
  const drag = useRef<{ pointerId: number; offset: number } | null>(null);
  const [scrubTime, setScrubTime] = useState<number>();
  const programmaticScroll = useRef(false);
  const [localZoom, setLocalZoom] = useState(1);
  const [followPlayhead, setFollowPlayhead] = useState(true);
  const [viewportWidth, setViewportWidth] = useState(720);
  useEffect(() => {
    const viewport = railRef.current;
    if (!viewport) return;
    const measure = () => setViewportWidth(viewport.clientWidth || 720);
    measure();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(measure);
    observer.observe(viewport);
    return () => observer.disconnect();
  }, []);
  const zoom = controlledZoom || localZoom;
  const setZoom = (value: number | ((value: number) => number)) => {
    const next = typeof value === 'function' ? value(zoom) : value;
    const viewport = railRef.current;
    const width = viewport?.clientWidth || viewportWidth;
    const oldScale = total ? Math.max(1, (width / total) * zoom) : 1;
    const nextScale = total ? Math.max(1, (width / total) * next) : 1;
    const anchor = Math.min(total, Math.max(0, currentTime));
    const anchorOffset = (viewport?.scrollLeft || 0) + anchor * oldScale;
    setLocalZoom(next);
    onZoomChange?.(next);
    if (viewport && nextScale !== oldScale) {
      requestAnimationFrame(() => {
        viewport.scrollLeft = Math.max(0, anchorOffset - anchor * nextScale);
      });
    }
  };
  const total = segments.at(-1)?.end || 0;
  const scale = total ? Math.max(1, (viewportWidth / total) * zoom) : 1;
  const displayedTime = Math.min(total, Math.max(0, scrubTime ?? currentTime));
  const playhead = displayedTime * scale;
  const tickStep = timelineTickStep(total);
  const ticks = total
    ? Array.from({ length: Math.floor(total / tickStep) + 1 }, (_, index) => Math.min(total, index * tickStep))
    : [];
  const scrollToPlayhead = (behavior: ScrollBehavior = 'auto') => {
    const viewport = railRef.current;
    if (!viewport) return;
    const width = viewport.clientWidth || 720;
    const left = Math.min(total, Math.max(0, currentTime)) * scale;
    programmaticScroll.current = true;
    const nextLeft = Math.max(0, left - width / 2);
    if (typeof viewport.scrollTo === 'function') viewport.scrollTo({ left: nextLeft, behavior });
    else viewport.scrollLeft = nextLeft;
    window.setTimeout(() => { programmaticScroll.current = false; }, behavior === 'smooth' ? 350 : 0);
  };
  useEffect(() => {
    if (followPlayhead && !drag.current) scrollToPlayhead();
  }, [currentTime, followPlayhead, scale]);
  const timeFromPointer = (x: number) => Math.min(total, Math.max(0, x / scale));
  const seekAt = (seconds: number) => {
    const segment = segments.find((item) => seconds < item.end) || segments.at(-1);
    if (!segment) return;
    setFollowPlayhead(true);
    onSeek({ storyboardId: segment.storyboardId, localTime: Math.max(0, seconds - segment.start) });
  };
  const returnToPlayhead = () => {
    setFollowPlayhead(true);
    scrollToPlayhead(window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth');
  };
  const cancelDrag = (pointerId: number) => {
    if (drag.current?.pointerId !== pointerId) return;
    drag.current = null;
    setScrubTime(undefined);
  };

  return (
    <section className="video-timeline" aria-label="分镜时间导轨">
      <header className="video-timeline-heading">
        <div><strong>分镜序列</strong><span>本集 {total.toFixed(1)} 秒{segments.some((item) => item.estimated) ? '（预计）' : ''}</span></div>
        <div className="video-timeline-tools">
          <button type="button" aria-label="适应全集" onClick={() => setZoom(1)}>⌕</button>
          <button type="button" aria-label="缩小导轨" onClick={() => setZoom((value) => Math.max(1, value / 2))}>−</button>
          <button type="button" aria-label="放大导轨" onClick={() => setZoom((value) => Math.min(8, value * 2))}>+</button>
          <button type="button" aria-label="回到播放头" onClick={returnToPlayhead}>⌖</button>
        </div>
      </header>
      <div className="video-timeline-viewport" ref={railRef} onScroll={() => {
        if (!programmaticScroll.current) setFollowPlayhead(false);
      }}>
        <input
          className="video-timeline-keyboard-seek"
          aria-label={`本集时间 ${displayedTime.toFixed(1)} 秒`}
          type="range"
          min={0}
          max={total}
          step={1}
          value={displayedTime}
          disabled={!total}
          onKeyDown={(event) => {
            if (event.key !== 'Home' && event.key !== 'End') return;
            event.preventDefault();
            seekAt(event.key === 'Home' ? 0 : total);
          }}
          onChange={(event) => seekAt(Number(event.target.value))}
        />
        <div
          className="video-timeline-track"
          style={{ width: `${Math.max(100, total * scale)}px` }}
          onPointerDown={(event) => {
            const target = event.target as Element;
            if (!total || event.button !== 0 || drag.current || target.closest('button')) return;
            const x = event.clientX - event.currentTarget.getBoundingClientRect().left;
            const offset = target.closest('.video-timeline-playhead') ? x - playhead : 0;
            event.preventDefault();
            drag.current = { pointerId: event.pointerId, offset };
            setScrubTime(timeFromPointer(x - offset));
            event.currentTarget.setPointerCapture?.(event.pointerId);
          }}
          onPointerMove={(event) => {
            if (drag.current?.pointerId !== event.pointerId) return;
            setScrubTime(timeFromPointer(event.clientX - event.currentTarget.getBoundingClientRect().left - drag.current.offset));
          }}
          onPointerUp={(event) => {
            if (drag.current?.pointerId !== event.pointerId) return;
            const x = event.clientX - event.currentTarget.getBoundingClientRect().left - drag.current.offset;
            cancelDrag(event.pointerId);
            seekAt(timeFromPointer(x));
          }}
          onPointerCancel={(event) => cancelDrag(event.pointerId)}
          onLostPointerCapture={(event) => cancelDrag(event.pointerId)}
        >
          <div className="video-timeline-ruler" aria-hidden="true">
            <span>00:00</span><span>{total.toFixed(1)}s</span>
            <span className="video-timeline-ruler-ticks">
              {ticks.map((tick) => <i key={tick} style={{ left: `${tick * scale}px` }} />)}
            </span>
          </div>
          <div className="video-timeline-segments">
            {segments.map((segment) => {
              const status = statuses[segment.storyboardId] || 'pending';
              const label = labels[segment.storyboardId] || segment.storyboardId;
              const statusLabel = statusLabels[status] || status;
              const duration = `${(segment.end - segment.start).toFixed(1)}s${segment.estimated ? ' · 预计' : ''}`;
              const coverSources = covers[segment.storyboardId] || [];
              return <button
                type="button"
                key={segment.storyboardId}
                className={`video-timeline-segment video-shot-card ${selectedId === segment.storyboardId ? 'selected' : ''}`}
                aria-pressed={selectedId === segment.storyboardId}
                style={{ width: `${Math.max(36, (segment.end - segment.start) * scale)}px` }}
                aria-label={`分镜${label}，${statusLabel}`}
                title={`分镜 ${label} · ${duration} · ${statusLabel}`}
                onClick={(event) => { event.stopPropagation(); setFollowPlayhead(true); onSelect(segment.storyboardId); onSeek({ storyboardId: segment.storyboardId, localTime: 0 }); }}
              >
                <span className="video-timeline-thumb">
                  <TimelineCover key={JSON.stringify(coverSources)} sources={coverSources} alt={`分镜${label}缩略图`} />
                </span>
                <span className="video-timeline-meta">
                  <span className="video-timeline-label"><strong>分镜 {label}</strong><small>{duration}</small></span>
                  <span className={`video-timeline-status ${status}`}><i /><span>{statusLabel}</span></span>
                </span>
              </button>;
            })}
          </div>
          {total > 0 && <span className={`video-timeline-playhead${scrubTime === undefined ? '' : ' dragging'}`} style={{ left: `${playhead}px` }} aria-hidden="true" />}
        </div>
      </div>
    </section>
  );
}
