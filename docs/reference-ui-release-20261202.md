# Reference UI Release - 2026-12-02

## Scope
- User approved the local preview and explicitly authorized production deployment.
- Updated only MaterialPromptEditor.tsx, PromptToolForm.tsx and prompt-tools.css, plus the editor regression test.
- Candidate was built from the frozen source manifest of the deployed reference release. Unrelated local changes, including the pending prompt optimizer, were excluded.
- No backend changes, migrations, session revocation, task submission or backend restart.

## Release
- Current: `/opt/antv/releases/references-ui-20261202`
- Previous release retained intact: `/opt/antv/releases/references-20261202-43538b36`
- Server manifest/result/script: `/opt/antv/reference-ui-release-20261202/`
- Local frozen candidate: `.temp/reference-ui-release-20261202/frontend`
- Archive SHA256: `6974f941464770841d51676fe3a69747eac16d0d57497271e751d057d56d6195`
- Index SHA256: `83bf28bfc437bdea2e5ff5619801d9f3e53a198a885a964a853b8b2dad4f6992`
- Main script: `umi.d9ad2214.js`
- Backend SHA256 unchanged: `43538b3682c62bbebd212404747ff1cc0ac9ec18660a1182fc2952fea0fdf0de`
- Backend PID unchanged: `3633225`; health `UP`.

## Verification
- Frozen candidate build succeeded; 7 related test files / 240 tests passed.
- Manifest verified 738 baseline inputs; differences limited to three UI files and one test. 177 build artifacts recorded.
- Browser component preview passed at 1440, 390 and 375px: duration/dialogue save, cancel/Escape, caret focus, nested voice modal Escape, stable editor height and viewport-bottom collision handling.
- Server preflight verified baseline hashes, archive hash, every staged frontend hash and nginx configuration.
- Public index, main JS, storyboard JS and storyboard CSS hashes match the manifest.
- Public login page returned 200; password input rendered; zero browser page errors. Screenshot: `.temp/reference-ui-release-20261202/production-login.png`.
- No authenticated production business save or paid-generation test was performed.

## Rollback
The previous release is retained and uses the exact same backend and document protocol as this UI release. After confirming no subsequent deployment has occurred, an authorized rollback can atomically repoint `/opt/antv/current` to the previous release. Do not select older pre-reference backend releases or restore the database. Existing browser tabs should refresh after either cutover or rollback.
