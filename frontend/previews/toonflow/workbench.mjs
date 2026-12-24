import { createApp, h, shallowReactive } from 'vue';
import 'element-plus/dist/index.css';
import 'element-plus/theme-chalk/dark/css-vars.css';
import EpisodeCanvas from './EpisodeCanvas.vue';
import { createSceneDocument } from './vendor/truman/sceneDocument';
import './editors.css';

export async function mountEditor(target, mode, options) {
  const props = shallowReactive(options);
  let render;
  if (mode === 'free') {
    const { default: Board } = await import('./free/Board.vue');
    render = () => h(Board, props);
  } else if (mode === 'canvas') {
    const original = options.layout ?? {};
    // Earlier chain canvases saved to the top level. Keep those positions in the new view.
    const hasChainPositions = Object.keys(original.positions ?? {}).some(id => id.startsWith('inputs-'));
    const canvas = shallowReactive({ chain: Boolean(options.chain), document: original,
      chainLayout: original.chainLayout ?? (hasChainPositions ? original : {}) });
    render = () => h(EpisodeCanvas, {
      ...props, integrated: true, chain: canvas.chain, key: canvas.chain ? 'chain' : 'original',
      layout: canvas.chain ? canvas.chainLayout : canvas.document,
      onToggleView: options.chain ? () => { canvas.chain = !canvas.chain; } : undefined,
      onLayout: (layout) => {
        if (canvas.chain) canvas.chainLayout = layout;
        else canvas.document = { ...canvas.document, ...layout };
        props.onLayout({ ...canvas.document, chainLayout: canvas.chainLayout });
      },
    });
  } else {
    const [{ default: SceneStudio }, { parseSceneDocument }] = await Promise.all([
      import('./vendor/truman/sceneStudio.vue'), import('./vendor/truman/sceneValidation'),
    ]);
    const scene = shallowReactive({ value: options.document ? parseSceneDocument(options.document) : {
      ...createSceneDocument(), film: { format: ['16:9', '2.39:1', '1.85:1', '4:3', '9:16'].includes(options.format) ? options.format : '16:9' },
    } });
    render = () => h(SceneStudio, {
      modelValue: scene.value,
      'onUpdate:modelValue': (value) => { scene.value = value; props.onDocument(value); },
      prepareAsset: async (asset) => asset,
      loadModel: async () => { throw new Error('当前仅支持内置 3D 素材'); },
      upstreamText: options.script,
      captureReference: options.onCapture,
      statusMessage: props.statusMessage,
      error: props.error,
      deferClose: true,
      onClose: props.onBack,
      onSave: props.onSave,
    });
  }
  const root = target.ownerDocument.createElement('div');
  root.className = 'toonflow-vue-root dark';
  const app = createApp({ render });
  app.provide('toonflowPopperTarget', root);
  target.append(root);
  app.mount(root);
  return { update: (next) => Object.assign(props, next), unmount: () => { app.unmount(); root.remove(); } };
}
