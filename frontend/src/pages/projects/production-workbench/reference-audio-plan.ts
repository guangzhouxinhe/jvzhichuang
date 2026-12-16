import { MIN_REFERENCE_SECONDS, shortAudioError } from '@/utils/reference-audio';
import type { ProjectModelOption } from './ai-config/service';
import type { StoryboardPromptNode } from './service';
import type { PromptVoice } from './usePromptVoiceLabels';

type Sample = PromptVoice['audio'][number];
type Entry = { key: string; names: string[]; seconds?: number; sample?: Sample; speakers?: Map<number, string> };
type Mention = Extract<StoryboardPromptNode, { type: 'mention' }> & { durationSeconds?: number };

export function referenceAudioPlan(nodes: StoryboardPromptNode[], voices: Map<number, PromptVoice>,
  enabled: boolean, options: Mention[], limits: ProjectModelOption['constraints']) {
  const images = new Set<string>();
  const videos = new Set<string>();
  const audio = new Map<string, Entry>();
  const speakers = new Map<number, string>();
  let pending = false;
  let problem = '';
  for (const node of nodes) {
    if (enabled && node.type === 'dialogue' && node.speakerId && node.text.trim()) {
      speakers.set(node.speakerId, node.speakerName || `角色 ${node.speakerId}`);
    }
    if (node.type !== 'mention') continue;
    const key = `${node.sourceType}:${node.sourceId}`;
    if (node.mediaType === 'IMAGE') images.add(key);
    if (node.mediaType === 'VIDEO') videos.add(key);
    if (node.mediaType === 'AUDIO') {
      const option = options.find(item => item.sourceType === node.sourceType && item.sourceId === node.sourceId);
      audio.set(key, { key, names: [node.displayName], seconds: option?.durationSeconds });
    }
  }
  for (const [id, name] of speakers) {
    const voice = voices.get(id);
    if (!voice || ['音色读取中', '音色读取失败', '音色待绑定保存'].includes(voice.label)) pending = true;
    if (voice?.label === '音色设置冲突') problem ||= `${name}的音色设置冲突，请统一台词音色。`;
    for (const sample of voice?.audio ?? []) {
      const key = `${sample.resourceType}:${sample.resourceId}`;
      const entry: Entry = audio.get(key) ?? { key, names: [] };
      if (!entry.names.includes(name)) entry.names.push(name);
      entry.speakers ??= new Map();
      entry.speakers.set(id, name);
      audio.set(key, { ...entry, sample, seconds: sample.durationSeconds ?? entry.seconds });
    }
  }
  const rows = [...audio.values()];
  const rule = limits?.audio;
  const min = rule?.minDurationSeconds ?? 0;
  const max = rule?.maxDurationSeconds ?? Infinity;
  const totalLimit = rule?.maxTotalDurationSeconds;
  const complete = !pending && rows.every(row => row.seconds != null);
  for (const row of rows) {
    const reason = shortAudioError(row.seconds);
    if (reason) problem ||= `${row.names.join('、')}：${reason}`;
  }
  if (rule?.maxCount != null && rows.length > rule.maxCount) {
    problem ||= `已引用 ${rows.length} 条音频，最多 ${rule.maxCount} 条。请减少引用或更换模型。`;
  }
  const floor = Math.max(MIN_REFERENCE_SECONDS, min);
  if (rows.length && (max < floor || (totalLimit != null && floor * rows.length > totalLimit))) {
    problem ||= '无法同时满足单条和总时长限制，请减少音频或更换模型。';
  }
  const targets = rows.map(({ seconds }) => seconds == null || shortAudioError(seconds)
    ? seconds : Math.min(max, seconds < min ? min + 0.1 : seconds));
  const total = () => targets.reduce<number>((sum, value) => sum + (value ?? 0), 0);
  if (!problem && complete && totalLimit != null && total() > totalLimit + 1e-9) {
    // Divide the remaining milliseconds equally, keeping shorter samples intact.
    let remaining = Math.max(Math.round(floor * 1000) * rows.length, Math.round(totalLimit * 1000) - 200);
    const order = targets.map((value, i) => ({ ms: Math.round((value ?? 0) * 1000), i }))
      .sort((a, b) => a.ms - b.ms);
    order.forEach(({ ms, i }, index) => {
      const allocated = Math.min(ms, Math.floor(remaining / (order.length - index)));
      targets[i] = allocated / 1000;
      remaining -= allocated;
    });
  }
  return { rows, targets, pending, problem, images: images.size, videos: videos.size,
    seconds: complete && !problem ? total() : undefined, totalLimit };
}
