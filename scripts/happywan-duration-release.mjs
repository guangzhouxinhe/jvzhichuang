// Build against the pinned production runtime, including the later storyboard edit-version release.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { Script } from 'node:vm';

const [base, out] = process.argv.slice(2);
const digest = data => createHash('sha256').update(data).digest('hex');
const files = [];
mkdirSync(out, { recursive: true });
function once(text, key, value) {
  assert.equal(text.split(key).length, 2, key);
  return text.replace(key, () => value);
}
function build(old, original, transform) {
  const text = readFileSync(join(base, old), 'utf8');
  assert.equal(digest(text), original);
  const result = transform(text);
  if (old.endsWith('.js')) new Script(result);
  const sha = digest(result);
  const name = old.replace(/\.[0-9a-f]{8}\./, `.${sha.slice(0, 8)}.`);
  writeFileSync(join(out, name), result);
  files.push({ old, original, name, sha });
  return name;
}
const source = name => readFileSync(join(import.meta.dirname, '../frontend/src/pages/free-creation', name), 'utf8');
const initial = source('draft.ts').match(/durationSeconds: (model\.duration\.default \?\? model\.duration\.min)/)[1];
const condition = source('service.ts').match(/if \((typeof initial === 'number' && Number\.isInteger\(initial\).*?)\) \{/)[1];
const valid = condition.replaceAll('initial', 'C.duration.default').replaceAll(' min', ' P').replaceAll(' max', ' G');
const chunk = build('4136.1647e566.async.js', '8349bd05f8c3845169ba5c341637dbc1f6e43dfbed418fe807dd73f19f0928e5', text =>
  once(once(text, 'n.duration={min:P,max:G},', `n.duration={min:P,max:G},(${valid})&&(n.duration.default=C.duration.default),`),
    'durationSeconds:t.duration.min', `durationSeconds:${initial.replaceAll('model.', 't.').replace(' ?? ', '!==void 0?t.duration.default:')}`));
const umi = build('umi.c6bc87fb.js', 'c6bc87fbaeb9022ebc6ede5d8c6c1233713755ef30f4f2b9404dfd7f5e94abcc', text =>
  once(text, '4136:"1647e566"', `4136:"${chunk.split('.')[1]}"`));
const preload = build('preload_helper.41dc4e0f.js', '41dc4e0fa8fb8718e979bab2f1025f4cb515e44bc610c4a7caf60d1151616113', text =>
  once(text, '4136.1647e566.async.js', chunk));
build('index.html', 'cbe65782c459d237b7e2ec81fa1707bc35158621ed14fe5485d512a62bc3a4be', text =>
  once(once(text, 'umi.c6bc87fb.js', umi), 'preload_helper.41dc4e0f.js', preload));
build('asset-manifest.json', '5e5be7f9d21d2d3e0b6da043ca1ffbe16c7a7fded588ea64d9a62b2ff80f0ff0', text =>
  files.slice(0, 3).reduce((s, f) => s.replaceAll(f.old, f.name), text));
writeFileSync(join(out, 'manifest.json'), JSON.stringify(files));
