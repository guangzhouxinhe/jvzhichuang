<script setup>
import { onBeforeUnmount, ref } from 'vue';

const props = defineProps({ shot: Object, versions: Function, task: Function });
const open = ref(false);
const page = ref(null);
const selected = ref(null);
const detail = ref(null);
const error = ref('');
const busy = ref(false);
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
function show(result) {
  selected.value = result;
  detail.value = null;
  void read(signal => props.task(result.taskId, signal), value => { if (value.storyboardId === props.shot.id) detail.value = value; });
}
onBeforeUnmount(() => controller?.abort());
</script>

<template>
  <div class="toon-node-body toon-media-body toon-chain-scroll nodrag nowheel">
    <video v-if="selected?.videoUrl || shot.video?.url" :src="selected?.videoUrl || shot.video?.url" controls playsinline preload="none" aria-label="分镜视频" @keydown.stop />
    <small v-else>暂无分镜生成视频</small>
    <footer><button type="button" @click="open ? (open = false) : list(1)">{{ open ? '收起版本' : '视频版本与实际提交' }}</button></footer>
    <div v-if="open">
      <small v-if="busy">正在读取…</small><small v-else-if="error" role="status">{{ error }}</small>
      <div v-if="page" class="toon-chain-versions">
        <button v-for="result in page.data" :key="result.id" type="button" :aria-pressed="selected?.id === result.id" :disabled="busy" @click="show(result)">视频 #{{ result.id }}{{ result.isSelected ? ' · 当前' : '' }}</button>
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
  </div>
</template>
