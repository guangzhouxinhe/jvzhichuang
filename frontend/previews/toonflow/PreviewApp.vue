<script setup>
import { computed, defineAsyncComponent, nextTick, ref } from 'vue';
import { IconArrowLeft, IconBolt, IconBook, IconBox, IconLayoutBoard, IconMovie, IconPhoto, IconSettings } from '@tabler/icons-vue';
import EpisodeCanvas from './EpisodeCanvas.vue';
import { initialEpisodes, readLocal, writeLocal } from './demo-state.mjs';

const DirectorPreview = defineAsyncComponent(() => import('./DirectorPreview.vue'));
const episodes = ref(readLocal('episodes', initialEpisodes));
const episodeId = ref(episodes.value[0].id);
const episode = computed(() => episodes.value.find(({ id }) => id === episodeId.value));
const view = ref('storyboard');
const shotId = ref(null);
const shot = computed(() => episode.value.shots.find(({ id }) => id === shotId.value));
const sourceView = ref('storyboard');
const notice = ref('');

function edit(id, field, value) {
  const current = episodes.value.flatMap((item) => item.shots).find((item) => item.id === id);
  if (!current) return;
  current[field] = value;
  try { writeLocal('episodes', episodes.value); }
  catch { notice.value = '浏览器存储不足，本次修改暂未保存。'; }
}
async function backToStoryboard(id) {
  view.value = 'storyboard';
  await nextTick();
  if (id) document.getElementById(`shot-${id}`)?.scrollIntoView({ block: 'start' });
}
function openDirector(id) {
  sourceView.value = view.value;
  shotId.value = id;
  view.value = 'director';
}
function closeDirector() {
  if (sourceView.value === 'canvas') view.value = 'canvas';
  else void backToStoryboard(shotId.value);
}
async function captureReference(id, blob) {
  const data = await new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(reader.result);
    reader.onerror = () => reject(new Error('读取截图失败'));
    reader.readAsDataURL(blob);
  });
  writeLocal(`reference.${id}`, data);
  edit(id, 'hasReference', true);
}
const reference = (item) => item.hasReference ? readLocal(`reference.${item.id}`, null) : null;
</script>

<template>
  <main v-if="view === 'storyboard'" class="workbench">
    <header class="workbench-bar">
      <div><div class="project-name">破晓之后</div><small>9:16　720p　真人风格</small></div>
      <div class="workbench-steps" aria-label="制作步骤"><span><IconBook :size="16" />剧本</span><span><IconSettings :size="16" />设定</span><span class="current"><IconLayoutBoard :size="16" />分镜</span><span><IconMovie :size="16" />视频</span></div>
      <span class="local-tag">本地验收 · 示例项目</span>
    </header>
    <div class="workbench-content">
      <nav class="episodes" aria-label="集数"><span>集数</span><button v-for="item in episodes" :key="item.id" type="button" :aria-pressed="episodeId === item.id" @click="episodeId = item.id">{{ item.id }}</button></nav>
      <section class="boards">
        <header class="boards-title"><h1>分镜表</h1><span>{{ episode.shots.length }} 个镜头</span></header>
        <div class="episode-header">
          <div><span class="episode-no">第 {{ String(episode.id).padStart(2, '0') }} 集</span> {{ episode.title }}</div>
          <div class="episode-actions"><button type="button" class="workspace-button primary" @click="view = 'canvas'"><IconLayoutBoard :size="16" /> 本集画布</button><button type="button" class="workspace-button" disabled title="本地验收不执行生成">重生本集分镜提示词 <span class="points">✦ 0</span></button></div>
        </div>
        <p class="episode-summary">{{ episode.summary }}</p>
        <p v-if="notice" class="episode-summary" role="alert">{{ notice }}</p>
        <article v-for="(item, index) in episode.shots" :id="`shot-${item.id}`" :key="item.id" class="board">
          <header class="board-title"><span class="episode-no">{{ String(index + 1).padStart(2, '0') }}</span> 分镜{{ index + 1 }} <span class="board-meta">{{ item.title }}</span></header>
          <div class="board-columns">
            <div><h2>分镜信息</h2><label>剧本原文<textarea :value="item.script" @input="edit(item.id, 'script', $event.target.value)" /></label></div>
            <div><div class="board-section-bar"><h2>分镜视频生成</h2><button type="button" class="director-button" @click="openDirector(item.id)"><IconBolt :size="14" />3D导演台<small>Beta</small></button></div><label>提示词<textarea :value="item.prompt" @input="edit(item.id, 'prompt', $event.target.value)" /></label></div>
            <div><h2>参考图</h2><div class="board-reference"><img v-if="reference(item)" :src="reference(item)" alt="导演台截图" /><span v-else><IconPhoto :size="25" /> 导演台截图将显示在这里</span></div></div>
          </div>
        </article>
      </section>
    </div>
  </main>
  <EpisodeCanvas v-else-if="view === 'canvas'" :key="episodeId" :episode="episode" @back="backToStoryboard" @edit="edit" @director="openDirector" />
  <DirectorPreview v-else-if="shot" :key="shot.id" :shot="shot" :number="episode.shots.indexOf(shot) + 1" :capture-reference="captureReference" @back="closeDirector" />
</template>
