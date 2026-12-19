<script setup>
import { onBeforeUnmount, ref } from 'vue';
import { IconUpload, IconVideo, IconX } from '@tabler/icons-vue';
import { assetUrls } from './asset-reference.mjs';
import { shortAudioError } from '../../src/utils/reference-audio';

const props = defineProps({ kind: String, label: String, projectId: Number, load: Function, canUpload: Boolean });
const emit = defineEmits(['select', 'close', 'upload']);
const keyword = ref('');
const current = ref(1);
const last = ref(1);
const items = ref([]);
const loading = ref(false);
const error = ref('');
let query = '';
let request;
async function loadPage(page) {
  request?.abort();
  const controller = new AbortController();
  request = controller;
  current.value = page;
  loading.value = true;
  error.value = '';
  items.value = [];
  try {
    const result = await props.load(props.kind, page, query, controller.signal);
    if (controller.signal.aborted) return;
    items.value = result.data.flatMap(({ id, resourceType, name, category, durationSeconds }) => {
      const reference = { id, resourceType, kind: props.kind, category };
      const urls = assetUrls(props.projectId, reference);
      const reason = props.kind === 'AUDIO' ? shortAudioError(durationSeconds) : undefined;
      return urls ? [{ reference, name, reason, ...urls }] : [];
    });
    last.value = Math.max(1, Math.ceil(result.total / result.pageSize));
  } catch (failure) {
    if (!controller.signal.aborted) error.value = failure.message || '素材加载失败，请重试。';
  } finally {
    if (!controller.signal.aborted) loading.value = false;
  }
}
onBeforeUnmount(() => request?.abort());
void loadPage(1);
</script>

<template>
  <div class="toon-asset-backdrop" @click.self="emit('close')">
    <section class="toon-asset-picker" role="dialog" aria-modal="true" :aria-label="`从素材库选择${label}`" @keydown.esc.stop="emit('close')" @keydown.stop>
      <header>
        <strong>从素材库选择{{ label }}</strong>
        <button v-if="canUpload" type="button" class="toon-upload-local" :aria-label="`本地上传${label}`" @click="emit('upload')">
          <IconUpload :size="16" />本地上传
        </button>
        <button type="button" aria-label="关闭素材库" @click="emit('close')"><IconX :size="18" /></button>
      </header>
      <form @submit.prevent="query = keyword.trim(); loadPage(1)"><input v-model="keyword" aria-label="搜索素材名称" placeholder="搜索素材名称" /><button type="submit">搜索</button></form>
      <p v-if="loading" role="status">正在加载素材…</p>
      <p v-else-if="error" role="alert">{{ error }} <button type="button" @click="loadPage(current)">重试</button></p>
      <p v-else-if="!items.length">当前项目没有匹配的{{ label }}素材。</p>
      <div v-else class="toon-asset-list">
        <button v-for="item in items" :key="`${item.reference.resourceType}-${item.reference.id}`" type="button" :disabled="!!item.reason" :title="item.reason" @click="emit('select', item)">
          <img v-if="item.thumbnail" :src="item.thumbnail" alt="" loading="lazy" />
          <IconVideo v-else-if="kind === 'VIDEO'" :size="28" /><span>{{ item.name }}</span>
          <small v-if="item.reason">不足 1.5 秒</small>
        </button>
      </div>
      <footer v-if="last > 1"><button type="button" :disabled="loading || current <= 1" @click="loadPage(current - 1)">上一页</button><span>{{ current }} / {{ last }}</span><button type="button" :disabled="loading || current >= last" @click="loadPage(current + 1)">下一页</button></footer>
    </section>
  </div>
</template>
