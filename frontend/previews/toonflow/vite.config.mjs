import { fileURLToPath } from 'node:url';
import vue from '@vitejs/plugin-vue';
import { defineConfig } from 'vite';

const local = (name) => fileURLToPath(new URL(name, import.meta.url));
const scope = ':where(.toonflow-vue-root)';
const scopeEditorStyles = {
  postcssPlugin: 'scope-toonflow-editor',
  Once(root) {
    root.walkRules((rule) => {
      for (let parent = rule.parent; parent; parent = parent.parent) {
        if (parent.type === 'atrule' && /keyframes$/.test(parent.name)) return;
      }
      rule.selectors = rule.selectors.map((selector) => {
        if (selector.startsWith(':root')) return scope + selector.slice(5);
        if (selector.startsWith('html.dark')) return `${scope}.dark${selector.slice(9)}`;
        if (selector.startsWith('.dark ')) return `${scope}.dark${selector.slice(5)}`;
        return `${scope} ${selector}`;
      });
    });
  },
};

export default defineConfig(({ mode }) => ({
  plugins: [vue()],
  // The host loads this library directly in the browser without a Node process global.
  ...(mode === 'workbench' ? { base: '/toonflow-editors/', define: { 'process.env.NODE_ENV': JSON.stringify('production') }, css: { postcss: { plugins: [scopeEditorStyles] } }, build: {
    outDir: '../../public/toonflow-editors', emptyOutDir: true, cssCodeSplit: false,
    lib: { entry: local('./workbench.mjs'), formats: ['es'], fileName: () => 'editor.js', cssFileName: 'editor' },
  } } : {}),
  resolve: {
    alias: {
      '@toonflow/i18n/vue': local('./preview-i18n.mjs'),
      '@toonflow/nodes-scaffold/runtime': local('./preview-runtime.mjs'),
      '@toonflow/node-shared/modelLabel': local('./PreviewModelLabel.vue'),
    },
  },
  server: { fs: { strict: true, allow: [local('./')] } },
}));
