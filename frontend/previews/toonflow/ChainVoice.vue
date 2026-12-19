<script setup>
import { shortAudioError } from '../../src/utils/reference-audio';
import { computed } from 'vue';

const props = defineProps({ uses: Array, shots: Map, input: Object });
const result = computed(() => props.input.effectiveVoice);
const seconds = computed(() => (props.input.voice?.voice ?? result.value?.audio)?.durationSeconds);
const status = computed(() => {
  const reasons = new Map();
  for (const { shotId, number, input } of props.uses) {
    const shot = props.shots.get(shotId);
    const reason = !input.speaking ? '无台词' : !shot?.settings?.generateAudio ? '未开启生成音频'
      : shot.voiceLimit === 0 ? '模型不支持参考音频' : '参考音色';
    if (!reasons.has(reason)) reasons.set(reason, new Set());
    reasons.get(reason).add(number);
  }
  return [...reasons].map(([reason, numbers]) => `${reason}：${[...numbers].join('、')} 镜`).join(' · ');
});
const preview = computed(() => {
  const audio = props.input.voice?.voice;
  if (!audio || !Number.isSafeInteger(audio.resourceId) || audio.resourceId <= 0) return result.value?.audio?.previewUrl;
  if (audio.resourceType === 'SYSTEM_AUDIO_ASSET') return `/api/system-audio/${audio.resourceId}/playback`;
  if (!Number.isSafeInteger(audio.sourceProjectId) || audio.sourceProjectId <= 0) return undefined;
  const type = audio.resourceType === 'PROJECT_AUDIO_ASSET' ? 'audio-assets' : audio.resourceType === 'AI_VOICE_RESULT' ? 'ai-voice-results' : null;
  return type ? `/api/projects/${audio.sourceProjectId}/${type}/${audio.resourceId}/playback` : undefined;
});
</script>

<template>
  <div class="toon-chain-voice">
    <small v-if="input.voice?.voiceMode === 'CONFLICT'">音色设置冲突</small>
    <small v-else-if="input.voice?.voiceMode === 'NONE'">本镜不用参考音色</small>
    <small v-else-if="input.voiceFailed">音色读取失败</small>
    <small v-else-if="!result && !input.voice">音色读取中…</small>
    <small v-else-if="input.voice || result?.audio">
      {{ input.voice?.voice?.name || result?.audio?.name || '已指定' }} ·
      {{ seconds == null ? '时长待核实' : shortAudioError(seconds) || `${seconds} 秒` }}
      <span class="toon-shot-description" :title="status">{{ status }}</span>
    </small>
    <small v-else>未配置参考音色</small>
    <audio v-if="preview" :src="preview" controls preload="none" class="nodrag nopan nowheel" aria-label="角色音色试听" @keydown.stop />
  </div>
</template>
