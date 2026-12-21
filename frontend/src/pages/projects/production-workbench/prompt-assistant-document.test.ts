import { expect, it } from 'vitest';
import { encodePrompt, decodePrompt } from './prompt-assistant-document';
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
