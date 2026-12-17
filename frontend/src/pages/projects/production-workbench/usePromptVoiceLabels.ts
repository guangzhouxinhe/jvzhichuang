import { useEffect, useState } from 'react';
import { queryCharacterVoice, queryStoryboardCharacterVoice } from '@/pages/asset-library/audio-service';
import { VOICE_REFERENCE_CHANGED, type VoiceReferenceChange } from '@/pages/asset-library/voice-reference-events';
import type { StoryboardAssetReference, StoryboardPromptNode } from './service';

export type PromptVoiceBinding = Pick<StoryboardAssetReference, 'id' | 'assetType' | 'assetId' | 'variantId'>;
type VoiceResource = NonNullable<Extract<StoryboardPromptNode, { type: 'voice' }>['voice']> & { durationSeconds?: number };
export type PromptVoice = { label: string; audio: readonly VoiceResource[] };

// Keep picker metadata out of the stored prompt document.
const pickedDurations = new Map<string, number>();
const voiceKey = (voice: VoiceResource) => `${voice.sourceProjectId}:${voice.resourceType}:${voice.resourceId}`;
export function rememberVoiceDuration(voice: VoiceResource) {
  if (voice.durationSeconds != null) pickedDurations.set(voiceKey(voice), voice.durationSeconds);
}

export default function usePromptVoiceLabels(projectId: number | undefined, storyboardId: number | undefined,
  nodes: StoryboardPromptNode[], bindings: PromptVoiceBinding[] = []) {
  return new Map([...usePromptVoices(projectId, storyboardId, nodes, bindings)].map(([id, voice]) => [id, voice.label]));
}

export function usePromptVoices(projectId: number | undefined, storyboardId: number | undefined,
  nodes: StoryboardPromptNode[], bindings: PromptVoiceBinding[] = []) {
  const speakers = [...new Set(nodes.flatMap(node =>
    (node.type === 'dialogue' || node.type === 'voice') && node.speakerId ? [node.speakerId] : []))];
  const explicit = new Map<number, PromptVoice>();
  const identities = new Map<number, string>();
  for (const node of nodes) {
    if ((node.type !== 'dialogue' && node.type !== 'voice') || !node.speakerId || !node.voiceMode || node.voiceMode === 'INHERIT') continue;
    const label = node.voiceMode === 'NONE' ? '无参考音色'
      : `本分镜指定音色：${node.voice?.name || '已指定'}`;
    const identity = JSON.stringify([node.voiceMode, node.voice?.sourceProjectId, node.voice?.resourceType, node.voice?.resourceId]);
    const conflict = identities.has(node.speakerId) && identities.get(node.speakerId) !== identity
      || explicit.get(node.speakerId)?.label === '音色设置冲突';
    const voice: VoiceResource | undefined = node.voice;
    explicit.set(node.speakerId, { label: conflict ? '音色设置冲突' : label,
      audio: !conflict && node.voiceMode === 'EXPLICIT' && voice
        ? [{ ...voice, durationSeconds: voice.durationSeconds ?? pickedDurations.get(voiceKey(voice)) }] : [] });
    identities.set(node.speakerId, identity);
  }
  const pending = new Set(storyboardId ? bindings.filter(binding => binding.assetType === 'CHARACTER' && !binding.id)
    .map(binding => binding.assetId) : []);
  const requests = speakers.filter(id => !explicit.has(id) && !pending.has(id)).map(characterId => ({
    characterId,
    variants: storyboardId ? [...new Set(bindings.filter(binding => binding.assetType === 'CHARACTER'
      && binding.assetId === characterId).map(binding => binding.variantId ?? null))] : [],
  }));
  const [revision, setRevision] = useState(0);
  const requestKey = JSON.stringify({ projectId, storyboardId, requests, revision });
  const [loaded, setLoaded] = useState<{ key: string; voices: Map<number, PromptVoice> }>();
  useEffect(() => {
    const scope = JSON.parse(requestKey) as { projectId?: number; storyboardId?: number;
      requests: { characterId: number; variants: (number | null)[] }[] };
    if (!scope.projectId || !scope.requests.length) return;
    const project = scope.projectId;
    const controller = new AbortController();
    const changed = (event: Event) => {
      const change = (event as CustomEvent<VoiceReferenceChange>).detail;
      if (change.projectId === project && (!change.storyboardId || change.storyboardId === scope.storyboardId)
        && scope.requests.some(request => request.characterId === change.characterId)) {
        setRevision(value => value + 1);
      }
    };
    window.addEventListener(VOICE_REFERENCE_CHANGED, changed);
    void Promise.all(scope.requests.map(async ({ characterId, variants }) => {
      try {
        const values = scope.storyboardId && variants.length
          ? await Promise.all(variants.map(variantId => queryStoryboardCharacterVoice(project, characterId,
            { id: scope.storyboardId as number, variantId }, controller.signal).then(response => {
              if (!response.success) throw new Error('Voice lookup failed');
              return response.data;
            })))
          : [await queryCharacterVoice(project, characterId, controller.signal).then(response => {
            if (!response.success) throw new Error('Voice lookup failed');
            return { audio: response.data, overridden: false };
          })];
        const labels = [...new Set(values.map(value => value.audio
          ? `${value.overridden ? '分镜音色' : '继承音色'}：${value.audio.name}` : '音色未配置'))];
        const audio = new Map<string, VoiceResource>();
        for (const value of values) {
          if (value.audio) audio.set(JSON.stringify([value.audio.sourceProjectId, value.audio.resourceType, value.audio.resourceId]), value.audio);
        }
        return [characterId, { label: labels.join('；'), audio: [...audio.values()] }] as const;
      } catch {
        return [characterId, { label: '音色读取失败', audio: [] }] as const;
      }
    })).then(entries => {
      if (!controller.signal.aborted) setLoaded({ key: requestKey, voices: new Map(entries) });
    });
    return () => {
      controller.abort();
      window.removeEventListener(VOICE_REFERENCE_CHANGED, changed);
    };
  }, [requestKey]);
  return new Map<number, PromptVoice>(speakers.map(id => [id, explicit.get(id)
    || (pending.has(id) ? { label: '音色待绑定保存', audio: [] } : undefined)
    || (loaded?.key === requestKey ? loaded.voices.get(id) : undefined)
    || { label: projectId ? '音色读取中' : '继承角色音色', audio: [] }]));
}
