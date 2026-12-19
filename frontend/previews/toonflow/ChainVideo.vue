<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { IconVideo } from '@tabler/icons-vue';
import MediaNodeShell from './vendor/canvas/MediaNodeShell.vue';
import MediaNodePreview from './vendor/canvas/MediaNodePreview.vue';
import CanvasMediaToolbar from './vendor/canvas/CanvasMediaToolbar.vue';

const props = defineProps({ shot: Object, bindVideo: Function, versions: Function, task: Function, focused: Boolean, saveMaterial: Function, openVideoFrame: Function, openVideoAudio: Function, downloadVideo: Function });
const emit = defineEmits(['fullscreen', 'error', 'saved', 'downloaded', 'director', 'continue']);
const open = ref(false);
const page = ref(null);
const selected = ref(null);
const detail = ref(null);
const error = ref('');
const mediaSize = ref('');
const busy = ref(false);
const saving = ref(false);
const resultId = computed(() => selected.value?.id ?? props.shot.video?.id);
const source = computed(() => {
  const url = selected.value?.videoUrl ?? props.shot.video?.url;
  const cover = (selected.value ?? props.shot.video)?.coverUrl;
  return url ? { preview: url, thumbnail: cover || props.shot.firstFrame, kind: 'VIDEO', name: `分镜 ${props.shot.number} · 视频 #${resultId.value ?? ''}` } : null;
});
async function download() {
  if (!props.downloadVideo || !resultId.value || saving.value) return;
  saving.value = true;
  try { await props.downloadVideo(resultId.value); emit('downloaded'); }
  catch (reason) { emit('error', reason?.message || '视频下载失败'); }
  finally { saving.value = false; }
}
async function save() {
  if (!props.saveMaterial || !resultId.value || saving.value) return;
  saving.value = true;
  try {
    await props.saveMaterial({ kind: 'VIDEO', id: resultId.value, resourceType: 'AI_VIDEO_RESULT' });
    emit('saved');
  } catch (reason) { emit('error', reason?.message || '视频保存失败'); }
  finally { saving.value = false; }
}
let controller;
async function read(load, update) {
  controller?.abort();
  const pending = new AbortController();
  controller = pending;
  busy.value = true;
  error.value = '';
  try {
    const data = await load(pending.signal);
    if (!pending.signal.aborted) update(data);
  } catch { if (!pending.signal.aborted) error.value = '视频记录读取失败，请重试。'; }
  finally { if (!pending.signal.aborted) busy.value = false; }
}
function list(current) {
  open.value = true;
  void read(signal => props.versions(props.shot.id, current, signal), value => { page.value = value; });
}
function toggleHistory() {
  if (open.value) open.value = false;
  else list(page.value?.current ?? 1);
}
watch(() => props.shot.video?.id, () => { selected.value = null; detail.value = null; if (open.value) list(1); });
watch(() => props.focused, focused => { if (!focused) { open.value = false; selected.value = null; detail.value = null; } });
async function bind() {
  if (!selected.value || saving.value) return;
  saving.value = true;
  try { await props.bindVideo(selected.value.id, props.shot.id); list(1); }
  finally { saving.value = false; }
}
function show(result) {
  selected.value = result;
  detail.value = null;
  void read(signal => props.task(result.taskId, signal), value => { if (value.storyboardId === props.shot.id) detail.value = value; });
}
onBeforeUnmount(() => controller?.abort());
</script>

<template>
  <MediaNodeShell :label="`分镜 ${shot.number} · 生成视频`" :icon="IconVideo" :focused="focused" :detail="source ? mediaSize : ''">
    <template #top>
      <button type="button" @click.stop="$emit('continue')">视频续写</button>
      <button type="button" @click.stop="$emit('director')">3D导演台</button>
      <CanvasMediaToolbar :source="source" :library="Boolean(resultId && saveMaterial)" :history="Boolean(versions)" :busy="saving"
        :managed-download="Boolean(resultId && downloadVideo)" @download="download"
        :extract="Boolean(resultId && openVideoAudio)" :frames="Boolean(resultId && openVideoFrame)"
        @history="toggleHistory" @library="save" @extract="openVideoAudio(resultId, shot.id, `video-${shot.id}`)" @frames="openVideoFrame(resultId, shot.id, `video-${shot.id}`)"
        @fullscreen="$emit('fullscreen', $event)" />
    </template>
    <MediaNodePreview v-if="source" :src="source.preview" @resolution="mediaSize = $event">
      <video :key="resultId" :src="source.preview" :poster="source.thumbnail" class="nodrag nopan nowheel" controls playsinline preload="none" aria-label="分镜视频" @keydown.stop />
    </MediaNodePreview>
    <div v-else class="toon-gen-empty"><IconVideo :size="38" />{{ shot.generating ? '正在生成视频…' : '点击生成视频' }}</div>
    <span v-if="shot.versions != null" class="toon-gen-count">{{ shot.versions }} 版</span>
    <small v-if="shot.generating || shot.failed">{{ shot.generating ? '生成中…' : '生成失败，可重新生成' }}</small>
    <template v-if="open" #bottom>
      <div class="toon-chain-scroll">
      <small v-if="busy">正在读取…</small><small v-else-if="error" role="status">{{ error }}</small>
      <div v-if="page" class="toon-chain-versions">
        <button v-for="result in page.data" :key="result.id" type="button" :aria-pressed="selected?.id === result.id" :disabled="busy" @click="show(result)">视频 #{{ result.id }}{{ result.isSelected ? ' · 当前' : '' }}</button>
        <button v-if="bindVideo && selected && selected.id !== shot.video?.id" type="button" :disabled="saving" @click.stop="bind">设为当前视频</button>
        <small v-if="!page.data.length">暂无历史版本</small>
        <button v-if="page.current > 1" type="button" :disabled="busy" @click="list(page.current - 1)">上一页</button>
        <button v-if="page.current * page.pageSize < page.total" type="button" :disabled="busy" @click="list(page.current + 1)">下一页</button>
      </div>
      <div v-if="detail" class="toon-chain-snapshot">
        <strong>该版本实际提交 · {{ detail.model }}</strong>
        <small>{{ detail.aspectRatio }} · {{ detail.resolution }} · {{ detail.durationSeconds }} 秒 · {{ detail.generateAudio ? '生成音频' : '不生成音频' }}</small>
        <small v-if="!detail.referenceDiagnostics?.kept && !detail.firstFrameUrl">此任务没有可读取的附件记录。</small>
        <div v-for="(item, index) in detail.referenceDiagnostics?.kept" :key="index" class="toon-chain-entry">
          <img v-if="item.reference?.mediaType === 'IMAGE' && item.browserDisplayUrl" :src="item.browserDisplayUrl" alt="" loading="lazy" />
          <small>{{ item.reference?.compiledLabel }} {{ item.reference?.displayName || item.displayName }}{{ item.reference?.mediaType === 'AUDIO' && item.reference?.assetType === 'CHARACTER' ? ' · 角色音色' : '' }}</small>
          <audio v-if="item.reference?.mediaType === 'AUDIO' && item.browserDisplayUrl" :src="item.browserDisplayUrl" controls preload="none" aria-label="已提交的音频" @keydown.stop />
        </div>
        <img v-if="!detail.referenceDiagnostics?.kept && detail.firstFrameUrl" :src="detail.firstFrameUrl" alt="该版本首帧" loading="lazy" />
        <small v-for="(item, index) in detail.referenceDiagnostics?.omitted" :key="index">未提交：{{ item.displayName || '素材' }} · {{ item.reason === 'IMAGE_UNAVAILABLE' ? '参考图不可用' : '受模型素材限制' }}</small>
        <details v-if="detail.compiledPrompt || detail.prompt"><summary>查看提交提示词</summary><small>{{ detail.compiledPrompt || detail.prompt }}</small></details>
      </div>
      </div>
    </template>
    <template #handles><slot name="handles" /></template>
  </MediaNodeShell>
</template>
