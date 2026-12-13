<script setup>
import { computed, ref, watch } from 'vue';

const props = defineProps({ shot: Object, input: Object, load: Function });
const result = ref(null);
const failure = ref(false);
const preview = computed(() => {
  const audio = props.input.voice?.voice;
  if (!audio || !Number.isSafeInteger(audio.resourceId) || audio.resourceId <= 0) return result.value?.audio?.previewUrl;
  if (audio.resourceType === 'SYSTEM_AUDIO_ASSET') return `/api/system-audio/${audio.resourceId}/playback`;
  if (!Number.isSafeInteger(audio.sourceProjectId) || audio.sourceProjectId <= 0) return undefined;
  const type = audio.resourceType === 'PROJECT_AUDIO_ASSET' ? 'audio-assets' : audio.resourceType === 'AI_VOICE_RESULT' ? 'ai-voice-results' : null;
  return type ? `/api/projects/${audio.sourceProjectId}/${type}/${audio.resourceId}/playback` : undefined;
});
watch(() => [props.shot.id, props.input.characterId, props.input.variantId, props.input.bound,
  props.input.voice?.voiceMode].join(':'), (_, __, onCleanup) => {
  result.value = null;
  failure.value = false;
  if (props.input.voice) return;
  const controller = new AbortController();
  onCleanup(() => controller.abort());
  props.load(props.shot.id, props.input.characterId, props.input.variantId ?? undefined, props.input.bound, controller.signal)
    .then(value => { if (!controller.signal.aborted) result.value = value; })
    .catch(() => { if (!controller.signal.aborted) failure.value = true; });
}, { immediate: true });
</script>

<template>
  <div class="toon-chain-voice">
    <small v-if="input.voice?.voiceMode === 'CONFLICT'">音色设置冲突</small>
    <small v-else-if="input.voice?.voiceMode === 'NONE'">本镜不用参考音色</small>
    <small v-else-if="failure">音色读取失败</small>
    <small v-else-if="!result && !input.voice">音色读取中…</small>
    <small v-else-if="input.voice || result?.audio">
      {{ input.voice || result?.overridden ? '分镜音色' : '继承音色' }}：{{ input.voice?.voice?.name || result?.audio?.name || '已指定' }} ·
      {{ !input.speaking ? '本镜无台词，不提交' : !shot.settings.generateAudio ? '生成音频未开启' : shot.voiceLimit === 0 ? '当前模型不支持参考音频' : shot.voiceLimit == null ? '是否提交取决于所用模型' : '符合随本镜提交条件' }}
    </small>
    <small v-else>未配置参考音色</small>
    <audio v-if="preview" :src="preview" controls preload="none" class="nodrag nopan nowheel" aria-label="角色音色试听" @keydown.stop />
  </div>
</template>
