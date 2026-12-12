# Skill draft implementation (2026-12-06)

## Backup before product edits

- Live release: `/opt/antv/releases/skill-contract-editor-20261206`, including the YAML browser render hotfix.
- Server snapshot: `/opt/antv/backups/git-before-skill-drafts-20261206`.
- Independent private local Git repository: `.temp/skill-drafts-20261206/git-backup`.
- Commit: `6b14b9c09025d7d0fd1daab83bbb952b798efbb9`.
- Backend JAR, frontend archive, external Skills and tenant Skill table export were downloaded and SHA-256 checked against the server manifest. This is an artifact backup, not reconstructed source history. Contains tenant data; do not push remotely.

## Implementation

- System/team creation opens an empty editor. A template is loaded only after explicit selection; replacing edited text requires confirmation.
- Separate `workflow_skill_draft` table and permission-checked draft API. Drafts can contain empty or invalid chapter content. Runtime Skill repositories and project option endpoints never read this table.
- Existing usable versions remain unchanged when saving drafts. Publish locks the draft, checks its revision and passes through existing system/team save validation; team rules require a template. Failed publishing retains the saved draft and previous usable version.
- Management shows separate draft and usable rows, supports draft reopening/deletion, and provides Save Draft / Save and Enable.
- Dirty close, URL navigation and model-management tab navigation use a three-action exit modal. Browser refresh/tab close uses native beforeunload confirmation.

## Validation and delivery

- Scoped Java 17 compilation against the prior production runtime passed.
- Frontend `npm run tsc` passed.
- Goal-mode follow-up corrected template validation provenance for copied system Skills, draft search/filter behavior, preservation of the editor after list-refresh failure, and navigation/input protection during save requests. Publishing also checks name/description consistency with document metadata.
- Frontend production build passed; this confirms compilation, not browser acceptance or real persistence behavior.
- No automated business tests, paid generation or deployment. User owns manual acceptance.
- Future release requires migration `V229__workflow_skill_drafts.sql` as well as backend and frontend deployment. Do not deploy the frontend before the draft API/table is available.
- Template chapter coverage remains the existing behavior: V1 validates its required chapters; V2/assets retain current generic/contract checks, not newly invented full chapter validation.

## Manual acceptance

- New system/team editors start empty; template selection fills the editor only on explicit choice.
- Save empty/incomplete drafts, leave, reopen and continue editing. Confirm draft rows never appear as project options.
- Confirm close, route change, management-tab switch and browser refresh protect unsaved changes. Save failure must keep the editor and pending content.
- Invalid V1 chapter content saves as a draft but cannot publish; corrected and published content appears in project options.
- Save an invalid draft for an already-used Skill; the existing project continues using the previous usable version. Concurrent edits reject stale draft and usable revisions.
- Confirm platform/team permission boundaries, team switching, copy/import/template replacement and draft deletion.

## Authorized production deployment

- User authorized deployment on 2026-12-06. Active release: `/opt/antv/releases/skill-drafts-20261206`.
- JAR SHA-256: `64a7c1fd315c3e5ae5d87ea6201eeac30e3ae3772080d0424cb8771502e8f688`. Every previous JAR entry retained byte-for-byte; only four draft controller classes and V229 added.
- Frontend retains live baseline assets and exact self-contained YAML factory. Only management chunk and versioned runtime/HTML references updated: management `449e3fd7`, runtime `288624d8`. Shared dependencies compared unchanged.
- Flyway V229 succeeded; draft table initially empty. `antv`/`nginx` active, health UP, NRestarts=0, unauthenticated draft endpoint HTTP 401. Public homepage and management chunk hashes matched manifest.
- Deployment backup: `/opt/antv/backups/skill-drafts-release-20261206`; original private Git backup remains unchanged.
- Rollback release: `/opt/antv/releases/skill-contract-editor-20261206`. If rolled back, retain V229 and the additive draft table/data; do not remove user drafts.
- No authenticated business acceptance or paid generation performed. Manual acceptance remains with user.

## Render hotfix after deployment

- User reported management render failure. Browser reproduction against public assets with mocked API data confirmed `TypeError: (0 , pn.wL) is not a function` and ErrorBoundary fallback.
- Packaging regression: scanning multiple chunks into a module-ID map overwrote the fixed self-contained YAML factory with another occurrence of module 14873. Retaining the map entry was not equivalent to retaining the live management factory.
- Rebuilt the scoped chunk using an explicitly self-contained YAML factory with the required `wL = parseDocument` export. No backend or database changes.
- Candidate browser reproduction passed, followed by public-asset browser reproduction after deployment: management and new system Skill editor visible, no original render fallback. APIs were mocked; persistence/business acceptance not performed. An unrelated resource connection-close console line remains in this harness.
- Active management chunk: `eaeb6ce1`; runtime: `3d5cf397`. Public index/chunk hashes verified. Frontend backup: `/opt/antv/backups/skill-drafts-render-fix-20261206`.
