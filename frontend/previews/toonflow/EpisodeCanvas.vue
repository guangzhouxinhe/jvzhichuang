<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { VueFlow, Handle, Position, Panel, useVueFlow } from '@vue-flow/core';
import { Background } from '@vue-flow/background';
import { MiniMap } from '@vue-flow/minimap';
import { IconArrowGuide, IconArrowLeft, IconBox, IconFocusCentered, IconHandStop, IconMagnet, IconMap, IconMusic, IconPhoto, IconPlus, IconPointer, IconScript, IconSitemap, IconVideo } from '@tabler/icons-vue';
import '@vue-flow/core/dist/style.css';
import '@vue-flow/core/dist/theme-default.css';
import '@vue-flow/minimap/dist/style.css';
import { readLocal, writeLocal } from './demo-state.mjs';
import { arrangeCanvas } from './vendor/canvas/arrangeCanvas';
import CanvasAssetPicker from './CanvasAssetPicker.vue';
import MediaNodePreview from './vendor/canvas/MediaNodePreview.vue';
import { assetUrls, validAssetReference } from './asset-reference.mjs';
import { chainGraph } from './storyboard-chain.mjs';
import ChainVoice from './ChainVoice.vue';
import ChainVideo from './ChainVideo.vue';

const props = defineProps({ episode: { type: Object, required: true }, layout: Object, integrated: Boolean, projectId: Number, loadAssets: Function,
  chain: Boolean, onToggleView: Function, loadVoice: Function, loadVideoVersions: Function, loadVideoTask: Function, loadEpisodeVideo: Function });
const emit = defineEmits(['back', 'director', 'edit', 'layout']);
const viewId = `episode-${props.episode.id}${props.chain ? '-chain' : ''}`;
const mediaKinds = { IMAGE: { label: '图片', icon: IconPhoto }, VIDEO: { label: '视频', icon: IconVideo }, AUDIO: { label: '音频', icon: IconMusic } };
const key = `canvas.${props.episode.id}`;
const saved = props.integrated ? props.layout ?? {} : readLocal(key, {});
const position = (index) => ({ x: (index % 3) * 368, y: Math.floor(index / 3) * 305 });
const validPosition = (point) => Number.isFinite(point?.x) && Number.isFinite(point?.y);
const savedPositions = saved?.positions ?? {};
const groupedLayout = props.chain && Object.keys(savedPositions).some(id => id.startsWith('inputs-'));
const composition = shallowRef(null);
const compositionStatus = ref('');
let compositionRequest;
let pendingCompositionFit = false;
const graph = computed(() => chainGraph(props.episode, composition.value));
const notes = Array.isArray(saved?.notes) ? saved.notes.filter((node) => node?.type === 'note'
  && typeof node.id === 'string' && node.id.startsWith('note-') && validPosition(node.position)
  && typeof node.data?.text === 'string') : [];
const assets = Array.isArray(saved?.assets) ? saved.assets.filter((node) => node?.type === 'asset'
  && typeof node.id === 'string' && node.id.startsWith('asset-') && validPosition(node.position)
  && typeof node.data?.name === 'string' && validAssetReference(node.data.reference)) : [];
const nodes = ref([
  ...(props.chain ? graph.value.nodes.map(restore) : props.episode.shots.map((shot, i) => {
    const id = `shot-${shot.id}`;
    return { id, type: 'shot', position: validPosition(savedPositions[id]) ? { ...savedPositions[id] } : position(i), data: { shotId: shot.id }, deletable: false };
  })),
  ...notes,
  ...assets,
]);
const nodeIds = new Set(nodes.value.map(({ id }) => id));
const edges = ref(Array.isArray(saved?.edges)
  ? saved.edges.filter((edge) => typeof edge?.id === 'string' && nodeIds.has(edge.source) && nodeIds.has(edge.target))
  : props.chain ? [] : props.episode.shots.slice(1).map((shot, i) => ({ id: `line-${shot.id}`, source: `shot-${props.episode.shots[i].id}`, target: `shot-${shot.id}` })));
const displayedEdges = computed({ get: () => props.chain ? [...graph.value.edges, ...edges.value] : edges.value,
  set: (next) => { edges.value = next.filter(edge => !edge.id.startsWith('chain:')); } });
function restore(node) {
  if (groupedLayout && (node.type === 'shot' || node.type === 'chain-video')) return node;
  return { ...node, position: validPosition(savedPositions[node.id]) ? { ...savedPositions[node.id] } : node.position };
}
const flow = useVueFlow({ id: viewId });
const shotById = computed(() => new Map(props.episode.shots.map((item) => [item.id, item])));
const zoom = computed(() => Math.round(flow.viewport.value.zoom * 100));
const selected = ref(null);
const menu = ref(false);
const picking = ref(null);
const addButton = ref(null);
const map = ref(false);
const snap = ref(false);
const showEdges = ref(true);
const hand = ref(false);
const storageError = ref(false);
const arrangeError = ref('');
const arrangeController = shallowRef();
const previousPositions = shallowRef();
onBeforeUnmount(() => { arrangeController.value?.abort(); compositionRequest?.abort(); });
const edit = (id, field, event) => emit('edit', id, field, event.target.value);
let refreshingGraph = false;
watch(graph, ({ nodes: next }, { nodes: previous }) => {
  if (!props.chain) return;
  const current = new Map(nodes.value.map(node => [node.id, node]));
  const defaults = new Map(previous.map(({ id, position }) => [id, position]));
  refreshingGraph = true;
  nodes.value = [...next.map(node => {
    const existing = current.get(node.id), point = defaults.get(node.id);
    if (!existing) return restore(node);
    const moved = existing.position.x !== point?.x || existing.position.y !== point?.y;
    return { ...existing, data: node.data, position: moved ? existing.position : node.position };
  }),
    ...nodes.value.filter(node => node.type === 'note' || node.type === 'asset')];
  refreshingGraph = false;
}, { flush: 'sync' });
async function refreshComposition() {
  compositionRequest?.abort();
  const controller = new AbortController();
  compositionRequest = controller;
  compositionStatus.value = '正在读取分集视频…';
  try {
    const result = await props.loadEpisodeVideo(controller.signal);
    if (!controller.signal.aborted) {
      pendingCompositionFit = Boolean(result && composition.value?.version.id !== result.version.id);
      composition.value = result;
      compositionStatus.value = result ? '' : '本集暂无合成视频';
    }
  } catch { if (!controller.signal.aborted) compositionStatus.value = '分集视频读取失败'; }
}
function fitComposition() {
  if (!pendingCompositionFit) return;
  pendingCompositionFit = false;
  void flow.fitView({ duration: 250, maxZoom: 1 });
}
if (props.chain) void refreshComposition();

function persist() {
  try {
    const storeNodes = (nodeType) => nodes.value.filter((node) => node.type === nodeType)
      .map(({ id, type, position, data }) => ({ id, type, position: { ...position }, data: { ...data } }));
    const document = { positions: Object.fromEntries(nodes.value.map((node) => [node.id, { ...node.position }])),
      notes: storeNodes('note'), assets: storeNodes('asset'), edges: edges.value.map(({ id, source, target }) => ({ id, source, target })) };
    if (props.integrated) emit('layout', document);
    else writeLocal(key, document);
    storageError.value = false;
  } catch { storageError.value = true; }
}
watch([() => nodes.value.length, () => edges.value.map(({ id, source, target }) => `${id}:${source}:${target}`).join(',')], () => {
  if (!refreshingGraph) persist();
}, { flush: 'sync' });
const labels = { CHARACTER: '人物', SCENE: '场景', PROP: '道具', IMAGE: '参考图', VIDEO: '参考视频', AUDIO: '参考音频' };
function inputImage(input) {
  if (input.image) return input.image;
  if (!props.projectId || !Number.isSafeInteger(input.sourceId) || input.sourceId <= 0) return null;
  const collection = input.sourceType === 'IMAGE_MATERIAL' ? 'image-materials' : input.sourceType === 'VIDEO_FRAME' ? 'ai-image-results' : null;
  return collection ? `/api/projects/${props.projectId}/${collection}/${input.sourceId}/thumbnail` : null;
}
function inputPlayback(input) {
  if (!props.projectId || !Number.isSafeInteger(input.sourceId) || input.sourceId <= 0) return null;
  const type = input.sourceType === 'AUDIO_MATERIAL' && input.kind === 'AUDIO' ? 'audio'
    : input.sourceType === 'VIDEO_MATERIAL' && input.kind === 'VIDEO' ? 'video' : null;
  return type ? `/api/projects/${props.projectId}/${type}-materials/${input.sourceId}/playback` : null;
}
function addNode(type, data) {
  const rect = flow.vueFlowRef.value?.getBoundingClientRect();
  const point = rect ? flow.screenToFlowCoordinate({ x: rect.left + rect.width / 2, y: rect.top + rect.height / 2 }) : position(nodes.value.length);
  nodes.value.push({ id: `${type}-${crypto.randomUUID()}`, type, position: point, data });
  menu.value = false;
}
function closePicker() {
  picking.value = null;
  addButton.value?.focus();
}
function selectAsset({ reference, name }) {
  addNode('asset', { reference, name });
  closePicker();
}
async function arrange() {
  if (!nodes.value.length || arrangeController.value) return;
  const controller = new AbortController();
  arrangeController.value = controller;
  arrangeError.value = '';
  try {
    const { snapshot, arrangedNodeIds } = await arrangeCanvas(flow, controller.signal);
    if (arrangedNodeIds.length) {
      previousPositions.value = snapshot;
      persist();
    }
  } catch (error) {
    if (!controller.signal.aborted) arrangeError.value = error instanceof Error ? error.message : '整理画布失败';
  } finally { arrangeController.value = undefined; }
}
function undoArrange() {
  for (const { id, position } of previousPositions.value ?? []) {
    if (flow.findNode(id)) flow.updateNode(id, { position });
  }
  previousPositions.value = undefined;
  persist();
  void flow.fitView({ duration: 250, maxZoom: 1 });
}
</script>

<template>
  <div class="episode-canvas dark">
    <VueFlow :id="viewId" v-model:nodes="nodes" v-model:edges="displayedEdges" :class="{ 'hide-edges': !showEdges }"
      :min-zoom="0.2" :max-zoom="8" :snap-to-grid="snap" :snap-grid="[16, 16]" :pan-on-drag="hand ? true : [1, 2]"
      :selection-on-drag="!hand" :nodes-draggable="!hand" fit-view-on-init :fit-view-options="{ maxZoom: 1 }"
      @nodes-initialized="fitComposition"
      @connect="flow.addEdges" @node-drag-stop="persist" @selection-drag-stop="persist"
      @node-click="selected = $event.node.data.shotId ?? null" @pane-click="selected = null; menu = false">
      <Background :gap="16" pattern-color="#383838" :size="1" />
      <template #node-shot="{ data }">
        <div v-if="shotById.get(data.shotId)" class="toon-shot">
          <Handle type="target" :position="Position.Left" />
          <div class="toon-node-name"><IconScript :size="15" /> 分镜 {{ shotById.get(data.shotId).number ?? episode.shots.findIndex(({ id }) => id === data.shotId) + 1 }}</div>
          <div class="toon-node-body">
            <strong>{{ shotById.get(data.shotId).title }}</strong>
            <small v-if="chain && shotById.get(data.shotId).description" class="toon-shot-description" :title="shotById.get(data.shotId).description">{{ shotById.get(data.shotId).description }}</small>
            <textarea class="nodrag nowheel" aria-label="分镜提示词" :value="shotById.get(data.shotId).prompt" :readonly="integrated" @input="edit(data.shotId, 'prompt', $event)" />
            <p v-if="chain" class="toon-chain-settings">{{ shotById.get(data.shotId).model || '项目视频模型' }} · {{ shotById.get(data.shotId).ratio || '项目画幅' }} · {{ shotById.get(data.shotId).settings.resolution || '项目分辨率' }} · {{ shotById.get(data.shotId).settings.generateAudio ? '生成音频' : '不生成音频' }}</p>
            <footer><span>{{ shotById.get(data.shotId).duration ?? '—' }} 秒</span><button v-if="integrated" type="button" class="nodrag" @click.stop="emit('edit', data.shotId)">编辑分镜</button><button type="button" class="nodrag" @click.stop="emit('director', data.shotId)"><IconBox :size="16" /> 3D导演台</button></footer>
          </div>
          <Handle type="source" :position="Position.Right" />
        </div>
      </template>
      <template #node-chain-asset="{ data }">
        <div class="toon-shot toon-chain-asset">
          <div class="toon-node-name"><component :is="mediaKinds[data.input.kind]?.icon || IconPhoto" :size="15" /> {{ data.input.voiceInput ? '角色音色' : labels[data.input.kind] || '素材' }}</div>
          <div class="toon-node-body toon-media-body nowheel">
            <strong :title="data.input.title">{{ data.input.title }}</strong>
            <MediaNodePreview v-if="inputPlayback(data.input)" :src="inputPlayback(data.input)">
              <video v-if="data.input.kind === 'VIDEO'" :src="inputPlayback(data.input)" :aria-label="data.input.title" controls playsinline preload="none" class="nodrag nopan nowheel" @keydown.stop />
              <audio v-else :src="inputPlayback(data.input)" :aria-label="data.input.title" controls preload="none" class="nodrag nopan nowheel" @keydown.stop />
            </MediaNodePreview>
            <MediaNodePreview v-else-if="!data.input.status && inputImage(data.input)" :src="inputImage(data.input)">
              <img :src="inputImage(data.input)" :alt="data.input.title" loading="lazy" draggable="false" />
            </MediaNodePreview>
            <small v-if="data.input.status" class="toon-chain-warning">{{ data.input.status }}</small>
            <ChainVoice v-if="data.input.voiceInput" :shot="shotById.get(data.shotId)" :input="data.input" :load="loadVoice" />
          </div>
          <Handle type="source" :position="Position.Right" />
        </div>
      </template>
      <template #node-chain-video="{ data }">
        <div class="toon-shot"><Handle type="target" :position="Position.Left" />
          <div class="toon-node-name"><IconVideo :size="15" /> 分镜 {{ shotById.get(data.shotId).number }} · 生成视频</div>
          <ChainVideo :shot="shotById.get(data.shotId)" :versions="loadVideoVersions" :task="loadVideoTask" />
          <Handle type="source" :position="Position.Right" />
        </div>
      </template>
      <template #node-chain-source="{ data }">
        <div class="toon-shot"><Handle type="target" :position="Position.Left" />
          <div class="toon-node-name"><IconVideo :size="15" /> 合成来源 · 顺序 {{ data.item.storyboardOrder }}</div>
          <div class="toon-node-body"><strong>镜头视频{{ data.item.shotResultId ? ` #${data.item.shotResultId}` : '' }}</strong><small>{{ data.item.durationSeconds }} 秒 · 此成片使用的版本</small></div>
          <Handle type="source" :position="Position.Right" />
        </div>
      </template>
      <template #node-chain-episode="{ data }">
        <div v-if="composition" class="toon-shot"><Handle type="target" :position="Position.Left" />
          <div class="toon-node-name"><IconVideo :size="15" /> 第 {{ episode.number }} 集 · 分集视频</div>
          <div class="toon-node-body toon-media-body"><strong>{{ composition.version.versionName }}</strong>
            <video v-if="composition.version.videoUrl" :src="composition.version.videoUrl" :poster="composition.version.coverUrl" class="nodrag nopan nowheel" controls playsinline preload="none" aria-label="分集成片" @keydown.stop />
            <small>{{ composition.items.length }} 个镜头 · {{ composition.version.durationSeconds }} 秒</small>
            <details v-if="data.items.length" class="nodrag nowheel toon-chain-scroll">
              <summary>合成时使用的视频版本</summary>
              <small v-for="item in data.items" :key="item.id">分镜 {{ item.storyboardOrder }} · {{ item.shotResultId ? `视频 #${item.shotResultId}` : '无版本编号' }} · {{ item.durationSeconds }} 秒</small>
            </details>
          </div>
        </div>
      </template>
      <template #node-note="{ data }">
        <div class="toon-shot"><Handle type="target" :position="Position.Left" /><div class="toon-node-name"><IconScript :size="15" /> 文本</div><div class="toon-node-body"><textarea class="nodrag nowheel" v-model="data.text" aria-label="文本节点" placeholder="输入文本…" @input="persist" /></div><Handle type="source" :position="Position.Right" /></div>
      </template>
      <template #node-asset="{ data }">
        <div class="toon-shot">
          <Handle type="target" :position="Position.Left" />
          <div class="toon-node-name"><component :is="mediaKinds[data.reference.kind].icon" :size="15" /> {{ mediaKinds[data.reference.kind].label }}</div>
          <div class="toon-node-body toon-media-body">
            <strong :title="data.name">{{ data.name }}</strong>
            <MediaNodePreview v-if="assetUrls(projectId, data.reference)" :src="assetUrls(projectId, data.reference).preview">
              <img v-if="data.reference.kind === 'IMAGE'" :src="assetUrls(projectId, data.reference).preview" :alt="data.name" loading="lazy" draggable="false" />
              <video v-else-if="data.reference.kind === 'VIDEO'" class="nodrag nopan nowheel" :src="assetUrls(projectId, data.reference).preview" :poster="assetUrls(projectId, data.reference).thumbnail" :aria-label="data.name" controls playsinline preload="none" @keydown.stop />
              <audio v-else class="nodrag nopan nowheel" :src="assetUrls(projectId, data.reference).preview" :aria-label="data.name" controls preload="none" @keydown.stop />
            </MediaNodePreview>
            <small v-else>刷新页面后可预览素材。</small>
          </div>
          <Handle type="source" :position="Position.Right" />
        </div>
      </template>
      <Panel position="top-left" class="toon-pill toon-heading"><button type="button" title="返回分镜" aria-label="返回分镜" @click="emit('back')"><IconArrowLeft :size="19" /></button><span>{{ episode.projectName ?? '破晓之后' }}</span><i /><span>第 {{ episode.number ?? episode.id }} 集</span></Panel>
      <Panel position="top-center" class="toon-pill toon-mode">
        <span><IconSitemap :size="17" /> {{ chain ? '分镜链路' : '画布' }}</span>
        <button v-if="onToggleView" type="button" @click="onToggleView()">{{ chain ? '查看原画布' : '返回分镜链路' }}</button>
        <template v-if="chain"><small v-if="compositionStatus" role="status">{{ compositionStatus }}</small><button type="button" @click="refreshComposition">刷新成片</button></template>
      </Panel>
      <Panel v-if="storageError" position="top-right" role="alert">浏览器存储不足，画布布局暂未保存</Panel>
      <Panel v-else-if="arrangeError" position="top-right" role="alert">{{ arrangeError }}</Panel>
      <Panel position="bottom-left" class="toon-pill toon-tools">
        <button type="button" title="整理画布" aria-label="整理画布" :disabled="!!arrangeController || !nodes.length" @click="arrange"><IconSitemap :size="19" /></button>
        <button v-if="previousPositions" type="button" :disabled="!!arrangeController" @click="undoArrange">撤销整理</button>
        <button type="button" title="小地图" aria-label="小地图" :aria-pressed="map" @click="map = !map"><IconMap :size="19" /></button>
        <button type="button" title="网格吸附" aria-label="网格吸附" :aria-pressed="snap" @click="snap = !snap"><IconMagnet :size="19" /></button>
        <button type="button" title="显示连线" aria-label="显示连线" :aria-pressed="showEdges" @click="showEdges = !showEdges"><IconArrowGuide :size="19" /></button>
        <button type="button" title="适应视图" aria-label="适应视图" @click="flow.fitView({ duration: 250, maxZoom: 1 })"><IconFocusCentered :size="19" /></button>
        <button type="button" title="恢复 100%" @click="flow.zoomTo(1)">{{ zoom }}%</button>
      </Panel>
      <MiniMap v-if="map" class="toon-minimap" position="bottom-left" pannable zoomable node-color="#525252" mask-color="#151515aa" />
      <Panel position="bottom-center" class="toon-pill toon-tools toon-pointer">
        <div v-if="menu" class="toon-menu"><small>添加节点</small><button type="button" @click="addNode('note', { text: '' })"><IconScript :size="17" /> 文本</button><template v-if="loadAssets"><button v-for="(media, kind) in mediaKinds" :key="kind" type="button" @click="picking = kind; menu = false"><component :is="media.icon" :size="17" /> {{ media.label }}</button></template></div>
        <button ref="addButton" type="button" title="添加节点" aria-label="添加节点" :aria-expanded="menu" @click="menu = !menu"><IconPlus :size="19" /></button>
        <button type="button" title="选择" aria-label="选择" :aria-pressed="!hand" @click="hand = false"><IconPointer :size="19" /></button>
        <button type="button" title="平移" aria-label="平移" :aria-pressed="hand" @click="hand = true"><IconHandStop :size="19" /></button>
      </Panel>
      <Panel v-if="selected" position="bottom-right" class="toon-pill toon-heading"><button type="button" @click="emit('back', selected)">在分镜页查看</button></Panel>
    </VueFlow>
    <CanvasAssetPicker v-if="picking" :kind="picking" :label="mediaKinds[picking].label" :project-id="projectId" :load="loadAssets" @select="selectAsset" @close="closePicker" />
  </div>
</template>
