<!-- Adapted from Toonflow-app packages/nodeScaffold/src/nodeSkeleton.vue (MIT). -->
<script setup>
import { IconRefresh, IconTrash } from '@tabler/icons-vue';

defineProps({ label: String, icon: Object, focused: Boolean, busy: Boolean, canRetry: Boolean, canDelete: Boolean, detail: String });
defineEmits(['retry', 'delete']);
</script>

<template>
  <div class="toon-shot toon-media-shell">
    <div v-if="focused && $slots.top" class="floatingSlot topSlot toon-media-actions mediaToolbar nodrag nopan nowheel"
      @pointerdown.left.stop @mousedown.left.stop @dblclick.stop @keydown.stop @contextmenu.stop.prevent>
      <slot name="top" />
    </div>
    <div class="toon-node-name titleBar">
      <component :is="icon" v-if="icon" :size="16" aria-hidden="true" />
      <span :title="label">{{ label }}</span>
      <template v-if="focused">
        <button v-if="canRetry" class="nodrag" type="button" title="重新生成" aria-label="重新生成" :disabled="busy" @click.stop="$emit('retry')"><IconRefresh :size="15" /></button>
        <button v-if="canDelete" class="nodrag" type="button" title="删除节点" aria-label="删除节点" :disabled="busy" @click.stop="$emit('delete')"><IconTrash :size="15" /></button>
      </template>
      <small v-else-if="detail">{{ detail }}</small>
    </div>
    <div class="toon-node-body toon-media-body"><slot /></div>
    <div v-if="focused && $slots.bottom" class="floatingSlot bottomSlot toon-media-composer nodrag nopan nowheel"
      @pointerdown.left.stop @mousedown.left.stop @dblclick.stop @keydown.stop @contextmenu.stop.prevent>
      <slot name="bottom" />
    </div>
    <slot name="handles" />
  </div>
</template>
