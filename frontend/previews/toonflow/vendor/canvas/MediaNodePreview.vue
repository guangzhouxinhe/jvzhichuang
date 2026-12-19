<!-- Adapted from Toonflow-app packages/nodeShared/src/components/mediaNodePreview.vue, MIT. -->
<script setup>
import { ref, watch } from 'vue';

const props = defineProps({ src: String });
const emit = defineEmits(['resolution']);
const failed = ref(false);
watch(() => props.src, () => { emit('resolution', ''); failed.value = false; });
function readSize(event) {
  const media = event.target;
  const [width, height] = media instanceof HTMLImageElement
    ? [media.naturalWidth, media.naturalHeight]
    : [media.videoWidth, media.videoHeight];
  emit('resolution', width && height ? `${width}×${height}` : '');
}
</script>

<template>
  <div class="mediaNodePreview" @load.capture="readSize" @loadedmetadata.capture="readSize" @error.capture="failed = true; emit('resolution', '')">
    <slot />
    <small v-if="failed" role="status">素材无法预览，可能已删除或无权访问。</small>
  </div>
</template>
