# Skill mapping and editor changes (2026-12-06)

## Production baseline backup

- Active release captured before edits: `/opt/antv/releases/image-timeout-180s-20261206`.
- Server snapshot: `/opt/antv/backups/git-skill-baseline-20261206`.
- Independent local Git repository: `.temp/skill-production-git-backup-20261206`.
- Backup commit: `516845cb6ef65aceee21449a33acb56b85292f49`.
- Contains the deployed backend JAR, frontend archive, external Skill files, relevant tenant Skill table dump, release path and SHA-256 manifest.
- This is a deployed-artifact backup, not reconstructed source history. It contains tenant data; keep private and do not push to a remote repository.

## Scope

- Append `short-drama-storyboard-save-contract` or `short-drama-asset-save-contract` to newly prepared runtime Skill snapshots according to Agent type; deduplicate the corresponding configured protocol reference.
- Keep creative scheme selection, existing frozen snapshots and FULL/DELTA prompt behavior. The common asset protocol revision participates in the extraction fingerprint.
- Remove the dedicated mapping sections from creative templates. Existing creative examples and semantic field labels remain; they do not replace the appended tool contract.
- V1 layout checks no longer require the old mapping chapter and accept existing documents containing that chapter.
- Edit name, description and Markdown body separately, preserving other YAML metadata and the existing full-document API.
- Return tenant modification time from the existing database column. System edits persist a server-generated `updated-at` header in the same atomic file write. Old unstamped system files have no invented historical timestamp.
- Show modification time in the management table and editor using Asia/Shanghai, to seconds.

## Release requirements

Deployed after the user's `doit` authorization on 2026-12-06. Current release: `/opt/antv/releases/skill-contract-editor-20261206`; previous release remains `/opt/antv/releases/image-timeout-180s-20261206`. Release-time Skill backup: `/opt/antv/backups/skill-contract-editor-20261206`.

- Candidate JAR SHA-256: `fa469ef4fdfebeebd6f0c92eb4ad5ace6ee7bc632865f6f0ad93737d054e6ae5`.
- Scoped Java 17 compilation against live libraries passed; method-level comparison limited behavior changes to the approved Skill scope. All other JAR entries remain unchanged.
- Frontend builds and production-source TypeScript checking passed. The default all-files type check initially failed because the isolated directory lacked development Umi types; checking against generated production types with test files excluded passed.
- An older isolated frontend rebuild was not released because it did not reproduce the live storyboard bundle. Only the current-source model-management chunk was integrated with the existing runtime after AST comparison of shared dependencies; the new YAML modules were bundled with it. Entry module ID was adapted to the live route mapping. New content-addressed chunk/runtime URLs prevent stale caching. All other live pages and old chunks remain available.
- Public homepage and management chunk matched candidate hashes; backend health UP, antv/nginx active, protected current-user endpoint 401, NRestarts=0. Two new protocol files match release hashes. No database migration.
- Release tooling and manifests: `.temp/skill-release-20261206`. Rollback requires restoring the six affected Skill directories from the release-time Skill backup, switching current to the previous release, restarting antv and repeating health checks.

Install both new protocol Skill directories in the configured production Skill root (`/opt/antv/shared/workflow-skills`) before starting the updated backend. Synchronize the four modified creative templates while preserving any production-only edits. Missing protocol files will prevent the corresponding new task from preparing its Skill snapshots.

## Manual acceptance

### Frontend render hotfix

The user reported the model-management render fallback after deployment. Browser reproduction with intercepted mock API responses confirmed `ReferenceError: p is not defined` when selecting Skill management. The incrementally extracted YAML module referenced minifier helpers in its original chunk's outer closure. Shared-module comparisons and health checks had not covered this dependency.

Rebundled the official YAML browser entry as a self-contained module, preserving the compiled `parseDocument` export alias. Deployed a frontend-only fix without restarting the backend or changing the database. Frontend backup: `/opt/antv/backups/skill-render-fix-20261206`. Active runtime: `/umi.090bdf23.js`; management chunk: `/p__ai-service-management__model-management__index.b245cb72.async.js` (SHA-256 `b245cb727a5e00168e599e324899d98197e84926639d2e4c72df67161dd9b52b`). Public resource hashes matched.

After deployment, an Edge/Playwright check loaded actual public JavaScript with API responses intercepted locally (no real authenticated writes): selecting Skill management rendered the timestamp column; opening the create drawer rendered the separate name, description and body fields without a render exception. Real-data persistence and paid workflows remain for user acceptance.

Functional testing and acceptance are assigned to the user. Builds and deployment health/file checks were run; no automated business tests, authenticated acceptance or paid generation were performed.

- Edit name and description independently, including colons, quotes and multiline text; save and reopen, confirming the body and other metadata are preserved.
- Create, copy, import TXT/MD, organize V1 text and reload a concurrent-edit conflict; confirm edited fields survive the appropriate operation.
- Confirm tenant and system modification times update after saving and display in Beijing time; old unstamped system Skills show no timestamp.
- Use tenant creative Skills without a field-mapping chapter for storyboard and asset extraction; inspect newly prepared snapshots for exactly one corresponding save-contract Skill, then manually confirm formal saves.
- Confirm V1/V2 creative rules and FULL/DELTA scheme behavior remain distinct, and prior frozen tasks are not rewritten.
