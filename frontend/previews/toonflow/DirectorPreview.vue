<script setup>
import { onMounted, onUnmounted, shallowRef, ref } from 'vue';
import SceneStudio from './vendor/truman/sceneStudio.vue';
import { createSceneDocument, createSceneObject } from './vendor/truman/sceneDocument';
import { createSceneCamera } from './vendor/truman/cameraDocument';
import { getSceneLife } from './vendor/truman/lifeDocument';
import { getSceneTime } from './vendor/truman/worldTime';
import { readLocal, writeLocal } from './demo-state.mjs';

const props = defineProps({ shot: { type: Object, required: true }, number: Number, captureReference: Function });
const emit = defineEmits(['back']);
const shotId = props.shot.id;
const key = `scene.${shotId}`;
const status = ref('分镜 ' + props.number + ' · 本地预演');
const error = ref('');
const person = { id: 'demo-person', name: '骨骼人物', category: '基础', itemType: '人物', kind: 'primitive', shape: 'riggedPerson' };
const block = { id: 'demo-block', name: '长方体', category: '基础', kind: 'primitive', shape: 'cuboid' };

function defaultScene() {
  const actor = createSceneObject(person, { x: -2.4, y: 0, z: 0.7 });
  actor.name = '林夏';
  const partner = createSceneObject(person, { x: 1.4, y: 0, z: -0.3 });
  partner.name = '陈舟';
  const prop = createSceneObject(block, { x: 1.7, y: 0, z: 1.7 });
  prop.name = '行李';
  prop.scale = { x: 0.26, y: 0.46, z: 0.34 };
  const backdrop = createSceneObject(block, { x: 0, y: 0, z: -3.6 });
  backdrop.name = '背景墙';
  backdrop.scale = { x: 5, y: 1.35, z: 0.08 };
  const view = { position: { x: 6.3, y: 3.8, z: 7.5 }, target: { x: 0, y: 0.9, z: 0 } };
  const frame = { position: { x: 2.8, y: 1.65, z: 6.7 }, target: { x: -0.3, y: 0.96, z: 0 }, focalLength: 30 };
  const start = 9 * 3600;
  return {
    ...createSceneDocument(), view, gridVisible: true,
    objects: [actor, partner, prop, backdrop], film: { format: '9:16' },
    cameras: [{ ...createSceneCamera('demo-camera', '机位 1', frame), shots: [{ id: 'demo-take', start: 0, end: props.shot.duration, frame }] }],
    life: { ...getSceneLife(), enabled: true, time: start, tracks: [{ id: 'demo-walk', objectId: actor.id, name: '林夏 · 进场', startAt: start, points: [[-2.4, 0, 0.7], [-0.5, 0, 0.1]], mode: 'path', speed: 0.8 }] },
    time: { ...getSceneTime({}), hour: 9, paused: true },
  };
}
const stored = readLocal(key, null);
const scene = shallowRef(stored?.time && 'day' in stored.time ? { ...stored, time: defaultScene().time } : stored ?? defaultScene());
onMounted(() => document.documentElement.classList.add('dark'));
onUnmounted(() => document.documentElement.classList.remove('dark'));

function save() {
  try { writeLocal(key, scene.value); error.value = ''; status.value = `分镜 ${props.number} · 已保存到本地`; }
  catch { error.value = '浏览器存储不足，场景尚未保存。'; }
}
function update(value) {
  scene.value = value;
  save();
}
function close() { save(); emit('back'); }
const prepareAsset = async (asset) => asset;
async function loadModel() { throw new Error('本地验收版只提供内置素材。'); }
const capture = (blob) => props.captureReference(shotId, blob);
</script>

<template>
  <div class="director-preview">
    <SceneStudio :model-value="scene" :load-model="loadModel" :prepare-asset="prepareAsset"
      :capture-reference="capture" :status-message="status" :error="error" :upstream-text="shot.script"
      @update:model-value="update" @save="save" @close="close" />
  </div>
</template>
