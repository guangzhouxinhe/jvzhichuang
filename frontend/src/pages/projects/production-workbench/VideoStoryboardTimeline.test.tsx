import { fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import VideoStoryboardTimeline from './VideoStoryboardTimeline';
import { buildTimeline } from './video-timeline-state';

const segments = buildTimeline([
  { storyboardId: 11, durationSeconds: 15, estimated: false },
  { storyboardId: 22, durationSeconds: 12, estimated: true },
  { storyboardId: 33, durationSeconds: 10, estimated: false },
]);

describe('VideoStoryboardTimeline', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('keeps proportional segments visible with status text instead of hiding cards', () => {
    render(
      <VideoStoryboardTimeline
        segments={segments}
        selectedId={11}
        currentTime={15}
        statuses={{ 11: 'ready', 22: 'failed', 33: 'ready' }}
        onSelect={vi.fn()}
        onSeek={vi.fn()}
      />,
    );
    expect(screen.getByRole('button', { name: /分镜11/ })).toBeVisible();
    expect(screen.getByRole('button', { name: /分镜22/ })).toHaveTextContent('预计');
    expect(screen.getByRole('button', { name: /分镜33/ })).toBeVisible();
    expect(document.querySelectorAll('.video-timeline-ruler-ticks i')).toHaveLength(8);
  });

  it('shows the cover above one metadata row and tries a first frame on image failure', () => {
    vi.stubGlobal('IntersectionObserver', undefined);
    render(<VideoStoryboardTimeline segments={segments} currentTime={0} statuses={{ 11: 'ready' }} covers={{ 11: ['/cover.jpg', '/first-frame.jpg'] }} onSelect={vi.fn()} onSeek={vi.fn()} />);
    const card = screen.getByRole('button', { name: '分镜11，已就绪' });
    const cover = within(card).getByAltText('分镜11缩略图');
    expect(cover).toHaveAttribute('src', '/cover.jpg');
    fireEvent.error(cover);
    expect(within(card).getByAltText('分镜11缩略图')).toHaveAttribute('src', '/first-frame.jpg');
    const row = card.querySelector('.video-timeline-meta') as HTMLElement;
    expect(row).toHaveTextContent('分镜 11');
    expect(row).toHaveTextContent('已就绪');
    fireEvent.error(within(card).getByAltText('分镜11缩略图'));
    expect(within(card).queryByAltText('分镜11缩略图')).not.toBeInTheDocument();
  });

  it('selects a shot start without treating decoration as timeline time', () => {
    const onSeek = vi.fn();
    render(
      <VideoStoryboardTimeline
        segments={segments}
        selectedId={11}
        currentTime={0}
        statuses={{ 11: 'ready', 22: 'ready', 33: 'ready' }}
        onSelect={vi.fn()}
        onSeek={onSeek}
      />,
    );
    fireEvent.click(screen.getByRole('button', { name: /分镜22/ }));
    expect(onSeek).toHaveBeenCalledWith({ storyboardId: 22, localTime: 0 });
  });

  it('supports keyboard zoom and pointer seeking without changing segment membership', () => {
    const onSeek = vi.fn();
    render(<VideoStoryboardTimeline segments={segments} selectedId={11} currentTime={0} statuses={{ 11: 'ready', 22: 'ready', 33: 'ready' }} onSelect={vi.fn()} onSeek={onSeek} />);
    fireEvent.click(screen.getByRole('button', { name: '放大导轨' }));
    expect(screen.getAllByRole('button', { name: /分镜/ })).toHaveLength(3);
    const track = document.querySelector('.video-timeline-track') as HTMLElement;
    fireEvent.pointerDown(track, { clientX: 100, pointerId: 1 });
    fireEvent.pointerMove(track, { clientX: 140, pointerId: 1 });
    fireEvent.pointerUp(track, { clientX: 140, pointerId: 1 });
    expect(onSeek).toHaveBeenCalled();
  });

  it('drags the blue playhead across shots in a zoomed, scrolled rail and seeks only on release', () => {
    const onSeek = vi.fn();
    const onSelect = vi.fn();
    render(<VideoStoryboardTimeline segments={segments} selectedId={11} currentTime={10} statuses={{ 11: 'ready' }} zoom={2} onSelect={onSelect} onSeek={onSeek} />);
    const track = document.querySelector('.video-timeline-track') as HTMLElement;
    const playhead = track.querySelector('.video-timeline-playhead') as HTMLElement;
    vi.spyOn(track, 'getBoundingClientRect').mockReturnValue(new DOMRect(-117, 0, 1440, 100));
    const xAt = (seconds: number) => -117 + seconds * (1440 / 37) + 4;
    const pointer = { button: 0, pointerId: 7 };
    fireEvent.pointerDown(playhead, { ...pointer, clientX: xAt(10) });
    fireEvent.pointerMove(track, { ...pointer, clientX: xAt(18.5) });
    expect(screen.getByRole('slider', { name: '本集时间 18.5 秒' })).toBeInTheDocument();
    expect(onSeek).not.toHaveBeenCalled();
    fireEvent.pointerUp(track, { ...pointer, clientX: xAt(21) });
    fireEvent.click(track, { clientX: xAt(21) });
    expect(onSeek).toHaveBeenCalledExactlyOnceWith({ storyboardId: 22, localTime: 6 });
    expect(onSelect).not.toHaveBeenCalled();
  });

  it('cancels a pointer drag without seeking', () => {
    const onSeek = vi.fn();
    render(<VideoStoryboardTimeline segments={segments} selectedId={11} currentTime={0} statuses={{ 11: 'ready', 22: 'ready', 33: 'ready' }} onSelect={vi.fn()} onSeek={onSeek} />);
    const track = document.querySelector('.video-timeline-track') as HTMLElement;
    fireEvent.pointerDown(track, { clientX: 100, pointerId: 2 });
    fireEvent.pointerCancel(track, { pointerId: 2 });
    fireEvent.pointerMove(track, { clientX: 160, pointerId: 2 });
    expect(onSeek).not.toHaveBeenCalled();
    expect(screen.getByRole('slider', { name: '本集时间 0.0 秒' })).toBeInTheDocument();
  });

  it('supports keyboard seeking and returning the viewport to the playhead', () => {
    const onSeek = vi.fn();
    render(<VideoStoryboardTimeline segments={segments} selectedId={22} currentTime={16} statuses={{ 11: 'ready', 22: 'ready', 33: 'ready' }} onSelect={vi.fn()} onSeek={onSeek} />);
    const seek = screen.getByRole('slider', { name: '本集时间 16.0 秒' });
    fireEvent.change(seek, { target: { value: '17' } });
    expect(onSeek).toHaveBeenCalledWith({ storyboardId: 22, localTime: 2 });
    fireEvent.keyDown(seek, { key: 'Home' });
    expect(onSeek).toHaveBeenCalledWith({ storyboardId: 11, localTime: 0 });
    fireEvent.keyDown(seek, { key: 'End' });
    expect(onSeek).toHaveBeenCalledWith({ storyboardId: 33, localTime: 10 });
    const viewport = document.querySelector('.video-timeline-viewport') as HTMLDivElement;
    Object.defineProperty(viewport, 'clientWidth', { configurable: true, value: 200 });
    fireEvent.click(screen.getByRole('button', { name: '回到播放头' }));
    expect(viewport.scrollLeft).toBeGreaterThanOrEqual(0);
  });

  it('lets manual horizontal browsing pause follow until an explicit return', () => {
    vi.useFakeTimers();
    const onSeek = vi.fn();
    const { rerender } = render(<VideoStoryboardTimeline segments={segments} selectedId={11} currentTime={0} statuses={{ 11: 'ready', 22: 'ready', 33: 'ready' }} onSelect={vi.fn()} onSeek={onSeek} />);
    const viewport = document.querySelector('.video-timeline-viewport') as HTMLDivElement;
    Object.defineProperty(viewport, 'clientWidth', { configurable: true, value: 100 });
    vi.runAllTimers();
    fireEvent.scroll(viewport);
    rerender(<VideoStoryboardTimeline segments={segments} selectedId={11} currentTime={30} statuses={{ 11: 'ready', 22: 'ready', 33: 'ready' }} onSelect={vi.fn()} onSeek={onSeek} />);
    expect(viewport.scrollLeft).toBe(0);
    fireEvent.click(screen.getByRole('button', { name: '回到播放头' }));
    expect(viewport.scrollLeft).toBeGreaterThanOrEqual(0);
    vi.useRealTimers();
  });
});
