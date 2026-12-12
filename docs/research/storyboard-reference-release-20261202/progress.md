# Progress Log

## 2026-12-02 Release Preparation
- User authorized continuation of the four pre-release gates, not cutover or paid generation.
- Read relevant deployment, backup and feature documents and preserved the dirty working tree.
- Connected read-only to production and captured runtime/database metadata; no production writes yet.
- Created this isolated planning directory without changing the project's shared plan pointer.
- 09:31: Server backup script passed syntax/help checks and ran successfully. All three GPG archives verified; production release/JAR/service checked unchanged before and after. No production SQL write or service restart.
- 09:36: Snapshot restored to antv_reference_restore_20261202_fc85f8 (187 tables, 2098 storyboards, V187). Post-restore check caught root defaults overriding the intended account. Verification now uses --defaults-file/--no-login-paths and checks CURRENT_USER plus production 1044 denial. Restricted account confirmed. Initial restore used root but only the explicit new schema; no production writes.
- 09:39: Flyway pre-migration validation rejected nine historical Java migrations absent from the runner's filesystem discovery. No new migration applied. Fixing runner classpath using exact deployed classes, not modifying Flyway history.
- Migration runner then passed: REFERENCE_PRODUCTION_COPY_MIGRATION_OK version=190 applied=3 repeat=0 agents=1 unchangedTables=184 productionAccess=denied. No repair/ignored history and no production migration.
- Live JAR download completed and SHA256 verified as 95313bd39af48a0461da0c7de7e566fc05e3521b8f5c24f527ad1233da6c8b26. Post-rehearsal production recheck: same release/hash, antv active, production V187, isolated schema V190.
- Candidate-02 compiled 22 explicit source files against exact deployed classes/libs, adding only V188-V190. SHA256 43538b3682c62bbebd212404747ff1cc0ac9ec18660a1182fc2952fea0fdf0de; 59 changed entries and 2122 unchanged entries. Frozen source hashes and manifest retained. This is a composite binary, not a clean-source build.
- Candidate-01 failed because javac could not access classpath files in the sandbox; rerun outside sandbox succeeded. Failure log retained. Assembly invariant self-test passed.
- Candidate-only first test group: 97 passed (compiler3/plan3/tools6/Runner85); 56 integration cases failed to start due to missing external Skill root in the new test working directory. Add isolated Skill fixtures and rerun; do not report the failed group as passing.
- Frontend scope audit confirmed local PromptAssistant calls an endpoint whose controller/migration are absent from the live JAR. Historical frontend snapshot has matching current index.html hash and contains no prompt-optimization endpoint; full current frontend file identity has not been reverified. Frontend candidate excludes that unrelated pending feature, not blindly reusing local dist.
- Candidate Skill fixture correction succeeded: ProjectAssetLibraryServiceTest7 and StoryboardToolDataServiceTest49 passed. First group now has 153 passing cases across six classes.
- Group2 passed inline voices8/frame controller1/manual save36/Agent adapter6/editor query27, then the video-controller fork failed native allocation (2MiB, hs_err_pid10588.log). Parent/build sessions disappeared; no success credited to unfinished tests. Concurrent frontend build produced no dist; solo retry failed Rust native allocation (4026531840 bytes). Investigating build scan/concurrency; no unrelated process terminated.
- Candidate test audit confirmed extracted main classes equal candidate bytes and 133 actual test runtime library JARs match the deployed library hashes. No V182 or prompt-optimization classes included.
- SSH session disconnected with connection reset; no background remote work was in progress. Last successful production recheck remains V187/service active/same JAR hash.
- Frontend isolated build passed after limiting automatic Tailwind discovery to explicit src and RAYON_NUM_THREADS=2 (39.87s); this does not isolate which setting caused the prior native allocation. Only the candidate copy was edited. Removed PromptAssistant entry/provider; main working tree unchanged.
- Frontend candidate: 11 files/283 tests passed; npm run lint and tsc exit0 after max setup generated missing types. Biome16 warnings/4 infos; antd9 existing static feedback API warnings. No auto-fixes. Manifest records738 input files and177 distribution files, index SHA256 f8e8667e2ec474efc33ff7b8955eaf131c67398d8dcf9a1296e131fe4df0633c. No prompt-optimization endpoint in built JS.
- Candidate-only backend reports currently26 classes/300 tests, zero failures/errors/skips. Group-final69 passed. Video-controller class is being rerun alone after native-memory failure; no earlier OOM report counted as success.
- Document compatibility smoke: live v2=true/v3=false; candidate v2=true/v3=true. Initial sample had NONE without speaker and was correctly rejected; corrected to a valid dialogue sample. Confirms old-binary rollback after v3 is unsafe, not a compatible rollback rehearsal.
- 10:16: Video-controller whole-class retry stalled during its ninth application context. jcmd showed 522562K/524288K heap used, 143 threads, main thread in Spring/AspectJ initialization. Stopped only the verified Surefire JVM20076; Maven exited1. This incomplete run is not passing evidence. Retain its logs and rerun small method groups in fresh JVMs, preserving each group's XML separately. No candidate business code changed.
- 10:31: Small-batch video tests have completed11 batches/31 cases with zero failures/errors/skips; remaining batches are still running serially. Full-class incomplete logs are retained in video-whole-class-incomplete and video-controller.log.
- Frozen frontend hashes rechecked:738 inputs/177 outputs unchanged. Candidate JAR digest unchanged. Frozen backend test inputs:67 hashes verified. First PowerShell hash probe used a wrong hard-coded prefix length and emitted nonterminating path errors; discarded its misleading final line and reran with prefix.Length plus ErrorActionPreference=Stop, which passed.
- Candidate browser script initially could not resolve Playwright from frontend dependencies. Found the existing bundled runtime package; use NODE_PATH with installed Edge, no dependency installation or version changes.
- Video-controller completed18 batches/48 cases. Candidate backend reports total348 unique cases, zero failures/errors/skips across27 classes (44 XML files). These do not include preview fixture tests.
- Browser attempt1 failed SPA fallback404: Express sendFile defaults reject the candidate's .temp ancestor. Candidate-only harness now allows dotfiles for its fixed index.html path; dist unchanged. Attempt2 reached save/voice flows but fixture images returned500 because its separately compiled controller lacked -parameters. Recompiled only fixture with -parameters; local image endpoint then200/image/png/5350 bytes. First javac command had unquoted PowerShell -J argument and failed before compilation; quoted retry passed.
- Browser default after fixture recompilation exited0: duration/dialogue, voice audition and undo, cross-episode historical frame filter/save/reload, loaded720px frame, structured clipboard identity and390px document width passed. Screenshots visually checked: desktop and390px tags readable, no horizontal overflow. Native text undo restored only part of typed text on this run; identity/redo checks passed, so do not claim atomic full-string undo.
- Six-width layout run exited0 (1440/1280/1024/768/390/375). Both runs logged image-estimate404 from missing image model in the isolated fixture; video/reference flows passed, but console-clean acceptance is pending fixture configuration. Third-party analytics connection errors also remain separate from application errors.
- Candidate-only preview fixture now includes an offline image model/capability/pricing and encrypted fake OpenAI key, using the existing image-test pattern. Supplier URLs remain127.0.0.1:1 and execution pools mocked. No production source or candidate artifact changed.
- Standalone-voice browser run exited0 with no application API/page/image errors. Passed INHERIT/EXPLICIT/NONE, audition, stop playback on close, save/reload/delete/undo, storyboard override/reset, project settings default voice and inherited label refresh. Third-party analytics still logs a connection failure. Visually inspected375px voice editor/player and375px composer: controls fit, no horizontal overflow; this is mouse/keyboard emulation, not real mobile-device testing.
- Final fresh-fixture browser default and layout runs both exited0. No API_HTTP_ERROR, IMAGE_HTTP_ERROR or PAGE_ERROR in either final log. Fixed fixture configuration eliminated the image-estimate404. Final default frame loaded at720px and390px document width matched viewport; six-width layout again passed. All generation flags remained unset. Third-party analytics connection failure is recorded, not called a clean console.
- Final fixture shut down through its stop marker; Maven exited0,1 fixture case passed. All four preview processes ended normally; no8081 listener remained. All browser command sessions ended. No production operations in this continuation.
- Final read-only audit wrote candidate-02/final-verification.json:2077 runtime entries match candidate,133 actual library files match live dependencies,348 unique functional cases in44 reports plus4 preview reports,three final browser log hashes. Frozen frontend738 inputs/177 outputs unchanged. Existing source baseline hashes were not regenerated.
- Compatibility check rerun: live v2=true/v3=false, candidate v2=true/v3=true. Release verdict NO-GO; outstanding gates are explicitly retained in task_plan.md and release checklist. The readiness assessment is complete, not the production-release plan.

## Session: 2026-12-02

### Authorized Production Release
- User explicitly requested deployment after the NO-GO assessment. Rechecked live release/JAR/index/V187 and zero active AI executions before staging.
- Uploaded frozen candidate JAR/frontend; server --check validated all frontend artifact hashes, backend hash, live baseline and nginx syntax. Script session-revocation fields checked against actual auth_session schema and source; corrected status/reason/update timestamp before execution.
- At11:10 switched to /opt/antv/releases/references-20261202-43538b36. Final encrypted backup /opt/antv/backups/reference-preflight-20261202T030958Z-a5bcf6; database snapshot refreshed with app stopped and public entry in maintenance. No active AI executions, no task cancellation/replay.
- V188-V190 applied successfully, failed migrations0, serviceactive andhealth200/UP. Original nginx configurations restored byte-for-byte. Existing active login sessions revoked for editor refresh. Public index matches candidate SHA256.
- Public Edge smoke: login200, password field visible, umi.b0761f80.js, no pageErrors. Anonymous currentUser/frame endpoints401. Production login screenshot saved. No authenticated production business save or paid-generation test.
- Remaining readiness gaps are residual risks, not silently closed: no compatible rollback package, backup/key still same host, full frontend source provenance and production-version service-query checks incomplete. No automatic old-binary or whole-database rollback.

### Current Status
- **Phase:** 4 - Candidate Verification
- **Started:** 2026-12-02

### Actions Taken
-

### Test Results
| Test | Expected | Actual | Status |
|------|----------|--------|--------|

### Errors
| Error | Resolution |
|-------|------------|
