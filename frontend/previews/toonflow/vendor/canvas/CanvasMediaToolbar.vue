<!-- Toolbar order and slots adapted from Toonflow-app nodeSkeleton and videoNode (MIT). -->
<script setup>
import { IconArrowsMaximize, IconArrowsExchange, IconClockHour4, IconDownload, IconFolderPlus, IconMusic, IconPencil, IconPhotoScan } from '@tabler/icons-vue';
defineProps({ source: Object, library: Boolean, replace: Boolean, history: Boolean, extract: Boolean, frames: Boolean, repair: Boolean, mark: Boolean, busy: Boolean, managedDownload: Boolean });
defineEmits(['library', 'replace', 'history', 'extract', 'frames', 'fullscreen', 'download', 'mark']);
</script>

<template>
  <button v-if="library" type="button" :disabled="busy" @click="$emit('library')"><IconFolderPlus :size="15" /> 添加到素材库</button>
  <button v-if="extract" type="button" @click="$emit('extract')"><IconMusic :size="15" /> 提取声音</button>
  <button v-if="frames" type="button" @click="$emit('frames')"><IconPhotoScan :size="15" /> 逐帧查看／截帧</button>
  <button v-if="history" type="button" @click="$emit('history')"><IconClockHour4 :size="15" /> 历史记录</button>
  <button v-if="replace" type="button" @click="$emit('replace')"><IconArrowsExchange :size="15" /> 替换{{ ({ IMAGE: '图片', VIDEO: '视频', AUDIO: '音频' })[source?.kind] }}</button>
  <button v-if="repair" type="button" disabled title="原版修图所用模型当前未接入">修图</button>
  <span v-if="source?.preview || source?.download" class="toon-toolbar-divider" aria-hidden="true" />
  <button v-if="mark" type="button" title="标记" aria-label="标记" @click="$emit('mark', source)"><IconPencil :size="16" /></button>
  <button v-if="source && managedDownload" type="button" :disabled="busy" title="下载" aria-label="下载" @click="$emit('download')"><IconDownload :size="16" /></button>
  <a v-else-if="source?.preview" :href="source.preview" :download="source.name"
    title="下载" aria-label="下载"><IconDownload :size="16" /></a>
  <button v-if="source?.preview" type="button" title="全屏" aria-label="全屏" @click="$emit('fullscreen', source)"><IconArrowsMaximize :size="16" /></button>
</template>
