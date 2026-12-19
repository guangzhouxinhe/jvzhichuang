<!-- Mark tools adapted from Toonflow-app packages/nodes/imageNode/src/components/imageEditor.vue (MIT). -->
<script setup lang="ts">
import { computed, nextTick, ref } from 'vue';
import { IconArrowBackUp, IconArrowForwardUp, IconBrush, IconCircle, IconEraser, IconSquare, IconTrash, IconTypography, IconX } from '@tabler/icons-vue';

const props = defineProps<{ src: string; name: string; save: (file: File) => Promise<void> }>();
const emit = defineEmits(['close']);
const tools = { brush: [IconBrush, '画笔'], rectangle: [IconSquare, '矩形'], circle: [IconCircle, '圆形'], text: [IconTypography, '文字'], eraser: [IconEraser, '橡皮擦'] } as const;
type Tool = keyof typeof tools;
type Point = { x: number; y: number };
type Stroke = { tool: Tool | 'clear'; color: string; size: number; points: Point[]; text?: string };
const source = ref<HTMLImageElement>();
const layer = ref<HTMLCanvasElement>();
const textInput = ref<HTMLTextAreaElement>();
const textDraft = ref<(Stroke & { text: string })>();
const color = ref('#ff4545');
const tool = ref<Tool>('brush');
const size = ref(16);
const ready = ref(false);
const busy = ref(false);
const error = ref('');
const count = ref(0);
const historyLength = ref(0);
const hasDrawing = ref(false);
const strokes: Stroke[] = [];
let draft: Stroke | undefined;
let pointerId: number | undefined;

const textStyle = computed(() => {
  const canvas = layer.value, stroke = textDraft.value;
  if (!canvas || !stroke) return {};
  const { x, y } = stroke.points[0];
  return { left: `${x / canvas.width * 100}%`, top: `${y / canvas.height * 100}%`,
    width: `${Math.min(canvas.clientWidth, Math.max(50, (1 - x / canvas.width) * canvas.clientWidth))}px`,
    fontSize: `${stroke.size * canvas.clientWidth / canvas.width}px`, color: stroke.color };
});

function loaded() {
  if (!source.value?.naturalWidth || !layer.value) return;
  layer.value.width = source.value.naturalWidth;
  layer.value.height = source.value.naturalHeight;
  ready.value = true;
}

function getPoint(event: PointerEvent): Point {
  const canvas = layer.value!;
  const bounds = canvas.getBoundingClientRect();
  return {
    x: Math.max(0, Math.min(canvas.width, (event.clientX - bounds.left) / bounds.width * canvas.width)),
    y: Math.max(0, Math.min(canvas.height, (event.clientY - bounds.top) / bounds.height * canvas.height)),
  };
}

function drawSegment(stroke: Stroke, point: Point, previous = point) {
  const context = layer.value?.getContext('2d');
  if (!context) return;
  context.globalCompositeOperation = stroke.tool === 'eraser' ? 'destination-out' : 'source-over';
  context.fillStyle = context.strokeStyle = stroke.color;
  context.lineWidth = stroke.size;
  context.lineCap = context.lineJoin = 'round';
  context.beginPath();
  if (point === previous) {
    context.arc(point.x, point.y, stroke.size / 2, 0, Math.PI * 2);
    context.fill();
  } else {
    context.moveTo(previous.x, previous.y);
    context.lineTo(point.x, point.y);
    context.stroke();
  }
}

function drawStroke(stroke: Stroke) {
  const canvas = layer.value, context = canvas?.getContext('2d');
  if (!canvas || !context) return;
  if (stroke.tool === 'clear') return context.clearRect(0, 0, canvas.width, canvas.height);
  if (stroke.tool === 'brush' || stroke.tool === 'eraser') return stroke.points.forEach((point, index) => drawSegment(stroke, point, stroke.points[index - 1]));
  const start = stroke.points[0];
  context.globalCompositeOperation = 'source-over';
  context.fillStyle = context.strokeStyle = stroke.color;
  context.lineWidth = stroke.size;
  context.lineJoin = 'miter';
  if (stroke.tool === 'text') {
    context.font = `${stroke.size}px sans-serif`;
    context.textBaseline = 'top';
    stroke.text?.split('\n').forEach((line, index) => context.fillText(line, start.x, start.y + index * stroke.size * 1.25));
    return;
  }
  const end = stroke.points[1];
  if (!end) return;
  context.beginPath();
  if (stroke.tool === 'rectangle') context.rect(start.x, start.y, end.x - start.x, end.y - start.y);
  else {
    const radius = Math.min(Math.abs(end.x - start.x), Math.abs(end.y - start.y)) / 2;
    context.arc(start.x + Math.sign(end.x - start.x) * radius, start.y + Math.sign(end.y - start.y) * radius, radius, 0, Math.PI * 2);
  }
  context.stroke();
}

function redraw() {
  const canvas = layer.value;
  if (!canvas) return;
  canvas.getContext('2d')?.clearRect(0, 0, canvas.width, canvas.height);
  hasDrawing.value = false;
  for (const stroke of strokes.slice(0, count.value)) {
    drawStroke(stroke);
    if (stroke.tool === 'clear') hasDrawing.value = false;
    else if (stroke.tool !== 'eraser') hasDrawing.value = true;
  }
}

function commit(stroke: Stroke) {
  strokes.splice(count.value, strokes.length - count.value, stroke);
  count.value = historyLength.value = strokes.length;
  redraw();
}

function commitText() {
  const stroke = textDraft.value;
  textDraft.value = undefined;
  if (stroke?.text.trim()) commit(stroke);
}

async function startStroke(event: PointerEvent) {
  const canvas = layer.value;
  if (!ready.value || busy.value || event.button !== 0 || pointerId !== undefined || !canvas) return;
  commitText();
  const stroke = { tool: tool.value, color: color.value, size: size.value * canvas.width / canvas.clientWidth, points: [getPoint(event)] };
  if (stroke.tool === 'text') {
    textDraft.value = { ...stroke, text: '' };
    await nextTick();
    textInput.value?.focus();
    return;
  }
  canvas.setPointerCapture(event.pointerId);
  pointerId = event.pointerId;
  draft = stroke;
  if (stroke.tool === 'brush' || stroke.tool === 'eraser') drawSegment(stroke, stroke.points[0]);
}

function moveStroke(event: PointerEvent) {
  if (event.pointerId !== pointerId || !draft) return;
  const point = getPoint(event);
  if (draft.tool === 'brush' || draft.tool === 'eraser') {
    drawSegment(draft, point, draft.points.at(-1));
    draft.points.push(point);
  } else {
    draft.points[1] = point;
    redraw();
    drawStroke(draft);
  }
}

function finishStroke(event: PointerEvent) {
  if (event.pointerId !== pointerId || !draft) return;
  moveStroke(event);
  const stroke = draft;
  pointerId = undefined;
  draft = undefined;
  if (layer.value?.hasPointerCapture(event.pointerId)) layer.value.releasePointerCapture(event.pointerId);
  if ((stroke.tool === 'rectangle' || stroke.tool === 'circle') &&
    (stroke.points[0].x === stroke.points[1]?.x || stroke.points[0].y === stroke.points[1]?.y)) {
    redraw();
    return;
  }
  commit(stroke);
}

function cancelStroke(event: PointerEvent) {
  if (event.pointerId !== pointerId) return;
  draft = undefined;
  pointerId = undefined;
  redraw();
}

function textKey(event: KeyboardEvent) {
  if (event.isComposing) return;
  if (event.key === 'Escape') textDraft.value = undefined;
  if (event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); commitText(); }
}

async function saveMark() {
  if (busy.value || !source.value || !layer.value) return;
  commitText();
  if (!hasDrawing.value) return;
  busy.value = true;
  error.value = '';
  try {
    const canvas = document.createElement('canvas');
    canvas.width = layer.value.width;
    canvas.height = layer.value.height;
    const context = canvas.getContext('2d');
    if (!context) throw new Error('无法创建标记图片。');
    context.drawImage(source.value, 0, 0);
    context.drawImage(layer.value, 0, 0);
    const blob = await new Promise<Blob>((resolve, reject) => canvas.toBlob(
      value => value ? resolve(value) : reject(new Error('图片编码失败。')), 'image/png'));
    await props.save(new File([blob], `${props.name.slice(0, 170)} - 标记.png`, { type: 'image/png' }));
    emit('close');
  } catch (reason) { error.value = reason instanceof Error ? reason.message : '标记保存失败。'; }
  finally { busy.value = false; }
}
</script>

<template>
  <div class="toon-asset-backdrop" role="dialog" aria-modal="true" aria-label="图片标记"
    @keydown.stop @keydown.esc.prevent="!busy && $emit('close')" @contextmenu.prevent>
    <div class="toon-mark-editor">
      <header class="toon-mark-toolbar">
        <button type="button" title="关闭标记" aria-label="关闭标记" :disabled="busy" @click="$emit('close')"><IconX :size="17" /> 标记</button>
        <button v-for="([icon, label], key) in tools" :key="key" type="button" :title="label" :aria-label="label"
          :disabled="!ready || busy" :aria-pressed="tool === key" @click="tool = key; if (tool === 'text' && size < 12) size = 12"><component :is="icon" :size="17" /></button>
        <input v-model="color" type="color" aria-label="标记颜色" title="标记颜色" :disabled="busy" />
        <label>{{ tool === 'text' ? '字号' : '粗细' }}<input v-model.number="size" type="range" :min="tool === 'text' ? 12 : 2" max="60" aria-label="标记尺寸" :disabled="busy" /></label>
        <button type="button" title="撤销标记" aria-label="撤销标记" :disabled="busy || !count" @click="count--; redraw()"><IconArrowBackUp :size="17" /></button>
        <button type="button" title="恢复标记" aria-label="恢复标记" :disabled="busy || count === historyLength" @click="count++; redraw()"><IconArrowForwardUp :size="17" /></button>
        <button type="button" title="清空标记" aria-label="清空标记" :disabled="busy || !hasDrawing" @click="commit({ tool: 'clear', color: '', size: 0, points: [] })"><IconTrash :size="17" /></button>
        <button type="button" :disabled="busy || (!hasDrawing && !textDraft?.text.trim())" @click="saveMark">{{ busy ? '保存中…' : '保存' }}</button>
      </header>
      <div class="toon-mark-image" :class="{ 'toon-mark-text': tool === 'text' }">
        <img ref="source" crossorigin="anonymous" :src="src" :alt="name" draggable="false" @load="loaded" @error="error = '无法读取图片进行标记。'" />
        <canvas v-show="ready" ref="layer" aria-label="图片标记画布" @pointerdown.prevent="startStroke"
          @pointermove="moveStroke" @pointerup="finishStroke" @pointercancel="cancelStroke" @lostpointercapture="cancelStroke" />
        <textarea v-if="textDraft" ref="textInput" v-model="textDraft.text" :style="textStyle"
          :rows="Math.max(1, textDraft.text.split('\n').length)" aria-label="标记文字" placeholder="输入文字"
          @keydown.stop="textKey" @blur="commitText" />
      </div>
      <p v-if="error" class="toon-chain-warning" role="alert">{{ error }}</p>
    </div>
  </div>
</template>
