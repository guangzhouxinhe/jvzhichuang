import { build } from 'esbuild';
import { copyFile, cp, mkdir } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

// Build a double-clickable preview, independent of the Umi app and its APIs.
const root = dirname(fileURLToPath(import.meta.url));
const outdir = resolve(process.argv[2] || `${root}/dist`);
await mkdir(outdir, { recursive: true });
await Promise.all([
  build({
    entryPoints: [`${root}/main.tsx`],
    bundle: true,
    minify: true,
    jsx: 'automatic',
    outdir,
    define: { 'process.env.NODE_ENV': '"production"' },
  }),
  copyFile(`${root}/index.html`, `${outdir}/index.html`),
  copyFile(`${root}/style.css`, `${outdir}/style.css`),
  copyFile(`${root}/studio.css`, `${outdir}/studio.css`),
  copyFile(`${root}/library.css`, `${outdir}/library.css`),
  ...[2,18,19,23,26,28,39,43].map(n => copyFile(`${root}/../../public/story-flow/poster-${n}.webp`, `${outdir}/poster-${n}.webp`)),
  copyFile(`${root}/../../public/juxiaozhu-mark.png`, `${outdir}/logo.png`),
  copyFile(`${root}/../../public/story-flow/wave.webp`, `${outdir}/wave.webp`),
  copyFile(`${root}/../../public/story-flow/credits.txt`, `${outdir}/credits.txt`),
  cp(`${root}/media`, `${outdir}/media`, { recursive: true }),
]);
console.log(`${outdir}/index.html`);
