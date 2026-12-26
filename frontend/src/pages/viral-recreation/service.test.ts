import { expect, it } from 'vitest';
import { identify, platforms } from './platforms';
import { createStore } from './selection';

it('recognizes supported share text without authorizing lookalikes', () => {
  for (const [platform, domains] of Object.entries(platforms)) {
    expect(identify(`分享 https://${domains[0]}/v/123 复制`)).toBe(platform);
  }
  for (const text of [
    'https://douyin.com.fake.org/video',
    'https://fake@douyin.com/video',
    'https://x.com/1 https://x.com/2',
    'file:///test',
  ])
    expect(identify(text)).toBeUndefined();
});
it('selects the correct shot at cuts without tracks', () => {
  const store = createStore([
    { shotNo: 1, startMs: 0, endMs: 300 },
    { shotNo: 2, startMs: 300, endMs: 500 },
  ]);
  expect(store.selectItem(2)?.frame).toBe(300);
  expect(store.itemsAt(300).map((x) => x.shotNo)).toEqual([2]);
  expect(store.selectItem(3)).toBeUndefined();
});
