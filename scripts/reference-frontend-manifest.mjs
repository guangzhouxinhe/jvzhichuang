import { createHash } from 'node:crypto';
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { join, relative, resolve } from 'node:path';

const root = resolve(import.meta.dirname, '..');
const stage = join(root, '.temp/reference-release-20261202/frontend-candidate');
const hash = path => createHash('sha256').update(readFileSync(path)).digest('hex');
const before = JSON.parse(readFileSync(join(stage, 'source-before-scope.json'), 'utf8'));
const sources = Object.fromEntries(Object.keys(before).map(name => [name, hash(join(stage, name))]));
const scopedChanges = Object.keys(before).filter(name => before[name] !== sources[name]);
const expected = [
  'src/pages/projects/production-workbench/StoryboardCard.tsx',
  'src/pages/projects/production-workbench/storyboard-card-context.tsx',
  'tailwind.css',
];
if (JSON.stringify(scopedChanges.sort()) !== JSON.stringify(expected.sort())) throw new Error('Unexpected staged source changes');
const files = {};
function walk(directory) {
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) walk(path);
    else {
      files[relative(join(stage, 'dist'), path).replaceAll('\\', '/')] = hash(path);
      if (path.endsWith('.js') && readFileSync(path, 'utf8').includes('prompt-optimization'))
        throw new Error('Unreleased prompt optimization leaked into candidate');
    }
  }
}
walk(join(stage, 'dist'));
const tests = JSON.parse(readFileSync(join(stage, '../frontend-tests.json'), 'utf8'));
if (!tests.success || tests.numFailedTests !== 0 || tests.numTotalTests !== 283) throw new Error('Frontend tests not accepted');
const manifest = { provenance: 'Frozen current frontend inputs; pending optimization UI excluded; native CSS scan restricted to src',
  sourceChanges: scopedChanges, sources, files, tests: { total: tests.numTotalTests, failed: tests.numFailedTests },
  buildEnvironment: { NODE_OPTIONS: '--max-old-space-size=1536', RAYON_NUM_THREADS: '2' } };
writeFileSync(join(stage, 'manifest.json'), JSON.stringify(manifest, null, 2));
console.log(JSON.stringify({files: Object.keys(files).length, sources: Object.keys(sources).length,
  tests: tests.numTotalTests, indexSha256: files['index.html']}));
