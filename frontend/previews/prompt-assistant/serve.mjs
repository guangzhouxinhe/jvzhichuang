import { build } from 'esbuild';
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
const root = path.dirname(fileURLToPath(import.meta.url));
const result = await build({ entryPoints: [path.join(root, 'main.tsx')], bundle: true, write: false, outdir: root, entryNames: 'app', jsx: 'automatic', define: { 'process.env.NODE_ENV': '"development"' } });
const files = new Map(result.outputFiles.map(file => [`/${path.basename(file.path)}`, file.contents]));
files.set('/', await readFile(path.join(root, 'index.html')));
const server = createServer((req, res) => {
  const body = files.get(req.url);
  if (!body) { res.writeHead(404); res.end(); return; }
  res.setHeader('Content-Type', req.url.endsWith('.js') ? 'text/javascript; charset=utf-8' : req.url.endsWith('.css') ? 'text/css; charset=utf-8' : 'text/html; charset=utf-8');
  res.end(body);
});
server.listen(0, '127.0.0.1', () => console.log(`PREVIEW_URL=http://127.0.0.1:${server.address().port}`));
