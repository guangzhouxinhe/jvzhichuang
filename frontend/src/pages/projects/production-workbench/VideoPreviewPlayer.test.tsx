import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import VideoPreviewPlayer from './VideoPreviewPlayer';

const props = {
  src: '/first.mp4',
  label: '分镜1',
  sourceLabel: '分镜原始视频',
  empty: <div>无视频</div>,
  leadingControls: null,
  trailingControls: null,
  previous: null,
  next: null,
};
const pause = vi.fn();
const play = vi.fn();
beforeEach(() => {
  vi.clearAllMocks();
  play.mockResolvedValue(undefined);
  Object.defineProperty(HTMLMediaElement.prototype, 'pause', {
    configurable: true,
    value: pause,
  });
  Object.defineProperty(HTMLMediaElement.prototype, 'play', {
    configurable: true,
    value: play,
  });
  Object.defineProperty(HTMLMediaElement.prototype, 'load', {
    configurable: true,
    value: vi.fn(),
  });
});
afterEach(() => vi.useRealTimers());
describe('video preview controls', () => {
  it('toggles playback when the video image is clicked', async () => {
    render(<VideoPreviewPlayer {...props} />);
    const video = screen.getByLabelText('当前视频');

    fireEvent.click(video);
    await act(async () => {});
    expect(play).toHaveBeenCalledTimes(1);

    fireEvent.play(video);
    fireEvent.click(video);
    await act(async () => {});
    expect(pause).toHaveBeenCalled();
  });

  it('seeks by actual media duration and changes the real element volume', () => {
    render(<VideoPreviewPlayer {...props} previewDuration={6} />);
    const video = screen.getByLabelText('当前视频') as HTMLVideoElement;
    Object.defineProperty(video, 'duration', { configurable: true, value: 12 });
    fireEvent.loadedMetadata(video);
    fireEvent.change(screen.getByLabelText('播放进度'), {
      target: { value: '4' },
    });
    fireEvent.change(screen.getByLabelText('音量'), {
      target: { value: '0.5' },
    });
    expect(video.currentTime).toBe(4);
    expect(video.volume).toBe(0.5);
    expect(screen.getByText('/ 00:12')).toBeInTheDocument();
  });
  it('applies the latest external seek after media metadata and reports its playback snapshot', () => {
    const snapshot = vi.fn();
    const applied = vi.fn();
    render(
      <VideoPreviewPlayer
        {...props}
        playbackKey="shot:11"
        seekRequest={{ requestId: 2, playbackKey: 'shot:11', seconds: 4 }}
        onPlaybackSnapshot={snapshot}
        onSeekApplied={applied}
      />,
    );
    const video = screen.getByLabelText('当前视频') as HTMLVideoElement;
    Object.defineProperty(video, 'duration', { configurable: true, value: 12 });
    fireEvent.loadedMetadata(video);
    expect(video.currentTime).toBe(4);
    expect(applied).toHaveBeenCalledWith(2, 4);
    expect(snapshot).toHaveBeenCalledWith(expect.objectContaining({
      playbackKey: 'shot:11', currentTime: 0, duration: 12, measured: true,
    }));
  });
  it('clamps a restored local position when the replacement media is shorter', () => {
    const applied = vi.fn();
    render(
      <VideoPreviewPlayer
        {...props}
        playbackKey="shot:11"
        seekRequest={{ requestId: 3, playbackKey: 'shot:11', seconds: 9 }}
        onSeekApplied={applied}
      />,
    );
    const video = screen.getByLabelText('当前视频') as HTMLVideoElement;
    Object.defineProperty(video, 'duration', { configurable: true, value: 4 });
    fireEvent.loadedMetadata(video);
    expect(video.currentTime).toBe(4);
    expect(applied).toHaveBeenCalledWith(3, 4);
  });
  it('ignores a seek request for an old playback key after the media changes', () => {
    const applied = vi.fn();
    const view = render(
      <VideoPreviewPlayer
        {...props}
        playbackKey="shot:11"
        seekRequest={{ requestId: 1, playbackKey: 'shot:11', seconds: 4 }}
        onSeekApplied={applied}
      />,
    );
    const oldVideo = screen.getByLabelText('当前视频') as HTMLVideoElement;
    Object.defineProperty(oldVideo, 'duration', { configurable: true, value: 12 });
    view.rerender(
      <VideoPreviewPlayer
        {...props}
        src="/second.mp4"
        playbackKey="shot:22"
        seekRequest={{ requestId: 1, playbackKey: 'shot:11', seconds: 9 }}
        onSeekApplied={applied}
      />,
    );
    const newVideo = screen.getByLabelText('当前视频') as HTMLVideoElement;
    Object.defineProperty(newVideo, 'duration', { configurable: true, value: 8 });
    fireEvent.loadedMetadata(newVideo);
    expect(newVideo.currentTime).toBe(0);
    expect(applied).not.toHaveBeenCalled();
  });
  it('does not let a late old-media event change the new media time', () => {
    const view = render(<VideoPreviewPlayer {...props} playbackKey="shot:11" />);
    const oldVideo = screen.getByLabelText('当前视频') as HTMLVideoElement;
    view.rerender(<VideoPreviewPlayer {...props} src="/second.mp4" playbackKey="shot:22" />);
    const newVideo = screen.getByLabelText('当前视频') as HTMLVideoElement;
    Object.defineProperty(newVideo, 'duration', { configurable: true, value: 8 });
    fireEvent.loadedMetadata(newVideo);
    fireEvent.timeUpdate(oldVideo, { currentTime: 7 });
    expect(screen.getByLabelText('播放进度')).toHaveValue('0');
  });

  it('reports an estimated snapshot while a missing clip is previewed', () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'performance'] });
    const snapshot = vi.fn();
    render(
      <VideoPreviewPlayer
        {...props}
        src={undefined}
        playbackKey="shot:22"
        previewDuration={6}
        onPlaybackSnapshot={snapshot}
      />,
    );
    fireEvent.click(screen.getByRole('button', { name: '播放' }));
    act(() => vi.advanceTimersByTime(1000));
    expect(snapshot).toHaveBeenCalledWith(expect.objectContaining({
      playbackKey: 'shot:22', duration: 6, measured: false,
    }));
  });
  it('releases the old media when switching shots and pauses while task records are open', () => {
    const view = render(<VideoPreviewPlayer {...props} active />);
    const oldVideo = screen.getByLabelText('当前视频');
    view.rerender(<VideoPreviewPlayer {...props} src="/second.mp4" active />);
    expect(oldVideo).not.toHaveAttribute('src');
    const calls = pause.mock.calls.length;
    view.rerender(
      <VideoPreviewPlayer {...props} src="/second.mp4" active={false} />,
    );
    expect(pause.mock.calls.length).toBeGreaterThan(calls);
  });
  it('does not apply an old play failure to a newly selected shot', async () => {
    let reject: (error: Error) => void = () => {};
    play.mockImplementation(
      () =>
        new Promise((_resolve, fail) => {
          reject = fail;
        }),
    );
    const view = render(<VideoPreviewPlayer {...props} />);
    fireEvent.click(screen.getByRole('button', { name: '播放' }));
    view.rerender(<VideoPreviewPlayer {...props} src="/second.mp4" />);
    await act(async () => reject(new Error('old video failed')));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('plays, pauses, seeks, and replays a placeholder using the shot duration', () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'performance'] });
    render(<VideoPreviewPlayer {...props} src={undefined} previewDuration={6} />);
    const seek = screen.getByLabelText('播放进度');
    expect(seek).toHaveAttribute('max', '6');
    expect(screen.getByText('分镜预演')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '播放' }));
    act(() => vi.advanceTimersByTime(1500));
    expect(Number((seek as HTMLInputElement).value)).toBeCloseTo(1.5);
    fireEvent.click(screen.getByRole('button', { name: '暂停' }));
    act(() => vi.advanceTimersByTime(1000));
    expect(Number((seek as HTMLInputElement).value)).toBeCloseTo(1.5);
    fireEvent.change(seek, { target: { value: '4' } });
    fireEvent.click(screen.getByRole('button', { name: '播放' }));
    act(() => vi.advanceTimersByTime(2100));
    expect(seek).toHaveValue('6');
    expect(screen.getByRole('button', { name: '播放' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: '播放' }));
    act(() => vi.advanceTimersByTime(1000));
    expect(Number((seek as HTMLInputElement).value)).toBeCloseTo(1);
    expect(play).not.toHaveBeenCalled();
  });

  it('resets between missing clips and pauses placeholder playback when inactive', () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'performance'] });
    const view = render(<VideoPreviewPlayer {...props} src={undefined} previewDuration={6} playbackKey={1} />);
    fireEvent.click(screen.getByRole('button', { name: '播放' }));
    act(() => vi.advanceTimersByTime(1000));
    view.rerender(<VideoPreviewPlayer {...props} src={undefined} previewDuration={6} playbackKey={2} />);
    expect(screen.getByLabelText('播放进度')).toHaveValue('0');
    fireEvent.click(screen.getByRole('button', { name: '播放' }));
    act(() => vi.advanceTimersByTime(1000));
    view.rerender(<VideoPreviewPlayer {...props} src={undefined} previewDuration={6} playbackKey={2} active={false} />);
    act(() => vi.advanceTimersByTime(2000));
    expect(Number((screen.getByLabelText('播放进度') as HTMLInputElement).value)).toBeCloseTo(1);
    expect(screen.getByRole('button', { name: '播放' })).toBeInTheDocument();
  });

  it('disables playback when there is neither media nor a storyboard to preview', () => {
    render(<VideoPreviewPlayer {...props} src={undefined} />);
    expect(screen.getByRole('button', { name: '播放' })).toBeDisabled();
  });
});
