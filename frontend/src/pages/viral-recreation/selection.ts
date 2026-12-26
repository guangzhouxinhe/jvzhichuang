// Adapted from Hypit Studio packages/studio/src/ui/selection.ts, 11ddf34.
// Modified for a single ordered shot list in milliseconds. See public/Hypit-LICENSE.txt.
type Item = { shotNo: number; startMs: number; endMs: number };
export function createStore<T extends Item>(items: readonly T[]) {
  const clamp = (frame: number) =>
    Math.max(0, Math.min(Math.round(frame), (items.at(-1)?.endMs ?? 1) - 1));
  return {
    itemsAt(frame: number) {
      return items.filter(
        (item) => frame >= item.startMs && frame < item.endMs,
      );
    },
    selectItem(itemId: number) {
      const item = items.find((candidate) => candidate.shotNo === itemId);
      if (item === undefined) return;
      return { item, frame: clamp(item.startMs) };
    },
  };
}
