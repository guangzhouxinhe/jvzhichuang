import { expect, it } from 'vitest';
import { changedDuration, encodePrompt, decodePrompt, rebindPrompt, replacePromptRange, slicePrompt } from './prompt-assistant-document';
import type { StoryboardPromptDocument } from './service';

it('keeps freeform bindings and shot order during optimization', () => {
  const original = { version: 3, freeform: true, nodes: [
    { type: 'text', text: '素材绑定：\n\n镜头 1（' },
    { type: 'duration', seconds: 3, shotId: 'a' },
    { type: 'text', text: '雨声\n镜头 2（' },
    { type: 'duration', seconds: 2, shotId: 'b' },
  ] } satisfies StoryboardPromptDocument;
  const encoded = encodePrompt(original);
  expect(decodePrompt(encoded.replace('雨声', '风声'), original).freeform).toBe(true);
  expect(() => decodePrompt(encoded.replace('素材绑定', '其他'), original)).toThrow();
  expect(() => decodePrompt(encoded.replace('镜头 2', '镜头 3'), original)).toThrow();
  expect(() => decodePrompt('[[REF:1]][[REF:0]]', original)).toThrow();
});

const document: StoryboardPromptDocument = { version: 2, nodes: [
  { type: 'text', text: '推近' },
  { type: 'mention', mediaType: 'IMAGE', sourceType: 'CHARACTER', sourceId: 7, displayName: '角色甲' },
] };

it('syncs board duration only when the total of real shot tags changes', () => {
  const timed = (seconds: number): StoryboardPromptDocument => ({ version: 3, nodes: [
    { type: 'duration', seconds: 2.5, shotId: 'a' }, { type: 'duration', seconds, shotId: 'b' },
  ] });
  expect(changedDuration(timed(2.5), timed(3.5))).toEqual({ durationSeconds: 6 });
  expect(changedDuration(timed(2.5), timed(2.5))).toEqual({});
  expect(changedDuration(document, document)).toEqual({});
});

it('keeps current voice when only performance direction changed on an older dialogue', () => {
  const line = { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 7, speakerName: '乙', text: '乙（震惊）：真的？' } as const;
  const current = { ...line, voiceMode: 'NONE', text: '乙（震惊转兴奋）：真的？' } as const;
  expect(rebindPrompt({ version: 3, nodes: [line] }, { version: 3, nodes: [current] }).nodes[0])
    .toMatchObject({ text: line.text, voiceMode: 'NONE' });
});

it('edits a fragment without dropping repeated references or changing surrounding text', () => {
  const full = { ...document, freeform: true, nodes: [...document.nodes, { type: 'text' as const, text: '\n回头' }] };
  const range = { start: 1, end: 5 };
  expect(slicePrompt(full, range).nodes).toEqual([{ type: 'text', text: '近' }, document.nodes[1], { type: 'text', text: '\n回' }]);
  expect(replacePromptRange(full, range, [document.nodes[1], document.nodes[1]])).toEqual({
    ...full, nodes: [{ type: 'text', text: '推' }, document.nodes[1], document.nodes[1], { type: 'text', text: '头' }],
  });
});

it('restores with the current variant and voice, refusing ambiguous history bindings', () => {
  const mention = { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 41,
    variantId: 41, assetType: 'CHARACTER', assetId: 7, displayName: '角色甲' } as const;
  const line = { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', text: '原话', speakerId: 7, voiceMode: 'NONE' } as const;
  const old: StoryboardPromptDocument = { version: 3, nodes: [mention, mention, line] };
  const current: StoryboardPromptDocument = { version: 3, nodes: [
    { ...mention, sourceId: 42, variantId: 42 }, { ...line, voiceMode: 'INHERIT' },
  ] };
  expect(rebindPrompt(old, current).nodes).toEqual([current.nodes[0], ...current.nodes]);
  expect(() => rebindPrompt(old, { ...current, nodes: [...current.nodes, { ...mention, sourceId: 43, variantId: 43 }] })).toThrow(/角色甲/);
});

it('round trips protected references without letting the model invent source IDs', () => {
  const encoded = encodePrompt(document);
  const result = decodePrompt(`缓慢${encoded}`, document);
  expect(result.nodes).toEqual([{ type: 'text', text: '缓慢推近' }, document.nodes[1]]);
});

it('rejects removed or invented reference markers', () => {
  expect(() => decodePrompt('没有引用', document)).toThrow();
  expect(() => decodePrompt(`${encodePrompt(document)}[[REF:8]]`, document)).toThrow();
});

it('preserves duration and dialogue nodes and document version during optimization', () => {
  const tools = { version: 3, nodes: [
    { type: 'text', text: '镜头1 ' },
    { type: 'duration', shotId: 'shot-1', seconds: 2.5 },
    { type: 'dialogue', shotId: 'shot-1', kind: 'DIALOGUE', speakerId: 7, speakerName: '角色甲', text: '原话。' },
  ] } as StoryboardPromptDocument;
  expect(decodePrompt(encodePrompt(tools), tools)).toEqual(tools);
  expect(() => decodePrompt('镜头1 [[REF:0]]', tools)).toThrow();
});

it('preserves standalone voice identity and mode without introducing dialogue during optimization', () => {
  const voices: StoryboardPromptDocument = { version: 3, nodes: [
    { type: 'text', text: 'Camera moves closer. ' },
    { type: 'voice', speakerId: 7, speakerName: 'Actor', voiceMode: 'EXPLICIT',
      voice: { sourceProjectId: 2, resourceType: 'SYSTEM_AUDIO_ASSET', resourceId: 50, name: 'Voice' } },
    { type: 'voice', speakerId: 8, speakerName: 'Second actor', voiceMode: 'NONE' },
  ] };
  expect(decodePrompt(encodePrompt(voices), voices)).toEqual(voices);
  expect(() => decodePrompt('Camera moves closer. [[REF:0]]', voices)).toThrow();
});
