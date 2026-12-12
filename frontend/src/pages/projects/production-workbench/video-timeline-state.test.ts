import { describe, expect, it } from 'vitest';
import {
  buildTimeline,
  locateTimelineTime,
  type TimelineInput,
} from './video-timeline-state';

const inputs: TimelineInput[] = [
  { storyboardId: 11, durationSeconds: 15, estimated: false },
  { storyboardId: 22, durationSeconds: 12, estimated: false },
  { storyboardId: 33, durationSeconds: 10, estimated: true },
];

describe('video timeline state', () => {
  it('builds ordered proportional segments and assigns boundaries to the next shot', () => {
    const segments = buildTimeline(inputs);
    expect(segments).toEqual([
      { ...inputs[0], start: 0, end: 15 },
      { ...inputs[1], start: 15, end: 27 },
      { ...inputs[2], start: 27, end: 37 },
    ]);
    expect(locateTimelineTime(segments, 15)).toEqual({ storyboardId: 22, localTime: 0 });
    expect(locateTimelineTime(segments, 20)).toEqual({ storyboardId: 22, localTime: 5 });
  });

  it('clamps invalid input and the episode end without inventing an empty target', () => {
    const segments = buildTimeline([
      { storyboardId: 1, durationSeconds: -2, estimated: true },
      { storyboardId: 2, durationSeconds: Number.NaN, estimated: true },
      { storyboardId: 3, durationSeconds: 4, estimated: true },
    ]);
    expect(segments).toEqual([
      { storyboardId: 1, durationSeconds: 0, estimated: true, start: 0, end: 0 },
      { storyboardId: 2, durationSeconds: 0, estimated: true, start: 0, end: 0 },
      { storyboardId: 3, durationSeconds: 4, estimated: true, start: 0, end: 4 },
    ]);
    expect(locateTimelineTime(segments, -1)).toEqual({ storyboardId: 3, localTime: 0 });
    expect(locateTimelineTime(segments, 100)).toEqual({ storyboardId: 3, localTime: 4 });
    expect(locateTimelineTime([], 0)).toBeUndefined();
  });

  it('recomputes positions while preserving the storyboard identity and local time', () => {
    const before = buildTimeline(inputs);
    const target = locateTimelineTime(before, 20);
    const after = buildTimeline([
      { storyboardId: 11, durationSeconds: 16, estimated: false },
      ...inputs.slice(1),
    ]);
    expect(target).toEqual({ storyboardId: 22, localTime: 5 });
    expect(after.find((segment) => segment.storyboardId === target?.storyboardId)).toMatchObject({
      start: 16,
      end: 28,
    });
  });
});
