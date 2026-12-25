<script setup>
import { computed, defineAsyncComponent, h, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { VueFlow, Handle as FlowHandle, ConnectionMode, Position, Panel, useVueFlow } from '@vue-flow/core';
import { IconUnlink } from '@tabler/icons-vue';
import { Background } from '@vue-flow/background';
import { MiniMap } from '@vue-flow/minimap';
import { IconArrowBackUp, IconArrowForwardUp, IconArrowGuide, IconArrowLeft, IconArrowUp, IconBox, IconFocusCentered, IconHandStop, IconHelpCircle, IconMagnet, IconMap, IconMusic, IconPhoto, IconPlus, IconPointer, IconScript, IconSearch, IconSelect, IconSitemap, IconVideo } from '@tabler/icons-vue';
import { ElInput, ElMessageBox } from 'element-plus';
import '@vue-flow/core/dist/style.css';
import '@vue-flow/core/dist/theme-default.css';
import '@vue-flow/minimap/dist/style.css';
import { readLocal, writeLocal } from './demo-state.mjs';
import { arrangeCanvas } from './vendor/canvas/arrangeCanvas';
import CanvasAssetPicker from './CanvasAssetPicker.vue';
import MediaNodePreview from './vendor/canvas/MediaNodePreview.vue';
import MediaNodeShell from './vendor/canvas/MediaNodeShell.vue';
import CanvasMediaToolbar from './vendor/canvas/CanvasMediaToolbar.vue';
import CanvasReferenceStrip from './vendor/canvas/CanvasReferenceStrip.vue';
import CanvasImageMark from './vendor/canvas/CanvasImageMark.vue';
import { assetUrls, validAssetReference } from './asset-reference.mjs';
import { bindingKey, canvasHandles, chainGraph, inputIdFor } from './storyboard-chain.mjs';
import { defaultEdgeOptions, validateConnection } from './vendor/canvas/connection.mjs';
import ChainVoice from './ChainVoice.vue';
import ChainVideo from './ChainVideo.vue';
import NodeMenu from './vendor/canvas/nodeMenu.vue';
import NodeSearch from './vendor/canvas/nodeSearch.vue';
import { useCanvasHistory } from './vendor/canvas/useCanvasHistory.mjs';
import { readClipboardNodes, writeClipboardNodes } from './vendor/canvas/nodeClipboard.mjs';
import { createSceneDocument } from './vendor/truman/sceneDocument';

const props = defineProps({ episode: { type: Object, required: true }, layout: Object, integrated: Boolean, projectId: Number, loadAssets: Function, cloudUrls: Object,
  chain: Boolean, bindVideo: Function, chooseNode: Function, editVoice: Function, origins: Object, voiceRevision: Number, onToggleView: Function, loadVoice: Function, loadVideoVersions: Function, loadVideoTask: Function, loadEpisodeVideo: Function,
  uploadAssets: Function, changeShotReference: Function, saveMaterial: Function, openVideoFrame: Function, openVideoAudio: Function, addedMedia: Object,
  loadCreationModels: Function, submitCreation: Function, loadCreation: Function, saveCreationImage: Function, downloadCreation: Function, downloadVideo: Function });
const emit = defineEmits(['back', 'director', 'edit', 'layout']);
const viewId = `episode-${props.episode.id}${props.chain ? '-chain' : ''}`;
const mediaKinds = { IMAGE: { label: '图片', icon: IconPhoto }, VIDEO: { label: '视频', icon: IconVideo }, AUDIO: { label: '音频', icon: IconMusic } };
const key = `canvas.${props.episode.id}`;
const saved = props.integrated ? props.layout ?? {} : readLocal(key, {});
const position = (index) => ({ x: (index % 3) * 368, y: Math.floor(index / 3) * 305 });
const validPosition = (point) => Number.isFinite(point?.x) && Number.isFinite(point?.y);
const savedPositions = { ...saved?.positions };
const pinned = new Set(Array.isArray(saved.pinned) ? saved.pinned : []);
const composition = shallowRef(null);
const compositionStatus = ref('');
let compositionRequest;
const voices = shallowRef(new Map());
const captures = ref(Array.isArray(saved.captures) ? saved.captures : []);
const graph = computed(() => chainGraph(props.episode, composition.value, voices.value, { ...props.origins, captures: captures.value }));
const shotById = computed(() => new Map(props.episode.shots.map((item) => [item.id, item])));
const oldIds = props.chain ? graph.value.aliases : new Map();
for (const [id, next] of oldIds) {
  if (pinned.has(id) && !pinned.has(next) && validPosition(savedPositions[id])) {
    pinned.add(next);
    savedPositions[next] = savedPositions[id];
  }
}
const detached = Array.isArray(saved.detached) ? saved.detached.filter(node => node?.type === 'chain-asset'
  && node.id?.startsWith('detached-') && validPosition(node.position) && node.data?.detached && node.data.input?.title
  && !node.data.input.voiceInput) : [];
const notes = Array.isArray(saved?.notes) ? saved.notes.filter((node) => node?.type === 'note'
  && typeof node.id === 'string' && node.id.startsWith('note-') && validPosition(node.position)
  && typeof node.data?.text === 'string') : [];
const freeBoard = props.integrated && !props.projectId;
const localAssets = !props.integrated;
const validMedia = data => freeBoard ? data?.reference?.resourceType === 'FREE_CANVAS' && Number.isSafeInteger(data.reference.id)
  : validAssetReference(data?.reference) || localMedia(data);
const assets = Array.isArray(saved?.assets) ? saved.assets.filter((node) => node?.type === 'asset'
  && typeof node.id === 'string' && node.id.startsWith('asset-') && validPosition(node.position)
  && typeof node.data?.name === 'string' && validMedia(node.data)) : [];
const draftTitles = { 'generate-audio': '音频生成', 'generate-image': '图片生成', 'generate-video': '视频生成', scene: '白模预演TrumanMap' };
const drafts = Array.isArray(saved?.drafts) ? saved.drafts.filter(node => node?.type === 'draft' &&
  typeof node.id === 'string' && validPosition(node.position) && Object.hasOwn(draftTitles, node.data?.kind)) : [];
function localMedia(data) {
  return Boolean(localAssets && typeof data?.url === 'string' && /^data:(image|video|audio)\/[\w.+-]+;base64,/.test(data.url) &&
    Object.hasOwn(mediaKinds, data.kind));
}
const isManual = node => ['note', 'asset', 'draft'].includes(node?.type);
const isExtra = node => isManual(node) || node.data.detached;
const extras = [...notes, ...assets, ...drafts, ...detached];
// Leave the user's free-form work in place when converting a legacy layout.
const gridLeft = saved.pinned && Number.isFinite(saved.gridLeft) ? saved.gridLeft
  : extras.reduce((left, node) => Math.max(left, node.position.x + 420), 0);
const grid = computed(() => graph.value.nodes.map(node => ({
  ...node, position: { x: node.position.x + gridLeft, y: node.position.y },
})));
const nodes = ref([
  ...(props.chain ? placeChain(grid.value, extras) : props.episode.shots.map((shot, i) => {
    const id = `shot-${shot.id}`;
    return { id, type: 'shot', position: validPosition(savedPositions[id]) ? { ...savedPositions[id] } : position(i), data: { shotId: shot.id }, deletable: false };
  })),
  ...extras,
]);
const nodeIds = new Set(nodes.value.map(({ id }) => id));
const edges = ref(Array.isArray(saved?.edges)
  ? saved.edges.map(edge => ({ ...edge, source: oldIds.get(edge?.source) ?? edge?.source, target: oldIds.get(edge?.target) ?? edge?.target }))
    .filter(edge => typeof edge.id === 'string' && (nodeIds.has(edge.source) || (props.chain && edge.source?.startsWith('voice-'))) && nodeIds.has(edge.target))
  : props.chain ? [] : props.episode.shots.slice(1).map((shot, i) => ({ id: `line-${shot.id}`, source: `shot-${props.episode.shots[i].id}`, target: `shot-${shot.id}` })));
const referenceLinks = ref(saved?.referenceLinks && typeof saved.referenceLinks === 'object' && !Array.isArray(saved.referenceLinks)
  ? { ...saved.referenceLinks } : {});
for (const [id, link] of Object.entries(referenceLinks.value)) {
  if (oldIds.has(link?.id)) referenceLinks.value[id] = { ...link, id: oldIds.get(link.id) };
}
const assetKey = reference => reference.binding ? bindingKey(reference.binding)
  : `${reference.kind}:${reference.resourceType ?? reference.sourceType}:${reference.id ?? reference.sourceId}`;
const activeLinks = computed(() => {
  const sources = new Map(nodes.value.map(node => [node.id, node]));
  const links = new Map();
  for (const [usageId, stored] of Object.entries(referenceLinks.value)) {
    const source = sources.get(stored?.id);
    if (!source || !graph.value.uses.has(usageId) || graph.value.aliases.get(usageId) === source.id) continue;
    const reference = shotReference(source);
    if (reference && assetKey(reference) === stored.key) links.set(usageId, source.id);
  }
  return links;
});
watch(activeLinks, links => {
  for (const node of nodes.value) {
    if (node.data.uses) node.hidden = node.data.uses.length > 0 && node.data.uses.every(use => links.has(use.usageId))
      && !edges.value.some(edge => edge.source === node.id);
  }
}, { immediate: true, flush: 'post' });
const disconnected = ref(new Set(Array.isArray(saved.disconnected) ? saved.disconnected.map(id => id.replace(/:shot-(\d+)$/, ':video-$1')) : []));
for (const { usageId, shotId, input } of graph.value.uses.values()) {
  const binding = input.bindingId || input.parentBindingId;
  if (binding && disconnected.value.delete(`chain:input-${shotId}-binding-${binding}${input.voiceInput ? '-voice' : ''}:video-${shotId}`)) {
    disconnected.value.add(`chain:${usageId}:video-${shotId}`);
  }
}
const chainEdges = computed(() => graph.value.edges.map(edge => {
  const source = activeLinks.value.get(edge.data.usageId);
  if (edge.data.relation === 'derived') {
    const child = graph.value.nodes.find(node => node.id === edge.target);
    const target = child?.data.uses?.map(use => activeLinks.value.get(use.usageId)).find(Boolean);
    if (target && child.data.uses.every(use => activeLinks.value.has(use.usageId))) return { ...edge, target };
  }
  return source ? { ...edge, source } : edge;
}).concat([...activeLinks.value].flatMap(([usageId, source]) => {
  const use = graph.value.uses.get(usageId);
  if (use?.input.kind !== 'AUDIO' || use.input.voiceInput) return [];
  const target = 'video-' + use.shotId;
  return [{ id: 'chain:' + usageId + ':' + target, source, target, targetHandle: 'references', data: { relation: 'reference', usageId }, deletable: false }];
})));
const displayedEdges = computed(() => {
  if (!props.chain) return edges.value;
  const ids = new Set(nodes.value.map(node => node.id));
  return [...chainEdges.value.filter(edge => !disconnected.value.has(edge.id)), ...edges.value.filter(edge => ids.has(edge.source))];
});
// Vue Flow also validates setEdges with a global validator. Only validate user drags.
const Handle = attrs => h(FlowHandle, {
  id: attrs.type === 'source' ? 'out' : 'in', ...attrs, isValidConnection: validConnection,
});
function placeChain(layout, manual, previous, current = [], reset = false) {
  const before = new Map(previous?.map(node => [node.id, node.position]));
  const existing = new Map(current.map(node => [node.id, node]));
  const fixed = new Map();
  for (const node of layout) {
    const old = existing.get(node.id);
    const origin = before.get(node.id);
    const moved = old && origin && (old.position.x !== origin.x || old.position.y !== origin.y);
    const point = old ? (moved ? old.position : null) : pinned.has(node.id) && savedPositions[node.id];
    if (!reset && validPosition(point)) fixed.set(node.id, { ...node, position: { ...point } });
  }
  const obstacles = [...manual, ...fixed.values()];
  const placed = [];

  for (const node of layout) {
    const locked = fixed.get(node.id);
    const position = { ...(locked?.position ?? node.position) };
    if (!locked) clearSlot(position, obstacles, nodeHeight(node));
    const next = { ...existing.get(node.id), ...node, position };
    if (!locked && position.x !== node.position.x) obstacles.push(next);
    placed.push(next);
  }
  return placed;
}
function nodeHeight(node) {
  if (node.type === 'chain-tail' || node.data?.frame) return 200;
  if (node.type !== 'chain-asset') return 320;
  return node.data.input.characterId ? 390 : node.data.input.assetId ? 300 : 190;
}
function clearSlot(point, obstacles, height) {
  while (obstacles.some(other => Math.abs(point.x - other.position.x) < 330
    && point.y < other.position.y + nodeHeight(other)
    && point.y + height > other.position.y)) point.x += 360;
}
const flow = useVueFlow({ id: viewId });
const zoom = computed(() => Math.round(flow.viewport.value.zoom * 100));
const selected = ref(null);
function selectNode(node) {
  edgeDisconnect.value = undefined;
  nodeMenu.value?.close();
  openMode.value = false;
  selected.value = node?.data.shotId ?? null;
  if (node && creationMode(node.data)) ensureCreationModels();
  if (!props.chain || mouseMode.value === 'hand') return;
  if (node?.type === 'chain-video') props.chooseNode?.(node.id, node.data.shotId);
  else if (node?.type === 'chain-asset' && node.data.input.assetId)
    props.chooseNode?.(node.id, undefined, { assetId: node.data.input.assetId, assetType: node.data.input.kind, variantId: node.data.input.variantId });
  else props.chooseNode?.();
}
const nodeMenu = ref(null);
const search = ref(null);
const picking = ref(null);
const addButton = ref(null);
const fileInput = ref(null);
const uploading = ref(false);
const failedFiles = shallowRef([]);
const uploadStatus = ref('');
const fileTypes = { IMAGE: 'image/jpeg,image/png,image/webp', VIDEO: 'video/mp4,video/quicktime,video/webm', AUDIO: 'audio/mpeg,audio/wav,.mp3,.wav' };
const referenceBusy = ref(false);
const operationError = ref('');
const creationModels = shallowRef([]);
const creationModelStatus = ref('');
const pendingCreations = ref({});
const creationRecords = shallowRef({});
const creationHistory = ref(null);
const selectedOutputs = ref({});
const resultSaving = ref(false);
let modelsRequest;
let creationTimer;
let refreshingCreations = false;
let alive = true;
const creationMode = data => data.kind === 'generate-image' ? 'IMAGE' : data.kind === 'generate-video' ? 'VIDEO' : null;
const modelsFor = data => creationModels.value.filter(model => model.serviceType === creationMode(data) && model.configStatus !== 'invalid');
const modelFor = data => modelsFor(data).find(model => model.id === Number(data.model)) ?? modelsFor(data).find(model => model.isDefault) ?? modelsFor(data)[0];
const countOptions = model => model?.imageOptions || model?.providerCode?.toLowerCase() === 'openai' ? [1] : [1, 2, 4];
const imageQuality = { auto: '自动画质', low: '低', medium: '中', high: '高', xhigh: '超高', max: '最高' };
const imageSizes = model => model.providerCode === 'ANTV_IMAGE_4K' ? ['4K'] : ['STANDARD', '2K', '4K'];
function imageParams(model, data) {
  if (!freeBoard || !model.imageOptions) return {};
  const sizes = imageSizes(model);
  return { resolution: sizes.includes(data.imageSize) ? data.imageSize : sizes[0],
    quality: data.imageQuality ?? (Object.hasOwn(imageQuality, model.quality) ? model.quality : 'auto') };
}
function updateModel(data, id) {
  data.model = id;
  delete data.imageQuality;
  delete data.imageSize;
  const model = modelFor(data);
  data.quality = model?.resolutions[0] ?? '';
  data.seconds = model?.duration?.min;
  data.count = 1;
  changed();
}
function ensureCreationModels() {
  if (!props.loadCreationModels || modelsRequest || creationModels.value.length) return;
  creationModelStatus.value = '正在读取模型…';
  modelsRequest = props.loadCreationModels().then(models => {
    creationModels.value = models;
    creationModelStatus.value = models.length ? '' : '暂无可用生成模型';
  }).catch(error => { creationModelStatus.value = error.message || '模型读取失败'; })
    .finally(() => { modelsRequest = undefined; });
}
function generationReferences(id) {
  return edges.value.filter(edge => edge.target === id).map(edge => {
    const node = flow.findNode(edge.source);
    const item = { id: edge.id, name: node ? describe(node).label : '输入已失效' };
    if (node?.type === 'note') return { ...item, kind: 'STRING', text: node.data.text };
    const output = creationOutput(node);
    if (output) return { ...item, ...output, file: `/api/free-creations/${output.run}/outputs/${output.outputId}/download-file` };
    const input = node?.data.input;
    const ref = node && shotReference(node);
    const reference = ref?.sourceType === 'VIDEO_FRAME' ? { kind: 'IMAGE', resourceType: 'AI_IMAGE_RESULT', id: ref.sourceId } : ref;
    const urls = assetUrls(props.projectId, reference) ?? media(node);
    const preview = urls?.preview || (input && (inputPlayback(input) || inputImage(input)));
    const kind = reference?.kind ?? (node && canvasHandles(node).find(port => port.type === 'source')?.dataType);
    const file = input?.original || (kind !== 'IMAGE' || localMedia(node?.data) ? preview : undefined);
    return { ...item, kind, reference, preview, thumbnail: urls?.thumbnail || (kind === 'IMAGE' ? preview : ''), file };
  });
}
function generationPrompt(id, data) {
  return [...generationReferences(id).filter(item => item.kind === 'STRING').map(item => item.text), data.prompt]
    .map(text => text?.trim()).filter(Boolean).join('\n');
}
function reorderReference(id, from, to) {
  const refs = generationReferences(id);
  if (from === to || !refs[from] || !refs[to]) return;
  const next = [...edges.value];
  const fromIndex = next.findIndex(edge => edge.id === refs[from].id);
  const toIndex = next.findIndex(edge => edge.id === refs[to].id);
  next.splice(toIndex, 0, ...next.splice(fromIndex, 1));
  edges.value = next;
  changed();
}
function sortReferences(id, sortedIds) {
  const keys = new Set(sortedIds);
  const existing = new Map(edges.value.filter(edge => edge.target === id && keys.has(edge.id)).map(edge => [edge.id, edge]));
  if (keys.size !== sortedIds.length || keys.size !== existing.size) return;
  let index = 0;
  edges.value = edges.value.map(edge => existing.has(edge.id) ? existing.get(sortedIds[index++]) : edge);
  changed();
}
function removeReference(item) {
  edges.value = edges.value.filter(edge => edge.id !== item.id);
  changed();
}
function insertReference(id, data, item) {
  const input = document.getElementById(`toon-prompt-${id}`);
  const value = data.prompt ?? '';
  const start = input?.selectionStart ?? value.length;
  const end = input?.selectionEnd ?? start;
  const mention = `@${item.name || '参考图'} `;
  if (value.length - (end - start) + mention.length > 2000) return;
  data.prompt = value.slice(0, start) + mention + value.slice(end);
  changed();
  void nextTick(() => { input?.focus(); input?.setSelectionRange(start + mention.length, start + mention.length); });
}
function creationOutput(node) {
  if (node?.type !== 'draft' || !creationMode(node.data)) return null;
  const wanted = freeBoard ? node.data.selectedOutputId : selectedOutputs.value[node.id];
  const results = (node.data.runs ?? []).flatMap(run => (creationRecords.value[run]?.outputs ?? [])
    .map(output => ({ run, output }))).filter(({ output }) => output.previewUrl || output.thumbnailUrl);
  const result = results.find(({ output }) => output.id === wanted) ?? results[0];
  if (!result) return null;
  const { run, output } = result;
  return { run, outputId: output.id, kind: creationMode(node.data), name: node.data.name || draftTitles[node.data.kind],
    preview: output.previewUrl || output.thumbnailUrl, thumbnail: output.thumbnailUrl };
}
function shownOutput(id, data) { return creationOutput({ id, type: 'draft', data }); }
function chooseOutput(id, data, outputId) {
  if (!freeBoard) { selectedOutputs.value[id] = outputId; return; }
  data.selectedOutputId = outputId;
  changed();
}
async function downloadOutput(result) {
  if (!result || !props.downloadCreation || resultSaving.value) return;
  resultSaving.value = true;
  try { await props.downloadCreation(result.run, result.outputId); showMessage('已添加到下载中心'); }
  catch (error) { operationError.value = error?.message || '下载任务创建失败'; }
  finally { resultSaving.value = false; }
}
function toggleCreationHistory(id) { creationHistory.value = creationHistory.value === id ? null : id; }
function creationStatus(id) {
  return ({ QUEUED: '排队中', RUNNING: '生成中', SUCCEEDED: '已完成', FAILED: '失败', CANCELED: '已取消' })[creationRecords.value[id]?.status] || '读取中';
}
function canUseCreationReference(reference) {
  if (freeBoard) return reference?.resourceType === 'FREE_CANVAS';
  return Boolean(props.projectId && reference?.kind === 'IMAGE' && reference.resourceType === 'AI_IMAGE_RESULT');
}
function rememberRun(id, record) {
  creationRecords.value = { ...creationRecords.value, [id]: record };
}
function refreshCreations() {
  if (!props.loadCreation || refreshingCreations || !alive) return;
  const ids = [...new Set(nodes.value.flatMap(node => node.type === 'draft' ? node.data.runs ?? [] : []))];
  const pending = ids.filter(id => !creationRecords.value[id] || ['QUEUED', 'RUNNING'].includes(creationRecords.value[id].status));
  if (!pending.length) return;
  refreshingCreations = true;
  void Promise.allSettled(pending.map(async id => {
    const record = await props.loadCreation(id);
    if (alive) rememberRun(id, record);
  })).finally(() => { refreshingCreations = false; });
}
async function generate(id, data) {
  const mediaType = creationMode(data), model = modelFor(data);
  if (!mediaType || !model || !props.submitCreation || pendingCreations.value[id]) return;
  const inputs = generationReferences(id).filter(item => item.kind !== 'STRING');
  const missing = inputs.find(item => !canUseCreationReference(item.reference) && !item.file);
  if (missing) {
    operationError.value = `「${missing.name}」暂无可用原文件，请更换输入或断开连线。`;
    return;
  }
  operationError.value = '';
  pendingCreations.value[id] = true;
  try {
    if (freeBoard) persist();
    const record = await props.submitCreation({
      ...(freeBoard ? { canvas: { id: props.episode.canvasId, nodeId: id } } : {}),
      requestId: crypto.randomUUID(), mediaType, modelId: model.id, prompt: generationPrompt(id, data),
      parameters: {
        aspectRatio: data.ratio,
        ...(mediaType === 'VIDEO' ? {
          ...(model.resolutions.length ? { resolution: model.resolutions.includes(data.quality) ? data.quality : model.resolutions[0] } : {}),
          ...(model.duration ? { durationSeconds: data.seconds ?? model.duration.min } : {}),
        } : { count: countOptions(model).includes(data.count) ? data.count : 1, ...imageParams(model, data) }),
      },
      references: inputs.map(item => freeBoard
        ? { kind: item.kind, ...(item.outputId ? { referenceId: item.outputId } : { canvasAssetId: item.reference?.id }) }
        : canUseCreationReference(item.reference)
        ? { kind: 'IMAGE', projectImage: { projectId: props.projectId, resultId: item.reference.id } }
        : { kind: item.kind, file: item.file, name: item.name }),
    });
    if (!alive) return;
    rememberRun(record.id, record);
    delete selectedOutputs.value[id];
    if (freeBoard) delete data.selectedOutputId;
    data.runs = [record.id, ...(data.runs ?? []).filter(run => run !== record.id)].slice(0, 20);
    persist();
  } catch (error) { operationError.value = error.message || '提交生成失败'; }
  finally { delete pendingCreations.value[id]; }
}
const openMode = ref(false);
const showHelp = ref(false);
const mediaPreview = shallowRef(null);
const mediaSizes = ref({});
const marking = shallowRef(null);
const canMark = computed(() => Boolean(props.uploadAssets || localAssets));
const clipboardReadable = Boolean(navigator.clipboard?.readText);
const SceneStudio = defineAsyncComponent(() => import('./vendor/truman/sceneStudio.vue'));
const sceneNodeId = ref(null);
const sceneNode = computed(() => nodes.value.find(node => node.id === sceneNodeId.value));
const scene = shallowRef();
function openScene(id) {
  const node = nodes.value.find(item => item.id === id);
  scene.value = node?.data.document ?? createSceneDocument();
  sceneNodeId.value = id;
}
function saveScene(close = false) {
  if (!sceneNode.value) return;
  sceneNode.value.data.document = scene.value;
  changed();
  if (close) sceneNodeId.value = null;
}
const prepareSceneAsset = async asset => asset;
const loadSceneModel = async () => { throw new Error('当前仅支持内置 3D 素材'); };
let targetNodeIds = [];
let targetEdgeId;
let menuPosition;
let replaceAssetId;
const map = ref(false);
const snap = ref(false);
const showEdges = ref(true);
const mouseMode = ref('click');
const storageError = ref(false);
const arrangeError = ref('');
const arrangeController = shallowRef();
onBeforeUnmount(() => { alive = false; clearInterval(creationTimer); arrangeController.value?.abort(); compositionRequest?.abort(); });
const edit = (id, field, event) => emit('edit', id, field, event.target.value);
let refreshingGraph = false;
watch([grid, graph], ([layout, next], [before, previous]) => {
  if (!props.chain) return;
  const extra = nodes.value.filter(isExtra);
  refreshingGraph = true;
  nodes.value = [...placeChain(layout, extra, before, nodes.value), ...extra];
  const liveIds = new Set(nodes.value.map(node => node.id));
  const replacements = new Map();
  for (const [use, id] of previous.aliases) {
    if (!liveIds.has(id) && next.aliases.has(use)) replacements.set(id, next.aliases.get(use));
  }
  edges.value = edges.value.map(edge => replacements.has(edge.source) ? { ...edge, source: replacements.get(edge.source) } : edge)
    .filter(edge => (liveIds.has(edge.source) || edge.source.startsWith('voice-')) && liveIds.has(edge.target));
  refreshingGraph = false;
  history.commit();
}, { flush: 'sync' });
async function refreshComposition() {
  compositionRequest?.abort();
  const controller = new AbortController();
  compositionRequest = controller;
  compositionStatus.value = '正在读取分集视频…';
  try {
    const result = await props.loadEpisodeVideo(controller.signal);
    if (!controller.signal.aborted) {
      composition.value = result;
      compositionStatus.value = result ? '' : '本集暂无合成视频';
    }
  } catch { if (!controller.signal.aborted) compositionStatus.value = '分集视频读取失败'; }
}
function snapshot() {
  const storeNodes = (nodeType) => nodes.value.filter(node => node.type === nodeType)
    .map(({ id, type, position, data }) => ({ id, type, position: { ...position }, data: { ...data } }));
  const positions = Object.fromEntries(nodes.value.map(node => [node.id, { ...node.position }]));
  const moved = props.chain ? grid.value.filter(({ id, position }) => positions[id]
    && (position.x !== positions[id].x || position.y !== positions[id].y)).map(node => node.id) : [];
  return { positions,
    ...(freeBoard ? { viewport: { ...flow.viewport.value } } : {}),
    notes: storeNodes('note'), assets: storeNodes('asset'), drafts: storeNodes('draft'),
    edges: edges.value.map(({ id, source, target, sourceHandle, targetHandle }) => ({ id, source, target, sourceHandle, targetHandle })),
    ...(props.chain ? { gridLeft, captures: [...captures.value], pinned: moved, referenceLinks: { ...referenceLinks.value }, disconnected: [...disconnected.value],
      legacyPositions: saved.legacyPositions ?? (!saved.pinned ? savedPositions : undefined),
      detached: storeNodes('chain-asset').filter(node => node.data.detached) } : {}) };
}
function persist() {
  if (refreshingGraph) return;
  try {
    const document = snapshot();
    if (props.integrated) emit('layout', document);
    else writeLocal(key, document);
    storageError.value = false;
  } catch { storageError.value = true; }
}
const history = useCanvasHistory(() => {
  const state = snapshot();
  delete state.legacyPositions;
  // Restore groups nodes by type. Key order alone must not invalidate redo.
  state.positions = Object.fromEntries(Object.keys(state.positions).sort().map(id => [id, state.positions[id]]));
  delete state.referenceLinks;
  for (const draft of state.drafts) delete draft.data.runs;
  return state;
}, (state) => {
  if (props.chain) captures.value = state.captures ?? [];
  const retained = nodes.value.filter(node => !isManual(node) && !node.data.detached)
    .map(node => ({ ...node, position: state.positions[node.id] ?? node.position }));
  refreshingGraph = true;
  const restored = state.drafts.map(node => ({ ...node, data: { ...node.data, runs: nodeRuns.get(node.id) } }));
  nodes.value = [...retained, ...state.notes, ...state.assets, ...restored, ...(state.detached ?? [])];
  disconnected.value = new Set(state.disconnected);
  const ids = new Set(nodes.value.map(node => node.id));
  edges.value = state.edges.filter(edge => ids.has(edge.source) && ids.has(edge.target));
  refreshingGraph = false;
  persist();
});
const nodeRuns = new Map(drafts.map(node => [node.id, node.data.runs]));
watch(() => nodes.value.flatMap(node => node.type === 'draft' && node.data.runs?.length ? [[node.id, node.data.runs]] : []), entries => {
  for (const [id, runs] of entries) nodeRuns.set(id, runs);
}, { flush: 'sync' });
const { canUndo, canRedo } = history;
history.commit();
if (props.chain && props.loadVoice) {
  // A character can have a different inherited/overridden recording in each shot.
  watch([() => props.episode, () => props.voiceRevision], async ([, revision], prior, onCleanup) => {
    if (revision !== prior?.[1]) voices.value = new Map();
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    const pending = [...graph.value.uses.values()].filter(({ usageId, input }) =>
      input.voiceInput && !input.voice && !voices.value.has(usageId));
    if (!pending.length) return;
    const resolved = new Map(voices.value);
    async function loadNext() {
      while (pending.length && !controller.signal.aborted) {
        const { usageId, shotId, input } = pending.pop();
        try {
          resolved.set(usageId, await props.loadVoice(shotId, input.characterId, input.variantId ?? undefined,
            input.bound, controller.signal));
        } catch { resolved.set(usageId, null); }
      }
    }
    await Promise.all(Array.from({ length: Math.min(6, pending.length) }, loadNext));
    if (!controller.signal.aborted) voices.value = resolved;
  }, { immediate: true });
}
if (props.chain && props.loadEpisodeVideo) void refreshComposition();
if (props.loadCreation) {
  refreshCreations();
  creationTimer = setInterval(refreshCreations, 5000);
}
watch([() => nodes.value.length, () => edges.value.map(({ id, source, target }) => `${id}:${source}:${target}`).join(',')], () => {
  if (!refreshingGraph) {
    persist();
    void nextTick(history.commit);
  }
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
  if (input.sourceType === 'PROJECT_AUDIO_ASSET' && input.kind === 'AUDIO') return `/api/projects/${props.projectId}/audio-assets/${input.sourceId}/playback`;
  const type = input.sourceType === 'AUDIO_MATERIAL' && input.kind === 'AUDIO' ? 'audio'
    : input.sourceType === 'VIDEO_MATERIAL' && input.kind === 'VIDEO' ? 'video' : null;
  return type ? `/api/projects/${props.projectId}/${type}-materials/${input.sourceId}/playback` : null;
}
function freePosition(point, occupied, height = 300) {
  const boxes = occupied.filter(node => !node.hidden).map(node => ({
    ...node.position, w: node.dimensions?.width || 300, h: node.dimensions?.height || (node.type === 'chain-asset' ? 160 : 300),
  }));
  for (let distance = 0; ; distance++) {
    for (const [dx, dy] of [[0, 1], [0, -1], [-1, 0], [1, 0]]) {
      const x = point.x + dx * distance * 370, y = point.y + dy * distance * height;
      if (!boxes.some(b => x < b.x + b.w + 16 && x + 316 > b.x && y < b.y + b.h + 12 && y + height > b.y)) return { x, y };
    }
  }
}
function addNode(type, data, at = menuPosition) {
  const rect = flow.vueFlowRef.value?.getBoundingClientRect();
  const point = at ?? (rect ? flow.screenToFlowCoordinate({ x: rect.left + rect.width / 2, y: rect.top + rect.height / 2 }) : position(nodes.value.length));
  const desired = at ?? { x: point.x - 150, y: point.y - 120 };
  const node = { id: `${type}-${crypto.randomUUID()}`, type, position: at && !props.chain ? at : freePosition(desired, nodes.value), data };
  nodes.value.push(node);
  return node;
}
function addMediaBeside({ reference, name, from }) {
  if (!(freeBoard ? validMedia({ reference }) : validAssetReference(reference)) || typeof name !== 'string') return;
  const nearby = from ? flow.findNode(from) : undefined;
  const offset = nodes.value.filter(node => node.data?.origin === from && from).length;
  return addNode('asset', { reference, name, ...(from ? { origin: from } : {}) },
    nearby ? { x: nearby.position.x + (nearby.dimensions.width || 300) + 60, y: nearby.position.y + offset * 240 } : null);
}
function openMark(from, source) {
  if (canMark.value && source?.preview) marking.value = { ...source, from };
}
async function saveMark(file) {
  const { from } = marking.value;
  if (localAssets && file.size > 2 * 1024 * 1024) throw new Error('标记图片超过本地画布的 2 MB 限制。');
  const name = file.name.replace(/\.png$/, '');
  const saved = props.uploadAssets ? await props.uploadAssets(file, 'IMAGE')
    : { kind: 'IMAGE', url: await new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(reader.result);
      reader.onerror = reject;
      reader.readAsDataURL(file);
    }), name };
  if (!alive) return;
  history.begin();
  try {
    const source = flow.findNode(from);
    const target = saved.reference ? addMediaBeside({ ...saved, name, from })
      : addNode('asset', { ...saved, origin: from }, source && {
        x: source.position.x + (source.dimensions.width || 300) + 60, y: source.position.y,
      });
    if (source && target) edges.value.push({ id: `edge-${crypto.randomUUID()}`, source: from, target: target.id });
    await nextTick();
    changed();
  } finally { history.end(); }
}
watch(() => props.addedMedia, item => { if (freeBoard && validMedia(item)) selectAsset(item);
else if (props.chain && item?.frameId && item.from?.startsWith('video-')) {
  captures.value = [...new Set([...captures.value, item.frameId])];
  changed();
} else if (item) addMediaBeside(item); });
function closePicker() {
  picking.value = null;
  replaceAssetId = undefined;
  addButton.value?.focus();
}
function selectAsset({ reference, name }) {
  const existing = nodes.value.find(node => node.id === replaceAssetId && node.type === 'asset');
  if (existing) {
    existing.data = { reference, name };
    changed();
  } else addNode('asset', { reference, name });
  closePicker();
}
function changed() { persist(); history.commit(); }
async function arrange() {
  if (!nodes.value.length || arrangeController.value) return;
  const controller = new AbortController();
  arrangeController.value = controller;
  arrangeError.value = '';
  try {
    history.begin();
    if (props.chain) {
      const extra = nodes.value.filter(isExtra);
      nodes.value = [...placeChain(grid.value, extra, null, nodes.value, true), ...extra];
      persist();
      await nextTick();
      await flow.fitView({ duration: 0, maxZoom: 1 });
      return;
    }
    const { arrangedNodeIds } = await arrangeCanvas(flow, controller.signal,
      () => flow.getNodes.value.filter(node => !node.hidden), () => displayedEdges.value);
    if (arrangedNodeIds.length) {
      for (const node of nodes.value) {
        const placed = flow.findNode(node.id);
        if (placed && !placed.hidden) node.position = { ...placed.position };
      }
      persist();
    }
  } catch (error) {
    if (!controller.signal.aborted) arrangeError.value = error instanceof Error ? error.message : '整理画布失败';
  } finally { history.end(); arrangeController.value = undefined; }
}
function describe(node) {
  const shot = shotById.value.get(node.data?.shotId);
  const kind = node.type === 'draft' ? draftTitles[node.data.kind]
    : node.type === 'asset' ? mediaKinds[node.data.reference?.kind ?? node.data.kind]?.label
    : node.type === 'note' ? '文本' : node.type === 'shot' ? '分镜' : node.type === 'chain-video' ? '分镜视频'
    : node.type === 'chain-episode' ? '分集视频' : node.type === 'chain-source' ? '合成来源' : labels[node.data.input?.kind] ?? '素材';
  return { kind, label: node.data.name || (node.data.input?.title
    ? `${node.data.input.title}${node.data.numbers ? ` · 分镜 ${node.data.numbers}` : ''}`
    : (shot ? `分镜 ${shot.number ?? props.episode.shots.indexOf(shot) + 1} · ${shot.title ?? ''}` : kind)),
  detail: shot?.description ?? node.data.text ?? '' };
}
const clipboard = shallowRef();
const clipboardScope = `${props.integrated ? props.projectId : 'preview'}:${props.episode.id}`;
function copyNodes(items) {
  const selectedIds = new Set(items.map(node => node.id));
  const data = items.filter(isManual).map(({ id, type, position, data }) => {
    const copy = { ...data };
    if (type === 'draft') {
      delete copy.runs;
      delete copy.selectedOutputId;
    }
    return { id, type, position, data: copy };
  });
  clipboard.value = JSON.parse(JSON.stringify({ nodes: data, edges: edges.value.filter(edge => selectedIds.has(edge.source) && selectedIds.has(edge.target)) }));
}
function validClipboardNode(node) {
  if (!isManual(node) || typeof node.id !== 'string' || !validPosition(node.position) || !node.data) return false;
  if (node.type === 'note') return typeof node.data.text === 'string';
  if (node.type === 'asset') return validMedia(node.data);
  return Object.hasOwn(draftTitles, node.data.kind) && typeof node.data.prompt === 'string' && !node.data.runs;
}
function pasteNodes(data, at) {
  if (!data?.nodes.length) return;
  history.begin();
  try {
    const x = Math.min(...data.nodes.map(node => node.position.x));
    const y = Math.min(...data.nodes.map(node => node.position.y));
    const ids = new Map(data.nodes.map(node => [node.id, addNode(node.type, JSON.parse(JSON.stringify(node.data)),
      { x: (at?.x ?? x + 24) + node.position.x - x, y: (at?.y ?? y + 24) + node.position.y - y }).id]));
    for (const edge of data.edges) {
      if (ids.has(edge.source) && ids.has(edge.target)) edges.value.push({ ...edge, id: `edge-${crypto.randomUUID()}`, source: ids.get(edge.source), target: ids.get(edge.target) });
    }
  } finally { changed(); history.end(); }
}
function openMenu(event, level = 'actions', items = []) {
  event.preventDefault?.();
  event.stopPropagation?.();
  menuPosition = flow.screenToFlowCoordinate({ x: event.clientX, y: event.clientY });
  openMode.value = false;
  void nodeMenu.value?.openMenu(event, level, items);
}
function openCreation(event) {
  if (nodeMenu.value?.openState) { nodeMenu.value.close(); return; }
  const rect = event.currentTarget.getBoundingClientRect();
  openMenu({ clientX: rect.left, clientY: rect.top - 8 }, 'nodes');
  menuPosition = undefined;
}
function openNodes(event, candidates) {
  const items = candidates.filter(node => !node.hidden);
  if (!items.length) return;
  targetNodeIds = items.map(node => node.id);
  const many = items.length > 1, manual = items.some(isManual), first = items[0];
  const commands = [];
  if (!many && first.type === 'asset' && first.data.reference) commands.push({ id: 'library', label: '保存到素材库', disabled: !props.saveMaterial });
  if (!many && creationOutput(first)?.kind === 'IMAGE' && props.saveCreationImage) commands.push({ id: 'library', label: '保存到素材库', disabled: resultSaving.value });
  if (!many && ['shot', 'chain-video'].includes(first.type)) {
    commands.push({ id: 'edit', label: '编辑分镜' }, { id: 'director', label: '3D导演台' });
  }
  if (!many && first.type === 'chain-asset' && !first.data.detached) {
    for (const use of first.data.uses ?? []) {
      if (canDetach(use.input)) commands.push({ id: `detach:${use.usageId}`, label: `解除分镜 ${use.number} 引用` });
    }
  }
  commands.push(
    ...(!many ? [{ id: 'rename', label: '重命名', disabled: !manual }] : []),
    { id: 'copy', label: '复制节点', disabled: !manual },
    { id: 'duplicate', label: '创建副本', disabled: !manual },
    ...(many ? [{ id: 'horizontal', label: '水平排列', divide: true }, { id: 'vertical', label: '垂直排列' }, { id: 'grid', label: '宫格排列' }] : []),
    { id: 'delete', label: many ? '删除选中的手动节点' : '删除节点', disabled: !manual && !first.data.detached },
    ...(!many ? [{ id: 'clipboard', label: '复制到剪贴板', divide: true }] : []),
  );
  openMenu(event, many ? 'selection' : 'node', commands);
}
function onNodeMenu({ event, node }) {
  const selectedNodes = flow.getSelectedNodes.value;
  if (node.selected && selectedNodes.length > 1) openNodes(event, selectedNodes);
  else { flow.removeSelectedElements(); flow.addSelectedNodes([node]); openNodes(event, [node]); }
}
const edgeDisconnect = shallowRef();
function showEdgeDisconnect({ event, edge }) {
  if (!(event instanceof MouseEvent)) return;
  event.stopPropagation();
  nodeMenu.value?.close();
  edgeDisconnect.value = { id: edge.id, x: event.clientX, y: event.clientY };
}
function onEdgeMenu({ event, edge }) {
  edgeDisconnect.value = undefined;
  targetEdgeId = edge.id;
  openMenu(event, 'edge', [{ id: 'disconnect', label: '断开连线', icon: IconUnlink }]);
}
function disconnectEdge(id) {
  edgeDisconnect.value = undefined;
  if (id.startsWith('chain:')) disconnected.value.add(id);
  else edges.value = edges.value.filter(edge => edge.id !== id);
  changed();
}
const canDetach = input => props.changeShotReference && !input?.voiceInput && (input?.bindingId || (input?.sourceType && input?.sourceId));
async function changeReference(shotId, reference, add, sourceId) {
  if (!props.changeShotReference || referenceBusy.value) return;
  operationError.value = '';
  referenceBusy.value = true;
  const inputId = inputIdFor(shotId, reference);
  const shared = graph.value.aliases.get(inputId);
  const original = !add && shared && !activeLinks.value.has(inputId) && flow.findNode(shared);
  const lastUse = original && original.data.uses.length === 1 && !captures.value.includes(reference.sourceId);
  const outgoing = original ? edges.value.filter(edge => edge.source === shared) : [];
  try {
    const mention = await props.changeShotReference(shotId, reference, add);
    if (!alive) return;
    if (add && sourceId && mention) {
      const usageId = inputIdFor(shotId, mention);
      disconnected.value.delete(`chain:${usageId}:video-${shotId}`);
      if (graph.value.aliases.get(usageId) !== sourceId) {
        referenceLinks.value[usageId] = { id: sourceId, key: assetKey(reference) };
      }
    } else if (!add) {
      delete referenceLinks.value[inputId];
      if (lastUse) {
        const id = `detached-${crypto.randomUUID()}`;
        const input = { ...original.data.input };
        // Only persist project paths, never temporary signed media links.
        for (const key of ['image', 'original']) if (!input[key]?.startsWith(`/api/projects/${props.projectId}/`)) delete input[key];
        nodes.value.push({ id, type: 'chain-asset', position: freePosition(original.position, nodes.value.filter(node => node.id !== shared), 190), data: { input, detached: true } });
        for (const link of Object.values(referenceLinks.value)) if (link.id === shared) link.id = id;
        const ids = new Set(outgoing.map(edge => edge.id));
        edges.value = [...edges.value.filter(edge => !ids.has(edge.id)), ...outgoing.map(edge => ({ ...edge, source: id }))];
      }
    }
    changed();
  }
  catch (error) { operationError.value = error.message || '修改分镜参考失败'; }
  finally { referenceBusy.value = false; }
}
function validConnection(connection) {
  const source = flow.findNode(connection.source), target = flow.findNode(connection.target);
  if (!source || !target || source.hidden || target.hidden || mouseMode.value === 'hand') return false;
  if (displayedEdges.value.some(edge => edge.source === source.id && edge.target === target.id)) return false;
  if (disconnectedEdge(connection)) return true;
  if (target.type.startsWith('chain-') && target.type !== 'chain-video') return false;
  if (['shot', 'chain-video'].includes(target.type) && (!props.changeShotReference || referenceBusy.value || !shotReference(source))) return false;
  return validateConnection({ ...connection, sourceHandle: connection.sourceHandle ?? 'out', targetHandle: connection.targetHandle ?? 'in' }, {
    sourceNode: { data: { handles: canvasHandles(source) } }, targetNode: { data: { handles: canvasHandles(target) } },
  });
}
function disconnectedEdge({ source, target }) {
  return props.chain && chainEdges.value.find(edge => edge.source === source && edge.target === target && disconnected.value.has(edge.id));
}
function shotReference(node) {
  if (node.type === 'asset' && node.data.reference) return { ...node.data.reference, name: node.data.name };
  if (node.type === 'chain-video') {
    const shot = shotById.value.get(node.data.shotId);
    if (shot?.video?.id) return { kind: 'VIDEO', resourceType: 'AI_VIDEO_RESULT', id: shot.video.id, name: `分镜 ${shot.number} 视频` };
  }
  if (node.type === 'chain-asset') {
    const input = node.data.input;
    if (input.bindingId && input.binding?.assetId) return { bindingId: input.bindingId, binding: input.binding };
    if (input.assetId) return { bindingId: 0, binding: { assetType: input.kind, assetId: input.assetId, variantId: input.variantId, referenceRole: 'VISIBLE', sourceName: input.title } };
    if (['IMAGE_MATERIAL', 'VIDEO_FRAME', 'VIDEO_MATERIAL', 'AUDIO_MATERIAL', 'PROJECT_AUDIO_ASSET'].includes(input.sourceType)) {
      return { kind: input.kind, sourceType: input.sourceType, sourceId: input.sourceId, title: input.title };
    }
  }
}
function connect(connection) {
  if (!validConnection(connection)) return;
  const source = flow.findNode(connection.source), target = flow.findNode(connection.target);
  const restore = disconnectedEdge(connection);
  if (restore) disconnected.value.delete(restore.id);
  else if (['shot', 'chain-video'].includes(target.type)) return void changeReference(target.data.shotId, shotReference(source), true, source.id);
  else edges.value.push({ ...connection, id: `edge-${crypto.randomUUID()}` });
  changed();
}
function chooseAsset(kind, replacing) {
  if (uploading.value) return;
  replaceAssetId = replacing;
  if (props.loadAssets) picking.value = kind;
  else openLocal(kind);
}
function openLocal(kind) {
  if (uploading.value) return;
  if (!kind) replaceAssetId = undefined;
  fileInput.value.multiple = !replaceAssetId;
  fileInput.value.accept = fileTypes[kind] ?? Object.values(fileTypes).join(',');
  fileInput.value.dataset.kind = kind ?? '';
  fileInput.value.click();
}
async function upload(event) {
  const files = Array.from(event.target.files ?? []);
  event.target.value = '';
  if (!files.length) return;
  picking.value = null;
  await addFiles(files, event.target.dataset.kind);
}
function dragFiles(event) {
  if (!freeBoard || !event.dataTransfer?.types.includes('Files')) return;
  event.preventDefault();
  if (event.type !== 'drop' || !event.dataTransfer.files.length) return;
  const at = flow.screenToFlowCoordinate({ x: event.clientX, y: event.clientY });
  void addFiles(Array.from(event.dataTransfer.files), undefined, at, null);
}
async function retryFiles() {
  const pending = failedFiles.value;
  failedFiles.value = [];
  for (const item of pending) {
    if (!alive) break;
    await addFiles([item.file], item.expectedKind, item.at, item.replacing);
  }
}
async function addFiles(files, expectedKind, at = menuPosition, replacing = replaceAssetId) {
  if (uploading.value) return;
  let added = 0;
  uploading.value = true;
  operationError.value = '';
  arrangeError.value = '';
  history.begin();
  try {
    for (const [index, file] of files.entries()) {
      const location = at && { x: at.x + (index % 3) * 340, y: at.y + Math.floor(index / 3) * 300 };
      try {
      const kind = file.type.split('/')[0].toUpperCase();
      if (expectedKind && kind !== expectedKind) throw new Error(`请上传${mediaKinds[expectedKind].label}文件。`);
      if (!Object.hasOwn(mediaKinds, kind)) throw new Error('请选择图片、视频或音频文件。');
      const step = files.length > 1 ? `${index + 1}/${files.length} · ` : '';
      uploadStatus.value = `${step}正在上传${mediaKinds[kind].label}…`;
      let data;
      if (props.uploadAssets) data = await props.uploadAssets(file, kind, percent => {
        uploadStatus.value = `${step}${percent >= 100 ? '正在校验并保存…' : `正在上传 ${percent}%`}`;
      });
      else if (localAssets) {
        if (file.size > 2 * 1024 * 1024) throw new Error('本地画布只保存不超过 2 MB 的媒体。');
        const url = await new Promise((resolve, reject) => {
          const reader = new FileReader();
          reader.onload = () => resolve(reader.result);
          reader.onerror = reject;
          reader.readAsDataURL(file);
        });
        data = { kind, url, name: file.name };
      } else throw new Error('当前项目没有通用素材上传入口。');
      if (!alive) return;
      const existing = nodes.value.find(node => node.id === replacing);
      if (existing) existing.data = data;
      else if (!replacing) addNode('asset', data, location);
      else throw new Error('原节点已删除，素材已保存到项目中。');
      persist();
      added++;
      } catch (error) {
        if (!alive) return;
        if (!freeBoard || (replacing && !flow.findNode(replacing))) throw error;
        failedFiles.value = [...failedFiles.value, { file, expectedKind, at: location ?? null, replacing: replacing ?? null,
          reason: error?.message || '上传失败' }];
      }
    }
    if (added) showMessage(replacing ? '素材已替换' : `已添加 ${added} 个素材`);
  } catch (error) { operationError.value = error.message || '上传素材失败'; }
  finally { replaceAssetId = undefined; uploading.value = false; uploadStatus.value = ''; history.end(); }
}
async function command(action) {
  operationError.value = '';
  const items = targetNodeIds.map(id => flow.findNode(id)).filter(Boolean);
  const first = items[0];
  try {
    if (action.startsWith('add:')) {
      const kind = action.slice(4);
      if (kind === 'note') addNode('note', { text: '' });
      else if (Object.hasOwn(mediaKinds, kind)) chooseAsset(kind);
      else if (Object.hasOwn(draftTitles, kind)) {
        addNode('draft', { kind, prompt: '', model: '', ratio: '16:9', count: 1 });
        if (kind === 'generate-image' || kind === 'generate-video') ensureCreationModels();
      }
    } else if (action === 'upload') {
      openLocal();
    } else if (action === 'undo' || action === 'redo') history[action]();
    else if (action === 'paste') {
      const content = await navigator.clipboard?.readText().catch(() => '');
      const data = await readClipboardNodes(content?.trim() ?? '', clipboardScope, validClipboardNode);
      if (data) pasteNodes(data, menuPosition);
      else if (content?.trim()) addNode('note', { text: content });
      else if (clipboard.value?.nodes.length) pasteNodes(clipboard.value, menuPosition);
    } else if (action === 'disconnect') disconnectEdge(targetEdgeId);
    else if (first) {
      if (action.startsWith('detach:') && first.type === 'chain-asset' && !first.data.detached) {
        const use = first.data.uses.find(item => item.usageId === action.slice(7));
        if (use && canDetach(use.input)) await changeReference(use.shotId, use.input, false);
      } else if (action === 'rename' && isManual(first)) {
        const { value } = await ElMessageBox.prompt('请输入节点名称', '重命名', {
          inputValue: describe(first).label, inputPattern: /\S/, inputErrorMessage: '请输入名称', appendTo: flow.vueFlowRef.value?.parentElement,
        });
        first.data.name = value.trim().slice(0, 120);
        changed();
      } else if (action === 'copy' || action === 'duplicate') {
        copyNodes(items);
        if (action === 'duplicate') pasteNodes(clipboard.value);
        else await writeClipboardNodes(clipboard.value, clipboardScope).catch(() => showMessage('节点已复制到当前画布'));
      } else if (action === 'clipboard') {
        const output = media(first) || creationOutput(first);
        const source = output?.preview;
        if (source && output.kind === 'IMAGE' && typeof ClipboardItem !== 'undefined') {
          const response = await fetch(source);
          if (!response.ok) throw new Error('图片读取失败');
          const bitmap = await createImageBitmap(await response.blob());
          try {
            const canvas = document.createElement('canvas');
            canvas.width = bitmap.width; canvas.height = bitmap.height;
            canvas.getContext('2d').drawImage(bitmap, 0, 0);
            const png = await new Promise(resolve => canvas.toBlob(resolve, 'image/png'));
            if (!png) throw new Error('图片暂不能复制');
            await navigator.clipboard.write([new ClipboardItem({ 'image/png': png })]);
          } finally { bitmap.close(); }
        } else await navigator.clipboard.writeText(first.data.text || (source ? new URL(source, location.href).href : describe(first).label));
      } else if (action === 'delete') {
        history.begin();
        try {
          const ids = new Set(items.filter(node => isManual(node) || node.data.detached).map(node => node.id));
          edges.value = edges.value.filter(edge => !ids.has(edge.source) && !ids.has(edge.target));
          flow.removeNodes([...ids], true);
          await nextTick();
          changed();
        }
        finally { history.end(); }
      } else if (['horizontal', 'vertical', 'grid'].includes(action)) {
        const p = first.position;
        const width = Math.max(300, ...items.map(n => n.dimensions?.width || 0)) + 30;
        const height = Math.max(240, ...items.map(n => n.dimensions?.height || 0)) + 30;
        const columns = Math.ceil(Math.sqrt(items.length));
        items.forEach((node, i) => {
          flow.updateNode(node.id, { position: {
            x: p.x + (action === 'vertical' ? 0 : action === 'horizontal' ? i : i % columns) * width,
            y: p.y + (action === 'horizontal' ? 0 : action === 'vertical' ? i : Math.floor(i / columns)) * height,
          } });
        });
        await nextTick(); changed();
      } else if (action === 'edit' || action === 'director') emit(action, first.data.shotId);
      else if (action === 'library') {
        const result = creationOutput(first);
        if (result?.kind === 'IMAGE' && props.saveCreationImage && !resultSaving.value) {
          resultSaving.value = true;
          try {
            const saved = await props.saveCreationImage(result.run, result.outputId, result.name);
            if (alive && saved) addMediaBeside({ ...saved, from: first.id });
          }
          finally { resultSaving.value = false; }
        } else if (first.data.reference && props.saveMaterial) await props.saveMaterial(first.data.reference);
        else return;
        showMessage('已保存到项目素材库');
      }
    }
  } catch (error) { if (error !== 'cancel' && error !== 'close') operationError.value = error?.message || '操作失败'; }
}
function media(node) {
  if (node?.type !== 'asset') return null;
  if (freeBoard) {
    const ref = node.data.reference;
    const preview = props.cloudUrls?.[ref?.id];
    return preview ? { kind: ref.kind, preview, thumbnail: ref.kind === 'IMAGE' ? preview : '' } : null;
  }
  if (localMedia(node.data)) return { kind: node.data.kind, preview: node.data.url };
  const urls = assetUrls(props.projectId, node.data.reference);
  return urls && { ...urls, kind: node.data.reference.kind };
}
function nodeMedia(data) {
  const source = media({ type: 'asset', data });
  return source && { ...source, name: data.name };
}
function nodeCommand(id, action) {
  targetNodeIds = [id];
  return command(action);
}
function keydown(event) {
  if (event.isComposing || event.target?.closest?.('input,textarea,select,[contenteditable=true]')) return;
  if (event.key === 'Escape') { nodeMenu.value?.close(); openMode.value = false; showHelp.value = false; mediaPreview.value = null; return; }
  if (!(event.ctrlKey || event.metaKey)) return;
  const key = event.key.toLowerCase();
  if (key === 'z' || key === 'y') {
    event.preventDefault(); event.stopPropagation();
    history[key === 'y' || event.shiftKey ? 'redo' : 'undo']();
  } else if (key === 'f') { event.preventDefault(); search.value?.open(); }
}
let dragging = false;
function dragStart() { if (dragging) return; dragging = true; history.begin(); nodeMenu.value?.close(); }
function dragStop() { if (!dragging) return; dragging = false; persist(); history.end(); }
const canvasMessage = ref('');
let messageTimer;
function showMessage(text) {
  canvasMessage.value = text;
  clearTimeout(messageTimer);
  messageTimer = setTimeout(() => { canvasMessage.value = ''; }, 2500);
}
onBeforeUnmount(() => clearTimeout(messageTimer));
</script>

<template>
  <div class="episode-canvas dark" @keydown="keydown" @dragover="dragFiles" @drop="dragFiles">
    <VueFlow :id="viewId" v-model:nodes="nodes" :edges="displayedEdges" :class="{ 'hide-edges': !showEdges }"
      :min-zoom="chain ? 0.05 : 0.2" :max-zoom="8" :snap-to-grid="snap" :snap-grid="[16, 16]" :pan-on-drag="mouseMode === 'hand' ? [0, 1] : [1]"
      :selection-on-drag="mouseMode === 'box'" :nodes-draggable="mouseMode !== 'hand'" :elements-selectable="mouseMode !== 'hand'"
      :delete-key-code="null" :connection-mode="ConnectionMode.Strict" :default-edge-options="defaultEdgeOptions"
      :edges-updatable="false" :edges-focusable="false" :elevate-edges-on-select="false"
      :fit-view-on-init="!freeBoard" :default-viewport="freeBoard ? saved.viewport ?? {x: 0, y: 0, zoom: 1} : undefined"
      @move-end="freeBoard && persist()" :fit-view-options="{ maxZoom: 1 }" @edge-click="showEdgeDisconnect"
      @connect="connect" @node-drag-start="dragStart" @node-drag-stop="dragStop"
      @selection-drag-start="dragStart" @selection-drag-stop="dragStop"
      @pane-context-menu="openMenu($event)" @node-context-menu="onNodeMenu"
      @selection-context-menu="openNodes($event.event, $event.nodes)" @edge-context-menu="onEdgeMenu"
      @move-start="nodeMenu?.close(); edgeDisconnect = undefined"
      @node-click="selectNode($event.node)" @pane-click="selectNode()">
      <Background :gap="16" pattern-color="#383838" :size="1" />
      <template v-if="chain" #zoom-pane>
        <div v-for="band in graph.bands" :key="band.label" aria-hidden="true" class="toon-chain-band"
          :style="{ left: `${gridLeft - 30}px`, top: `${band.top}px`, width: `${band.width}px`, height: `${band.height}px` }">{{ band.label }}</div>
      </template>
      <template #node-shot="{ data }">
        <div v-if="shotById.get(data.shotId)" class="toon-shot">
          <Handle type="target" :position="chain ? Position.Top : Position.Left" id="references" :connectable="Boolean(changeShotReference)" title="生成参考输入" />
          <div class="toon-node-name"><IconScript :size="15" /> 分镜 {{ shotById.get(data.shotId).number ?? episode.shots.findIndex(({ id }) => id === data.shotId) + 1 }}</div>
          <div class="toon-node-body">
            <strong>{{ shotById.get(data.shotId).title }}</strong>
            <small v-if="chain && shotById.get(data.shotId).description" class="toon-shot-description" :title="shotById.get(data.shotId).description">{{ shotById.get(data.shotId).description }}</small>
            <textarea class="nodrag nowheel" aria-label="分镜提示词" :value="shotById.get(data.shotId).prompt" :readonly="integrated" @input="edit(data.shotId, 'prompt', $event)" />
            <p v-if="chain" class="toon-chain-settings">{{ shotById.get(data.shotId).model || '项目视频模型' }} · {{ shotById.get(data.shotId).ratio || '项目画幅' }} · {{ shotById.get(data.shotId).settings.resolution || '项目分辨率' }} · {{ shotById.get(data.shotId).settings.generateAudio ? '生成音频' : '不生成音频' }}</p>
            <footer><span>{{ shotById.get(data.shotId).duration ?? '—' }} 秒</span><button v-if="integrated" type="button" class="nodrag" @click.stop="emit('edit', data.shotId)">编辑分镜</button><button type="button" class="nodrag" @click.stop="emit('director', data.shotId)"><IconBox :size="16" /> 3D导演台</button></footer>
          </div>
          <Handle type="source" :position="chain ? Position.Bottom : Position.Right" />
        </div>
      </template>
      <template #node-chain-asset="{ id, data, selected: focused }">
        <div class="toon-shot toon-chain-asset" :class="{ 'toon-image-generator': data.input.assetId }">
          <Handle v-if="data.frame" type="target" :position="Position.Top" />
          <div v-if="focused && !data.input.status && !data.input.voiceInput && (inputPlayback(data.input) || inputImage(data.input))" class="toon-media-actions nodrag nopan">
            <CanvasMediaToolbar
              :source="{ kind: inputPlayback(data.input) ? data.input.kind : 'IMAGE', preview: inputPlayback(data.input) || inputImage(data.input), name: data.input.title }"
              :repair="!inputPlayback(data.input)" :mark="canMark && !inputPlayback(data.input)"
              @mark="openMark(id, $event)" @fullscreen="mediaPreview = $event" />
          </div>
          <div class="toon-node-name"><component :is="mediaKinds[data.input.kind]?.icon || IconPhoto" :size="15" /> {{ data.input.assetId ? labels[data.input.kind] + ' · 图片生成' : data.frame ? '视频截帧' : labels[data.input.kind] || '素材' }}
            <span v-if="data.numbers" class="toon-chain-uses" :title="`分镜 ${data.numbers}`">分镜 {{ data.numbers }}</span>
            <small v-if="!focused && mediaSizes[id]" class="toon-node-dimensions">{{ mediaSizes[id] }}</small></div>
          <div class="toon-node-body toon-media-body nowheel">
            <strong v-if="!data.input.assetId" :title="data.input.title">{{ data.input.title }}</strong>
            <MediaNodePreview v-if="inputPlayback(data.input)" :src="inputPlayback(data.input)" @resolution="mediaSizes[id] = $event">
              <video v-if="data.input.kind === 'VIDEO'" :src="inputPlayback(data.input)" :aria-label="data.input.title" controls playsinline preload="none" class="nodrag nopan nowheel" @keydown.stop />
              <audio v-else :src="inputPlayback(data.input)" :aria-label="data.input.title" controls preload="none" class="nodrag nopan nowheel" @keydown.stop />
            </MediaNodePreview>
            <MediaNodePreview v-else-if="inputImage(data.input)" :src="inputImage(data.input)" @resolution="mediaSizes[id] = $event">
              <img :src="inputImage(data.input)" :alt="data.input.title" loading="lazy" draggable="false" />
            </MediaNodePreview>
            <div v-else-if="data.input.assetId" class="toon-gen-empty"><IconPhoto :size="36" />{{ data.input.status || '点击生成图片' }}</div>
            <template v-if="data.input.assetId">
              <span v-if="data.input.count != null" class="toon-gen-count">{{ data.input.count }} 版</span>
              <strong :title="data.input.title">{{ data.input.title }}</strong>
              <small v-if="data.input.status && inputImage(data.input)" class="toon-chain-warning">{{ data.input.status }}</small>
              <ChainVoice v-if="data.voices?.length" :shots="shotById" :uses="data.voices" @edit="editVoice?.(data.input.characterId, data.input.title, $event, data.input.variantId)" />
            </template>
            <small v-else-if="data.input.status" class="toon-chain-warning">{{ data.input.status }}</small>
          </div>
          <Handle type="source" :position="data.detached ? Position.Right : Position.Bottom" />
        </div>
      </template>
      <template #node-chain-tail="{ data }">
        <div class="toon-shot toon-chain-asset">
          <Handle type="target" :position="Position.Top" />
          <div class="toon-node-name"><IconVideo :size="15" />视频续写 · 尾部 2 秒</div>
          <div class="toon-node-body toon-media-body">
            <video v-if="data.tail.previewUrl" controls class="nodrag nopan nowheel" :src="data.tail.previewUrl" preload="none" playsinline @keydown.stop />
            <small v-else>{{ data.tail.status }}</small>
            <small>版本 #{{ data.tail.sourceResultId }} · {{ data.tail.keepAudio ? '保留原声' : '静音' }}</small>
          </div>
          <Handle type="source" :position="Position.Bottom" />
        </div>
      </template>
      <template #node-chain-video="{ data, selected: focused }">
        <ChainVideo :bind-video="bindVideo" :shot="shotById.get(data.shotId)" :versions="loadVideoVersions" :task="loadVideoTask" :focused="focused"
          @director="emit('director',data.shotId)" @continue="chooseNode?.('video-' + data.shotId, data.shotId, undefined, true)"
          :save-material="saveMaterial" :open-video-frame="openVideoFrame" :open-video-audio="openVideoAudio" :download-video="downloadVideo"
          @fullscreen="mediaPreview = $event" @error="operationError = $event" @saved="showMessage('已保存到项目素材库')"
          @downloaded="showMessage('已添加到下载中心')">
          <template #handles><Handle type="target" id="references" :position="Position.Top" title="生成参考输入" /><Handle type="source" :position="Position.Bottom" /></template>
        </ChainVideo>
      </template>
      <template #node-chain-source="{ data }">
        <div class="toon-shot"><Handle type="target" :position="Position.Left" />
          <div class="toon-node-name"><IconVideo :size="15" /> 合成来源 · 顺序 {{ data.item.storyboardOrder }}</div>
          <div class="toon-node-body"><strong>镜头视频{{ data.item.shotResultId ? ` #${data.item.shotResultId}` : '' }}</strong><small>{{ data.item.durationSeconds }} 秒 · 此成片使用的版本</small></div>
          <Handle type="source" :position="Position.Bottom" />
        </div>
      </template>
      <template #node-chain-episode="{ data }">
        <div v-if="composition" class="toon-shot"><Handle type="target" :position="Position.Top" />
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
        <div class="toon-shot"><Handle type="target" :position="Position.Left" /><div class="toon-node-name"><IconScript :size="15" /> {{ data.name || '文本' }}</div><div class="toon-node-body"><textarea class="nodrag nowheel" v-model="data.text" aria-label="文本节点" placeholder="输入文本…" @input="persist" @blur="changed" /></div><Handle type="source" :position="Position.Right" /></div>
      </template>
      <template #node-draft="{ id, data, selected: focused }">
        <MediaNodeShell :label="data.name || draftTitles[data.kind]"
          :icon="mediaKinds[creationMode(data)]?.icon || (data.kind === 'scene' ? IconBox : IconMusic)"
          :focused="focused" :detail="shownOutput(id, data) ? mediaSizes[id] : ''" :can-delete="true" :busy="Boolean(pendingCreations[id])"
          :can-retry="Boolean(data.runs?.length && modelFor(data) && data.prompt?.trim())"
          @retry="generate(id, data)" @delete="nodeCommand(id, 'delete')">
          <template v-if="creationMode(data) && (shownOutput(id, data) || data.runs?.length)" #top>
            <CanvasMediaToolbar :source="shownOutput(id, data)" :library="Boolean(shownOutput(id, data)?.kind === 'IMAGE' && saveCreationImage)"
              :repair="shownOutput(id, data)?.kind === 'IMAGE'" :mark="canMark && shownOutput(id, data)?.kind === 'IMAGE'"
              :busy="resultSaving" :history="Boolean(data.runs?.length)"
              :managed-download="Boolean(downloadCreation)" @download="downloadOutput(shownOutput(id, data))"
              @history="toggleCreationHistory(id)" @library="nodeCommand(id, 'library')" @mark="openMark(id, $event)" @fullscreen="mediaPreview = $event" />
          </template>
          <button v-if="data.kind === 'scene'" type="button" class="nodrag" @click="openScene(id)">打开白模预演</button>
          <MediaNodePreview v-else-if="shownOutput(id, data)" :src="shownOutput(id, data).preview" @resolution="mediaSizes[id] = $event">
            <img v-if="data.kind === 'generate-image'" :src="shownOutput(id, data).preview" alt="生成结果" loading="lazy" draggable="false" />
            <video v-else class="nodrag nopan nowheel" :src="shownOutput(id, data).preview" :poster="shownOutput(id, data).thumbnail" controls playsinline preload="none" @keydown.stop />
          </MediaNodePreview>
          <div v-else class="toon-empty-output">
            <component :is="mediaKinds[creationMode(data)]?.icon || IconMusic" :size="26" aria-hidden="true" />
            <small v-if="pendingCreations[id]">正在提交…</small>
            <small v-else-if="data.runs?.length">{{ creationStatus(data.runs[0]) }}</small>
            <small v-else>暂无生成结果</small>
          </div>
          <template v-if="data.kind !== 'scene'" #bottom>
            <CanvasReferenceStrip :items="generationReferences(id)" @remove="removeReference" @insert="insertReference(id, data, $event)"
              @sort="sortReferences(id, $event)"
              @preview="mediaPreview = $event" @reorder="(from, to) => reorderReference(id, from, to)" />
            <textarea :id="`toon-prompt-${id}`" v-model="data.prompt" aria-label="生成提示词"
              :maxlength="freeBoard ? undefined : 2000" placeholder="输入提示词…" @input="persist" @blur="changed" />
            <small v-if="data.kind === 'generate-audio'" class="toon-chain-warning">未接入独立音频生成</small>
            <small v-else-if="!submitCreation" class="toon-chain-warning">请在项目画布生成</small>
            <div v-else class="toon-draft-fields nodrag nopan">
              <template v-if="modelFor(data)">
                <select :value="modelFor(data).id" aria-label="模型" @change="updateModel(data, Number($event.target.value))">
                  <option v-for="model in modelsFor(data)" :key="model.id" :value="model.id">{{ model.name }}</option>
                </select>
                <select v-model="data.ratio" aria-label="画幅" @change="changed"><option>16:9</option><option>9:16</option><option>1:1</option></select>
                <template v-if="freeBoard && data.kind === 'generate-image' && modelFor(data).imageOptions">
                  <select :value="imageParams(modelFor(data),data).quality" aria-label="画质" @change="data.imageQuality = $event.target.value; changed()">
                    <option v-for="(label, value) in imageQuality" :key="value" :value="value">{{ label }}</option>
                  </select>
                  <select :value="imageParams(modelFor(data),data).resolution" aria-label="分辨率" @change="data.imageSize = $event.target.value; changed()">
                    <option v-for="size in imageSizes(modelFor(data))" :key="size" :value="size">{{ size === 'STANDARD' ? '标准' : size }}</option>
                  </select>
                </template>
                <select v-else-if="modelFor(data).resolutions.length" v-model="data.quality" aria-label="分辨率" @change="changed">
                  <option disabled value="">默认分辨率</option>
                  <option v-for="resolution in modelFor(data).resolutions" :key="resolution">{{ resolution }}</option>
                </select>
                <label v-if="modelFor(data).duration">秒 <input :value="data.seconds ?? modelFor(data).duration.min" type="number"
                  :min="modelFor(data).duration.min" :max="modelFor(data).duration.max" @change="data.seconds = $event.target.valueAsNumber; changed()" /></label>
                <label v-if="data.kind === 'generate-image'">张 <select v-model.number="data.count" @change="changed">
                  <option v-for="count in countOptions(modelFor(data))" :key="count" :value="count">{{ count }}</option>
                </select></label>
                <button class="toon-generate-button" type="button" :disabled="!generationPrompt(id, data) || Boolean(pendingCreations[id])"
                  title="生成" aria-label="生成" @click="generate(id, data)"><IconArrowUp :size="18" /></button>
              </template>
              <small v-else role="status">{{ creationModelStatus || '当前类型暂无可用模型' }}</small>
            </div>
            <div v-if="creationHistory === id" class="toon-result-history toon-chain-scroll" aria-label="历史记录">
              <section v-for="run in data.runs" :key="run">
                <small>任务 #{{ run }} · {{ creationStatus(run) }}</small>
                <small v-if="creationRecords[run]?.errorMessage" class="toon-chain-warning">{{ creationRecords[run].errorMessage }}</small>
                <button v-for="output in creationRecords[run]?.outputs" :key="output.id" type="button"
                  :aria-pressed="shownOutput(id, data)?.outputId === output.id" @click="chooseOutput(id, data, output.id)">
                  <img v-if="output.thumbnailUrl" :src="output.thumbnailUrl" alt="" loading="lazy" /> 结果 #{{ output.id }}
                </button>
              </section>
            </div>
          </template>
          <template #handles><Handle type="target" :position="Position.Left" /><Handle type="source" :position="Position.Right" /></template>
        </MediaNodeShell>
      </template>
      <template #node-asset="{ id, data, selected: focused }">
        <MediaNodeShell :label="data.name || mediaKinds[data.reference?.kind ?? data.kind].label"
          :icon="mediaKinds[data.reference?.kind ?? data.kind].icon" :focused="focused" :detail="nodeMedia(data) ? mediaSizes[id] : ''" :can-delete="true" @delete="nodeCommand(id, 'delete')">
          <template v-if="nodeMedia(data)" #top>
            <CanvasMediaToolbar :source="nodeMedia(data)" :library="Boolean(data.reference && saveMaterial)" replace :repair="nodeMedia(data).kind === 'IMAGE'"
              :mark="canMark && nodeMedia(data).kind === 'IMAGE'"
              :frames="Boolean(data.reference?.resourceType === 'AI_VIDEO_RESULT' && openVideoFrame)"
              :extract="Boolean(data.reference?.resourceType === 'AI_VIDEO_RESULT' && openVideoAudio)"
              @library="nodeCommand(id, 'library')" @replace="chooseAsset(nodeMedia(data).kind, id)" @mark="openMark(id, $event)"
              @frames="openVideoFrame(data.reference.id, undefined, id)" @extract="openVideoAudio(data.reference.id, undefined, id)" @fullscreen="mediaPreview = $event" />
          </template>
            <MediaNodePreview v-if="nodeMedia(data)" :src="nodeMedia(data).preview" @resolution="mediaSizes[id] = $event">
              <img v-if="nodeMedia(data).kind === 'IMAGE'" :src="nodeMedia(data).preview" :alt="data.name" loading="lazy" draggable="false" />
              <video v-else-if="nodeMedia(data).kind === 'VIDEO'" class="nodrag nopan nowheel" :src="nodeMedia(data).preview" :poster="nodeMedia(data).thumbnail" :aria-label="data.name" controls playsinline preload="none" @keydown.stop />
              <audio v-else class="nodrag nopan nowheel" :src="nodeMedia(data).preview" :aria-label="data.name" controls preload="none" @keydown.stop />
            </MediaNodePreview>
            <small v-else>刷新页面后可预览素材。</small>
          <template #handles><Handle type="target" :position="Position.Left" /><Handle type="source" :position="Position.Right" /></template>
        </MediaNodeShell>
      </template>
      <Panel position="top-left" class="toon-pill toon-heading">
        <button type="button" :title="freeBoard ? '返回画布项目' : '返回分镜'" :aria-label="freeBoard ? '返回画布项目' : '返回分镜'" @click="emit('back')"><IconArrowLeft :size="19" /></button>
        <span>{{ episode.projectName ?? '破晓之后' }}</span>
        <template v-if="!freeBoard"><i /><span>第 {{ episode.number ?? episode.id }} 集</span></template>
      </Panel>
      <Panel v-if="!freeBoard" position="top-center" class="toon-pill toon-mode">
        <span><IconSitemap :size="17" /> {{ chain ? '分镜链路' : '画布' }}</span>
        <button v-if="onToggleView" type="button" @click="async () => { if (!chooseNode || await chooseNode()) onToggleView() }">{{ chain ? '查看原画布' : '返回分镜链路' }}</button>
        <template v-if="chain && !freeBoard"><small v-if="compositionStatus" role="status">{{ compositionStatus }}</small><button type="button" @click="refreshComposition">刷新成片</button></template>
      </Panel>
      <Panel v-if="storageError" position="top-right" role="alert">浏览器存储不足，画布布局暂未保存</Panel>
      <Panel v-else-if="uploading" position="top-right" class="toon-pill" role="status">{{ uploadStatus }}</Panel>
      <Panel v-else-if="failedFiles.length" position="top-right" class="toon-pill toon-upload-errors" role="alert">
        <span :title="failedFiles.map(item => `${item.file.name}：${item.reason}`).join('\n')">{{ failedFiles.length }} 项失败 · {{ failedFiles[0].reason }}</span>
        <button type="button" @click="retryFiles">重试失败项</button>
        <button type="button" aria-label="忽略上传失败项" @click="failedFiles = []">×</button>
      </Panel>
      <Panel v-else-if="arrangeError || operationError" position="top-right" class="toon-pill" role="alert">{{ arrangeError || operationError }}</Panel>
      <Panel v-else-if="canvasMessage" position="top-right" class="toon-pill" role="status">{{ canvasMessage }}</Panel>
      <Panel position="bottom-left" class="toon-pill toon-tools">
        <button type="button" :title="chain ? '按分镜整理' : '整理画布'" :aria-label="chain ? '按分镜整理' : '整理画布'" :disabled="!!arrangeController || !nodes.length" @click="arrange"><IconSitemap :size="19" /></button>
        <button type="button" aria-label="撤销" title="撤销（Ctrl+Z）" :disabled="!canUndo" @click="history.undo()"><IconArrowBackUp :size="19" /></button>
        <button type="button" aria-label="重做" title="重做（Ctrl+Shift+Z）" :disabled="!canRedo" @click="history.redo()"><IconArrowForwardUp :size="19" /></button>
        <button type="button" title="小地图" aria-label="小地图" :aria-pressed="map" @click="map = !map"><IconMap :size="19" /></button>
        <button type="button" title="网格吸附" aria-label="网格吸附" :aria-pressed="snap" @click="snap = !snap"><IconMagnet :size="19" /></button>
        <button type="button" title="显示连线" aria-label="显示连线" :aria-pressed="showEdges" @click="showEdges = !showEdges"><IconArrowGuide :size="19" /></button>
        <button type="button" title="适应视图" aria-label="适应视图" @click="flow.fitView({ duration: 250, maxZoom: 1 })"><IconFocusCentered :size="19" /></button>
        <button type="button" title="恢复 100%" @click="flow.zoomTo(1)">{{ zoom }}%</button>
      </Panel>
      <MiniMap v-if="map" class="toon-minimap" position="bottom-left" pannable zoomable node-color="#525252" mask-color="#151515aa" />
      <Panel position="bottom-center" class="toon-pill toon-tools toon-pointer">
        <div v-if="openMode" class="toon-menu" role="group" aria-label="鼠标工具">
          <button type="button" :aria-pressed="mouseMode === 'hand'" @click="mouseMode = 'hand'; openMode = false"><IconHandStop :size="17" /> 抓手</button>
          <button type="button" :aria-pressed="mouseMode === 'click'" @click="mouseMode = 'click'; openMode = false"><IconPointer :size="17" /> 点选</button>
          <button type="button" :aria-pressed="mouseMode === 'box'" @click="mouseMode = 'box'; openMode = false"><IconSelect :size="17" /> 框选</button>
        </div>
        <button ref="addButton" class="toon-add-button" type="button" title="添加节点" aria-label="添加节点" :aria-expanded="Boolean(nodeMenu?.openState)" @click="openCreation"><IconPlus :size="19" /></button>
        <button type="button" title="切换抓手、点选、框选" aria-label="切换鼠标工具" :aria-expanded="openMode" @click="openMode = !openMode; nodeMenu?.close()"><component :is="mouseMode === 'hand' ? IconHandStop : mouseMode === 'box' ? IconSelect : IconPointer" :size="19" /></button>
        <button type="button" title="搜索节点" aria-label="搜索节点" @click="search?.open()"><IconSearch :size="19" /></button>
        <button type="button" title="画布帮助" aria-label="画布帮助" :aria-expanded="showHelp" @click="showHelp = !showHelp"><IconHelpCircle :size="19" /></button>
        <div v-if="showHelp" class="toon-menu toon-help-menu" aria-label="画布工具">
          <button type="button" @click="showHelp = false; search?.open()"><IconSearch :size="17" /> 搜索节点</button>
          <button type="button" @click="showHelp = false; flow.fitView({ duration: 250, maxZoom: 1 })"><IconFocusCentered :size="17" /> 适应视图</button>
          <button type="button" :disabled="!canUndo" @click="history.undo()"><IconArrowBackUp :size="17" /> 撤销</button>
          <button type="button" :disabled="!canRedo" @click="history.redo()"><IconArrowForwardUp :size="17" /> 重做</button>
        </div>
      </Panel>
      <Panel v-if="selected" position="bottom-right" class="toon-pill toon-heading"><button type="button" @click="emit('back', selected)">在分镜页查看</button></Panel>
    </VueFlow>
    <button v-if="showEdges && edgeDisconnect && flow.findEdge(edgeDisconnect.id)" type="button" class="edgeDisconnect"
      title="断开连线" aria-label="断开连线" :disabled="referenceBusy"
      :style="{ left: `${edgeDisconnect.x}px`, top: `${edgeDisconnect.y}px` }"
      @click.stop="disconnectEdge(edgeDisconnect.id)" @mouseleave="edgeDisconnect = undefined"><IconUnlink :size="16" /></button>
    <NodeMenu ref="nodeMenu" :can-upload="Boolean(uploadAssets || localAssets)" :can-undo="canUndo" :can-redo="canRedo"
      :can-paste="Boolean(clipboard?.nodes.length || clipboardReadable)" :busy="uploading || referenceBusy" @command="command" />
    <NodeSearch ref="search" :describe="describe" />
    <input ref="fileInput" type="file" hidden accept="image/*,video/*,audio/*" multiple @change="upload" />
    <CanvasImageMark v-if="marking" :src="marking.preview" :name="marking.name || '图片'" :save="saveMark" @close="marking = null" />
    <div v-if="mediaPreview" class="toon-asset-backdrop toon-media-fullscreen" role="dialog" aria-modal="true" :aria-label="mediaPreview.name" @click.self="mediaPreview = null">
      <button type="button" aria-label="关闭预览" @click="mediaPreview = null">×</button>
      <img v-if="mediaPreview.kind === 'IMAGE'" :src="mediaPreview.preview" :alt="mediaPreview.name" />
      <video v-else-if="mediaPreview.kind === 'VIDEO'" :src="mediaPreview.preview" controls playsinline />
      <audio v-else :src="mediaPreview.preview" controls />
    </div>
    <CanvasAssetPicker v-if="picking" :kind="picking" :label="mediaKinds[picking].label" :project-id="projectId" :load="loadAssets"
      :can-upload="Boolean(uploadAssets)" @upload="openLocal(picking)" @select="selectAsset" @close="closePicker" />
    <div v-if="sceneNode" class="toonflow-node-scene">
      <SceneStudio :model-value="scene" :load-model="loadSceneModel" :prepare-asset="prepareSceneAsset"
        @update:model-value="scene = $event" @save="saveScene()" @close="saveScene(true)" />
    </div>
  </div>
</template>
