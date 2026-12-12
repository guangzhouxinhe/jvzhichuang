import { createHash } from 'node:crypto';
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { join, relative, resolve } from 'node:path';
import assert from 'node:assert/strict';

const root = resolve(import.meta.dirname, '..');
const stage = join(root, '.temp/insertion-release');
const sha = path => createHash('sha256').update(readFileSync(path)).digest('hex');
const files = {};
const dist = join(stage, 'frontend/dist');
function walk(directory) {
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) walk(path);
    else files[relative(dist, path).replaceAll('\\', '/')] = sha(path);
  }
}
walk(dist);
const backend = JSON.parse(readFileSync(join(stage, 'backend/manifest.json'), 'utf8'));
assert.equal(sha(join(stage, 'backend/insertion-candidate.jar')), backend.candidateSha256);
assert(files['index.html']);
const page = 'src/pages/projects/production-workbench/';
for (const name of ['useDismissedVideoFailure.ts', 'StoryboardVideoFailure.tsx', 'StoryboardVideoFailure.module.css']) {
  assert.equal(sha(join(stage, 'frontend', page, name)),
    sha(join(root, '.temp/failure-memory-release/frontend', page, name)));
}
writeFileSync(join(stage, 'release-manifest.json'), JSON.stringify({
  status: 'LOCAL_CANDIDATE_NOT_DEPLOYED',
  baselineRelease: '/opt/antv/releases/references-ui-20261202',
  baselineBackendSha256: backend.baselineSha256,
  backendSha256: backend.candidateSha256,
  frontendFiles: files,
  migration: 'V191__storyboard_insertion_requests.sql',
  rollback: 'Restore previous release link and restart backend; retain V191 table and user-created rows.',
  exclusions: ['PromptAssistant', 'Unrelated working-tree changes'],
}, null, 2));
console.log(JSON.stringify({ frontendFiles: Object.keys(files).length, backendSha256: backend.candidateSha256 }));
