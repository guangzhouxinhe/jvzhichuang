export type TimelineInput = {
  storyboardId: number;
  durationSeconds: number;
  estimated: boolean;
};

export type TimelineSegment = TimelineInput & {
  start: number;
  end: number;
};

export type TimelineSeekTarget = {
  storyboardId: number;
  localTime: number;
};

const safeDuration = (value: number) =>
  Number.isFinite(value) ? Math.max(0, value) : 0;

export function buildTimeline(inputs: TimelineInput[]): TimelineSegment[] {
  let cursor = 0;
  return inputs.map((input) => {
    const durationSeconds = safeDuration(input.durationSeconds);
    const segment = {
      ...input,
      durationSeconds,
      start: cursor,
      end: cursor + durationSeconds,
    };
    cursor = segment.end;
    return segment;
  });
}

export function locateTimelineTime(
  segments: TimelineSegment[],
  seconds: number,
): TimelineSeekTarget | undefined {
  const nonEmpty = segments.filter((segment) => segment.end > segment.start);
  if (!nonEmpty.length) return undefined;
  const total = nonEmpty[nonEmpty.length - 1].end;
  const target = Math.min(total, Math.max(0, Number.isFinite(seconds) ? seconds : 0));
  const segment = nonEmpty.find((item) => target < item.end) || nonEmpty[nonEmpty.length - 1];
  return {
    storyboardId: segment.storyboardId,
    localTime: Math.min(segment.end - segment.start, Math.max(0, target - segment.start)),
  };
}
