import { createRequire } from 'node:module';
import { mkdirSync, writeFileSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import http from 'node:http';
const root = resolve(import.meta.dirname, '..');
const require = createRequire(resolve(root, 'frontend/package.json'));
const { build } = require('esbuild');
const out = resolve(root, '.temp/storyboard-insertion-preview');
mkdirSync(out, { recursive: true });
await build({ entryPoints: [resolve(root, 'frontend/tests/storyboard-insertion-preview.tsx')],
  bundle: true, outfile: resolve(out, 'app.js'), jsx: 'automatic',
  define: { 'process.env.NODE_ENV': '"development"' } });
writeFileSync(resolve(out, 'index.html'), '<!doctype html><html lang="zh"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><style>body{margin:0;font:14px "Microsoft YaHei",sans-serif;color:#292b3d}</style><div id="root"></div><script src="/app.js"></script></html>');
http.createServer((req, res) => {
  const name = req.url === '/app.js' ? 'app.js' : 'index.html';
  res.setHeader('Content-Type', name.endsWith('.js') ? 'application/javascript' : 'text/html; charset=utf-8');
  res.end(readFileSync(resolve(out, name)));
}).listen(18237, '127.0.0.1', () => console.log('PREVIEW http://127.0.0.1:18237'));
