import { createHash } from 'node:crypto';
import { cpSync, existsSync, mkdirSync, readFileSync, readdirSync, symlinkSync, writeFileSync } from 'node:fs';
import { join, relative, resolve } from 'node:path';

const root = resolve(import.meta.dirname, '..');
const baseline = join(root, '.temp/reference-release-20261202/frontend-candidate');
const target = join(root, '.temp/reference-ui-release-20261202/frontend');
const original = JSON.parse(readFileSync(join(baseline, 'manifest.json'), 'utf8'));
const changed = ['MaterialPromptEditor.tsx', 'PromptToolForm.tsx', 'prompt-tools.css']
  .map(name => `src/pages/projects/production-workbench/${name}`);
const hash = file => createHash('sha256').update(readFileSync(file)).digest('hex');
if (process.argv[2] === 'stage') {
  if (existsSync(target)) throw new Error('Candidate already exists');
  for (const [name, expected] of Object.entries(original.sources)) {
    if (hash(join(baseline, name)) !== expected) throw new Error(`Frozen source changed: ${name}`);
  }
  mkdirSync(target, { recursive: true });
  for (const name of Object.keys(original.sources)) {
    const destination = join(target, name);
    mkdirSync(resolve(destination, '..'), { recursive: true });
    cpSync(join(baseline, name), destination);
  }
  for (const name of changed) cpSync(join(root, 'frontend', name), join(target, name));
  cpSync(join(root, 'frontend/src/pages/projects/production-workbench/MaterialPromptEditor.test.tsx'),
    join(target, 'src/pages/projects/production-workbench/MaterialPromptEditor.test.tsx'));
  symlinkSync(join(root, 'frontend/node_modules'), join(target, 'node_modules'), 'junction');
  console.log(target);
} else if (process.argv[2] === 'manifest') {
  const sources = Object.fromEntries(Object.keys(original.sources).map(name => [name, hash(join(target, name))]));
  const actualChanges = Object.keys(sources).filter(name => sources[name] !== original.sources[name]).sort();
  const expectedChanges = [...changed, 'src/pages/projects/production-workbench/MaterialPromptEditor.test.tsx'].sort();
  if (JSON.stringify(actualChanges) !== JSON.stringify(expectedChanges)) throw new Error('Unexpected source scope');
  const files = {};
  function walk(directory) {
    for (const entry of readdirSync(directory, { withFileTypes: true })) {
      const file = join(directory, entry.name);
      if (entry.isDirectory()) walk(file);
      else {
        files[relative(join(target, 'dist'), file).replaceAll('\\', '/')] = hash(file);
        if (file.endsWith('.js') && readFileSync(file, 'utf8').includes('prompt-optimization'))
          throw new Error('Unreleased optimizer present');
      }
    }
  }
  walk(join(target, 'dist'));
  if (!files['index.html']) throw new Error('No build output');
  writeFileSync(join(target, 'manifest.json'), JSON.stringify({
    baselineIndex: original.files['index.html'], changed: actualChanges, sources, files,
    scope: 'Reference UI only; unchanged deployed backend and database',
  }, null, 2));
  console.log(JSON.stringify({ changed: actualChanges, files: Object.keys(files).length, index: files['index.html'] }));
} else throw new Error('Use stage or manifest');
