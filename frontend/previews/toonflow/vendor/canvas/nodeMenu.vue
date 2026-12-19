<script setup>
import { computed, inject, nextTick, ref } from 'vue';
import { ElDivider, ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus';
import {
  IconArrowBackUp, IconArrowForwardUp, IconBox, IconChevronLeft, IconChevronRight, IconClipboard,
  IconCopy, IconCopyPlus, IconFileText, IconFolderPlus, IconLayoutColumns, IconLayoutGrid,
  IconLayoutRows, IconMicrophone, IconMusic, IconPencil, IconPhoto, IconPhotoAi, IconPlus, IconTrash,
  IconUpload, IconVideo, IconVideoPlus,
} from '@tabler/icons-vue';

const props = defineProps({ canUndo: Boolean, canRedo: Boolean, canPaste: Boolean, busy: Boolean, canUpload: Boolean });
const emit = defineEmits(['command']);
const popperTarget = inject('toonflowPopperTarget', undefined);
const menu = ref();
const menuAnchor = ref();
const menuLevel = ref('actions');
const directNodes = ref(false);
const fromToolbar = ref(false);
const openState = ref(false);
const custom = ref([]);
const creationMenu = [
  ['note', '文本', IconFileText], ['IMAGE', '图片', IconPhoto], ['VIDEO', '视频', IconVideo],
  ['AUDIO', '音频', IconMusic], ['generate-audio', '音频生成', IconMicrophone],
  ['generate-image', '图片生成', IconPhotoAi], ['scene', '白模预演TrumanMap', IconBox],
  ['generate-video', '视频生成', IconVideoPlus],
];
const icons = { rename: IconPencil, copy: IconCopy, duplicate: IconCopyPlus, delete: IconTrash,
  clipboard: IconClipboard, library: IconFolderPlus, horizontal: IconLayoutColumns,
  vertical: IconLayoutRows, grid: IconLayoutGrid };
const label = computed(() => ({ nodes: '添加节点', actions: '画布右键菜单', node: '节点右键菜单', selection: '选区操作', edge: '连线操作' }[menuLevel.value]));
let generation = 0;
async function openMenu(point, level = 'actions', items = []) {
  const id = ++generation;
  menu.value?.handleClose();
  await nextTick();
  if (id !== generation) return;
  custom.value = items;
  menuLevel.value = level;
  directNodes.value = level === 'nodes';
  fromToolbar.value = directNodes.value;
  menuAnchor.value = { getBoundingClientRect: () => new DOMRect(point.clientX, point.clientY, 0, 0) };
  await nextTick();
  if (id === generation) menu.value?.handleOpen();
}
function close() { generation++; menu.value?.handleClose(); }
function handleCommand(command) {
  if (command === 'nodes' || command === 'actions') { menuLevel.value = command; return; }
  close();
  emit('command', command);
}
defineExpose({ openMenu, close, openState });
</script>

<template>
  <el-dropdown ref="menu" trigger="contextmenu" virtual-triggering :virtual-ref="menuAnchor"
    :teleported="Boolean(popperTarget)" :append-to="popperTarget" :placement="fromToolbar ? 'top-start' : 'bottom-start'"
    :popper-options="{ strategy: 'fixed', modifiers: [{ name: 'preventOverflow', options: { altAxis: true, padding: 8 } }] }"
    popper-class="toonflow-node-menu" :show-arrow="false" :show-timeout="0" :hide-timeout="0" :hide-on-click="false"
    @command="handleCommand" @visible-change="openState = $event">
    <template #dropdown>
      <el-dropdown-menu class="nodeMenu" :aria-label="label">
        <template v-if="menuLevel === 'actions'">
          <el-dropdown-item command="upload" :icon="IconUpload" :disabled="!canUpload || busy">上传</el-dropdown-item>
          <el-dropdown-item command="nodes" :icon="IconPlus"><span>添加节点</span><IconChevronRight class="nextIcon" :size="14" /></el-dropdown-item>
          <el-divider />
          <el-dropdown-item command="undo" :icon="IconArrowBackUp" :disabled="!canUndo || busy">撤销</el-dropdown-item>
          <el-dropdown-item command="redo" :icon="IconArrowForwardUp" :disabled="!canRedo || busy">重做</el-dropdown-item>
          <el-divider />
          <el-dropdown-item command="paste" :icon="IconClipboard" :disabled="!canPaste || busy">粘贴</el-dropdown-item>
        </template>
        <template v-else-if="menuLevel === 'nodes'">
          <el-dropdown-item v-if="!directNodes" command="actions" :icon="IconChevronLeft">返回操作菜单</el-dropdown-item>
          <el-dropdown-item v-else disabled>添加节点</el-dropdown-item>
          <el-dropdown-item v-for="[id, text, icon] in creationMenu" :key="id" :command="`add:${id}`" :icon="icon" :disabled="busy">{{ text }}</el-dropdown-item>
          <el-divider />
          <el-dropdown-item command="upload" :icon="IconUpload" :disabled="!canUpload || busy">上传</el-dropdown-item>
        </template>
        <template v-else>
          <template v-for="item in custom" :key="item.id">
            <el-divider v-if="item.divide" />
            <el-dropdown-item :command="item.id" :icon="item.icon ?? icons[item.id]" :disabled="busy || item.disabled">{{ item.label }}</el-dropdown-item>
          </template>
        </template>
      </el-dropdown-menu>
    </template>
  </el-dropdown>
</template>

<style lang="scss" scoped>
.nodeMenu {
  min-width: 180px;
  :deep(.el-divider--horizontal) { margin: 4px 0; border-color: var(--el-border-color); }
  .nextIcon { margin-left: auto; }
}
</style>
