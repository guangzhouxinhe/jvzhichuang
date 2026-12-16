// Build the dialogue UI against the deployed storyboard runtime, not the unrelated upload changes.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { Script } from 'node:vm';

const [baseline, output] = process.argv.slice(2);
const digest = data => createHash('sha256').update(data).digest('hex');
const assets = [];
mkdirSync(output, { recursive: true });
function build(old, expected, transform) {
  const source = readFileSync(join(baseline, old), 'utf8');
  assert.equal(digest(source), expected, old);
  const result = transform(source);
  assert.notEqual(result, source);
  if (old.endsWith('.js')) new Script(result);
  const sha = digest(result);
  const name = old.replace(/\.[0-9a-f]{8}\./, `.${sha.slice(0, 8)}.`);
  writeFileSync(join(output, name), result);
  assets.push({ old, name, original: expected, sha });
  return sha.slice(0, 8);
}
function once(source, target, replacement) {
  assert.equal(source.split(target).length, 2, target);
  return source.replace(target, () => replacement);
}
const stem = 'p__projects__production-workbench__storyboard.';
const compiled = ext => readFileSync(join(import.meta.dirname, '../frontend/dist', stem + ext), 'utf8');
const js = compiled('5b92cb81.async.js');
const css = compiled('eedd27cb.chunk.css');
assert.equal(digest(js), '4b989357c0dec5bd4560a92f85874ac33901acdac2d022a999767094a6adf9e1');
assert.equal(digest(css), '2ba27879e18bbe1a524f64b03b46af274dde718da601e7758edfa65ac0ad072f');
const style = css.match(/\.storyboard-dialogue-count[^{]*\{[^}]+\}/g);
assert.equal(style.length, 2);
const styleId = build(stem + '34e5a59b.chunk.css', '34e5a59bb299f84845ccc25fff3c6aeb0ab767a81a7d82af42dc5f805ed48b6f',
  base => base + '\n' + style.join(''));
// The two pinned compiler outputs share React's `e` runtime but use different local names.
const span = js.match(/\(0,e\.jsxs\)\("span",\{className:"storyboard-dialogue-count".*?\]\}\)/)[0];
const count = js.match(/M=Array\.from\(ce\.replace\(.*?\)\)\.length/)[0];
const constants = js.match(/di=6,ci=300/)[0];
const scriptId = build(stem + '4095a147.async.js', '13eee834b1b76532835b88f5875b4cd7e8d32931ea857697860b11b0f4be6d72', base => {
  const end = 'rows:4,value:le,onChange:function(ce){return d(ce.target.value)}})';
  return once(base, end, `${end},(function(ce){const ${constants},${count};return ${span}})(le)`);
});
build('umi.676d1947.js', '676d1947b115b8c8ce84f9246808db4361a8e487893b992dab090243afbe192e',
  base => once(once(base, '3744:"4095a147"', `3744:"${scriptId}"`), '3744:"34e5a59b"', `3744:"${styleId}"`));
build('preload_helper.0536a1d8.js', '0536a1d8c2acec8f69b6091d122c098382e780363c0faf78de12af1c7a1a1ef0',
  base => once(once(base, stem + '4095a147.', stem + scriptId + '.'), stem + '57cdd34e.', stem + styleId + '.'));
writeFileSync(join(output, 'manifest.json'), JSON.stringify(assets, null, 2));
