<!-- Adapted from Toonflow-app packages/nodeShared/src/components/referenceItem.vue and referenceCard.vue (MIT). -->
<script setup>
import { IconMusic, IconPhoto, IconScript, IconVideo, IconX } from '@tabler/icons-vue';
import { VueDraggable } from 'vue-draggable-plus';

const props = defineProps({ items: { type: Array, required: true } });
const emit = defineEmits(['remove', 'insert', 'preview', 'reorder', 'sort']);
const icons = { IMAGE: IconPhoto, VIDEO: IconVideo, AUDIO: IconMusic, STRING: IconScript };
</script>

<template>
  <VueDraggable v-if="props.items.length" :model-value="props.items" class="referenceList" aria-label="输入引用"
    :animation="180" direction="horizontal" ghost-class="referenceGhost" handle=".referencePreview"
    @update:model-value="emit('sort', $event.map(item => item.id))">
    <div v-for="(item, index) in items" :key="item.id" class="referenceItem" role="group"
      :aria-label="`引用 ${index + 1}：${item.name}`" :title="item.name"
      @keydown.alt.left.prevent="$emit('reorder', index, index - 1)"
      @keydown.alt.right.prevent="$emit('reorder', index, index + 1)">
      <button type="button" class="referencePreview" :title="item.text || item.name" :aria-label="`预览引用 ${index + 1}`" @click="item.preview && $emit('preview', item)">
        <img v-if="item.thumbnail" :src="item.thumbnail" alt="" draggable="false" />
        <component :is="icons[item.kind] || IconPhoto" v-else :size="19" aria-hidden="true" />
      </button>
      <button type="button" class="indexBadge" :title="`在提示词中插入引用 ${index + 1}`"
        :aria-label="`在提示词中插入引用 ${index + 1}`" @click="$emit('insert', item, index)">{{ index + 1 }}</button>
      <button type="button" class="removeButton" :aria-label="`删除引用 ${index + 1}`" title="删除引用" @click="$emit('remove', item)"><IconX :size="12" /></button>
    </div>
  </VueDraggable>
</template>
