<!-- Adapted from Toonflow-app packages/nodeShared/src/components/mediaNodePreview.vue, MIT. -->
<script setup>
import { ref, watch } from 'vue';

const props = defineProps({ src: String });
const resolution = ref('');
const failed = ref(false);
watch(() => props.src, () => { resolution.value = ''; failed.value = false; });
function readSize(event) {
  const media = event.target;
  const [width, height] = media instanceof HTMLImageElement
    ? [media.naturalWidth, media.naturalHeight]
    : [media.videoWidth, media.videoHeight];
  resolution.value = width && height ? `${width}x${height}` : '';
}
</script>

<template>
  <div class="mediaNodePreview" @load.capture="readSize" @loadedmetadata.capture="readSize" @error.capture="failed = true; resolution = ''">
    <slot />
    <small v-if="failed" role="status">素材无法预览，可能已删除或无权访问。</small>
    <small v-else-if="resolution">{{ resolution }}</small>
  </div>
</template>
