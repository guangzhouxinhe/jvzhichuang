import { cpSync, existsSync, mkdirSync, readFileSync, writeFileSync, symlinkSync } from 'node:fs';
import { resolve, join, relative } from 'node:path';
import assert from 'node:assert/strict';

const root = resolve(import.meta.dirname, '..');
const baseline = join(root, '.temp/failure-memory-release/frontend');
const output = join(root, '.temp/insertion-release/frontend');
assert(!existsSync(output), 'Candidate already exists');
mkdirSync(output, { recursive: true });
const excluded = new Set(['node_modules', 'dist', '.umi', '.umi-production', '.umi-test', '.git']);
cpSync(baseline, output, { recursive: true,
  filter: path => !relative(baseline, path).split(/[\\/]/).some(part => excluded.has(part)) });
const page = 'src/pages/projects/production-workbench/';
for (const name of ['storyboard.tsx', 'service.ts', 'StoryboardInsertActions.tsx']) {
  cpSync(join(root, 'frontend', page, name), join(output, page, name));
}
function replace(file, before, after) {
  const path = join(output, page, file);
  const text = readFileSync(path, 'utf8');
  assert.equal(text.split(before).length, 2, `Ambiguous patch: ${file}`);
  writeFileSync(path, text.replace(before, after));
}
replace('StoryboardCard.tsx', '  PlusOutlined,\n', '');
replace('StoryboardCard.tsx', "import VideoContinuationControl from './VideoContinuationControl';",
  "import VideoContinuationControl from './VideoContinuationControl';\nimport StoryboardInsertActions from './StoryboardInsertActions';");
const card = readFileSync(join(output, page, 'StoryboardCard.tsx'), 'utf8');
const start = card.indexOf('          <Button\n            type="text"\n            size="small"\n            icon={<PlusOutlined />}');
const end = card.indexOf('          <Button', start + 20);
const after = card.indexOf('          <Button', end + 20);
assert(start > 0 && end > start && after > end);
assert(card.slice(start, after).includes('aria-label="复制分镜"'));
writeFileSync(join(output, page, 'StoryboardCard.tsx'), card.slice(0, start)
  + '          <StoryboardInsertActions add={add} copy={copy} disabled={!canCaptureVideo} />\n' + card.slice(after));
replace('storyboard-card-context.tsx',
  'add: (shot: StoryboardShot) => void; copy: (shot: StoryboardShot) => void;',
  "add: (shot: StoryboardShot, position: 'BEFORE' | 'AFTER') => Promise<void>; copy: (shot: StoryboardShot, position: 'BEFORE' | 'AFTER') => Promise<void>;");
for (const action of ['add', 'copy']) replace('storyboard-card-context.tsx',
  `${action}: () => scope.current.actions.${action}(shotFor(scope, id)),`,
  `${action}: (position: 'BEFORE' | 'AFTER') => scope.current.actions.${action}(shotFor(scope, id), position),`);
assert(!readFileSync(join(output, page, 'StoryboardCard.tsx'), 'utf8').includes('PromptAssistant'));
assert(!readFileSync(join(output, page, 'storyboard-card-context.tsx'), 'utf8').includes('PromptAssistant'));
symlinkSync(join(root, 'frontend/node_modules'), join(output, 'node_modules'), 'junction');
console.log(output);
