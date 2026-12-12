import assert from 'node:assert/strict';
import { test } from 'node:test';
import { applyCandidate, makeCandidate } from './state.mjs';

const board = { id: 1, prompt: '原始提示词', duration: 10 };
test('applying a candidate synchronizes duration and retains an undo snapshot', () => {
  const candidate = makeCandidate(board, '匹配时长', 12);
  const result = applyCandidate(board, candidate, true);
  assert.equal(result.board.duration, 12);
  assert.equal(result.previous.prompt, '原始提示词');
  assert.equal(result.previous.duration, 10);
  assert.match(result.board.prompt, /12 秒/);
});
test('rejects stale candidates and candidates belonging to another storyboard', () => {
  const candidate = makeCandidate(board, '调整运镜', 10);
  assert.throws(() => applyCandidate({ ...board, prompt: '用户新编辑' }, candidate, true), /已变更/);
  assert.throws(() => applyCandidate({ ...board, id: 2 }, candidate, true), /已变更/);
});
test('non-duration optimization does not change duration and sync can be disabled', () => {
  assert.equal(makeCandidate(board, '调整运镜', 15).duration, 10);
  const candidate = makeCandidate(board, '匹配时长', 12);
  assert.equal(applyCandidate(board, candidate, false).board.duration, 10);
  assert.throws(() => makeCandidate(board, '匹配时长', 30), /4 至 15/);
});
