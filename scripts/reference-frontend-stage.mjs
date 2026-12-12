import { cpSync, existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { join, relative, resolve } from 'node:path';

const root = resolve(import.meta.dirname, '..');
const source = join(root, 'frontend');
const output = join(root, '.temp/reference-release-20261202/frontend-candidate');
if (existsSync(output)) throw new Error('Refusing to overwrite an existing frontend candidate');
mkdirSync(output);
const excluded = new Set(['.umi', '.umi-production', '.umi-test', 'node_modules', 'dist', '.git']);
for (const name of ['src', 'config', 'public', 'tests', 'package.json', 'package-lock.json',
  'biome.json', 'tsconfig.json', 'vitest.config.ts', '.npmrc', 'tailwind.config.js', 'tailwind.css']) {
  cpSync(join(source, name), join(output, name), {
    recursive: true,
    filter: path => !relative(source, path).split(/[\\/]/).some(part => excluded.has(part)),
  });
}
const hashes = {};
function walk(directory) {
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) walk(path);
    else hashes[relative(output, path).replaceAll('\\', '/')] = createHash('sha256').update(readFileSync(path)).digest('hex');
  }
}
walk(output);
writeFileSync(join(output, 'source-before-scope.json'), JSON.stringify(hashes, null, 2));
console.log(output);
