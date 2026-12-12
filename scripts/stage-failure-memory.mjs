import { cpSync, mkdirSync, readFileSync, writeFileSync, symlinkSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { resolve, dirname } from 'node:path';
const root = resolve(import.meta.dirname, '..');
const base = resolve(root, '.temp/reference-ui-release-20261202/frontend');
const out = resolve(root, '.temp/failure-memory-release/frontend');
const manifest = JSON.parse(readFileSync(resolve(base, 'manifest.json')));
mkdirSync(out, { recursive: true });
for (const [name, hash] of Object.entries(manifest.sources)) {
  const data = readFileSync(resolve(base, name));
  if (createHash('sha256').update(data).digest('hex') !== hash) throw Error(name);
  mkdirSync(dirname(resolve(out, name)), { recursive: true });
  writeFileSync(resolve(out, name), data);
}
const prefix = 'src/pages/projects/production-workbench/';
for (const name of ['useDismissedVideoFailure.ts', 'useDismissedVideoFailure.test.ts', 'StoryboardVideoFailure.tsx', 'StoryboardVideoFailure.module.css', 'StoryboardVideoFailure.test.tsx']) {
  cpSync(resolve(root, 'frontend', prefix, name), resolve(out, prefix, name));
}
const file = resolve(out, prefix, 'StoryboardCard.tsx');
let text = readFileSync(file, 'utf8');
function replace(old, next) {
  if (text.split(old).length !== 2) throw Error('Ambiguous patch: ' + old);
  text = text.replace(old, next);
}
replace("import { useEffect, useMemo, useRef, useState } from 'react';", "import { useEffect, useMemo, useRef, useState } from 'react';\nimport { useModel } from '@umijs/max';\nimport useDismissedVideoFailure from './useDismissedVideoFailure';");
replace('  const [dismissedVideoErrorTaskId, setDismissedVideoErrorTaskId] =\n    useState<number>();', "  const { initialState } = useModel('@@initialState');\n  const { dismissed: videoErrorDismissed, dismiss: dismissVideoError } =\n    useDismissedVideoFailure(initialState?.currentUser?.userid, initialState?.currentTenantId, projectId, videoTask?.id);");
replace('videoTask?.id === dismissedVideoErrorTaskId ? undefined : videoError', 'videoErrorDismissed ? undefined : videoError');
replace('onClose={() => setDismissedVideoErrorTaskId(videoTask.id)}', 'onClose={dismissVideoError}');
writeFileSync(file, text);
symlinkSync(resolve(root, 'frontend/node_modules'), resolve(out, 'node_modules'), 'junction');
console.log(out);
