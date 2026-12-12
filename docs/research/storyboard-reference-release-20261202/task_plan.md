# Task Plan: Storyboard Reference Release Readiness

## Goal
Prepare an auditable release candidate, current protected backups, and isolated production-version migration evidence without production cutover, production schema changes, or paid generation.

## Next Step
User authorized and production release completed at11:10 on Dec2. Authenticated business acceptance and the recorded residual safeguards remain open; do not revert directly to the v2-only binary.

## Current Phase
Phase 6 deployed; Phase4 residual evidence gaps remain explicitly open.

## Phases

### Phase 1: Current Production Baseline
- [x] Confirm running release, service, binary digest and database version.
- [x] Record Flyway state and source provenance limits.
- [x] Identify live patches that the candidate must preserve; candidate byte-level audit remains Phase 3.
- **Status:** complete

### Phase 2: Protected Backup and Restore
- [x] Create encrypted runtime/configuration/Skill and database backups.
- [x] Verify integrity and restore into a new isolated schema only.
- [x] Document key custody and limits of a non-maintenance-window backup.
- **Status:** complete

### Phase 3: Candidate Assembly
- [x] Identify feature files and required prior dependencies without modifying other work.
- [x] Build backend candidate preserving every unrelated deployed entry; frontend input snapshot built with pending optimizer excluded.
- [x] Record source and artifact hashes with provenance limitations; full frontend source-to-live provenance remains a release gate.
- **Status:** complete

### Phase 4: Candidate and Migration Verification
- [x] Run relevant checks against the frozen candidate inputs:348 backend cases,283 frontend cases,three final browser runs.
- [x] Rehearse V188-V190 on an isolated production-version database.
- [x] Verify old/new document compatibility: live accepts v2 only; candidate accepts v2/v3.
- [ ] Rehearse an applicable v3-compatible rollback path or approve a concrete forward-repair policy.
- [ ] Exercise candidate audio catalog and run-member queries on the restored production-version MySQL database.
- **Status:** in_progress

### Phase 5: Release Decision
- [x] Record remaining gates and evidence in the release checklist.
- [x] Record NO-GO for production cutover; local candidate acceptance does not close outstanding release gates.
- **Status:** complete

### Phase 6: Explicitly Authorized Deployment
- [x] Recheck live baseline and candidate hashes.
- [x] Verify encrypted backup and refresh DB snapshot while application is stopped.
- [x] Coordinate frontend/backend cutover, apply V188-V190 and revoke old editor sessions.
- [x] Verify service health, public frontend and anonymous authentication boundaries.
- [x] Record deployment and remaining acceptance limits without paid generation.
- **Status:** complete

## Decisions Made
| Decision | Rationale |
|----------|-----------|
| Dedicated docs/research directory; explicit plan path | Do not replace another task's shared .planning pointer. |
| No production migration, restart, entry pause or paid calls | User continued release preparation, not production cutover. |
| Secrets stay on server in restricted encrypted backup | Never put credentials or production SQL into source Git. |
| NO-GO despite local acceptance | v3 rollback, independent backup custody, full frontend provenance and production-version query checks remain open. |
| User subsequently authorized deployment | Released frozen candidate with final stopped-app DB backup, coordinated maintenance, session refresh and health/auth/public frontend checks. Residual gaps not marked passed. |

## Errors Encountered
| Error | Resolution |
|-------|------------|
| SSH alias antv-prod not configured | Confirmed .ssh contains only known_hosts; authenticated to documented server IP. |
| Restore permission check used root due to --defaults-extra-file | Switched to --defaults-file/--no-login-paths, verified CURRENT_USER and production access denied; restore target remained the isolated schema. |
| Flyway did not resolve historical Java migrations from filesystem location | Load exact deployed classes and migrations through classpath; do not repair/ignore history. |
| Isolated javac sandbox AccessDenied | Retained failed candidate-01; authorized outside-sandbox candidate-02 compilation passed. |
| Candidate integration tests lacked external Skill directory | Freeze local test Skills into isolated test working directory and rerun. |
| Concurrent build/test native memory exhaustion | Keep OOM diagnostics; use serial runs and ActiveProcessorCount=2 for JVMs. |
| Frontend isolated build Rust allocation failure | Restrict Tailwind discovery to explicit src and RAYON_NUM_THREADS=2 in candidate only; build passed. Root cause not isolated to one of these two settings. |
| Candidate TypeScript missing generated Umi imports | Run max setup inside candidate; lint/tsc then passed. |
| Video whole-class retry exhausted512MB heap around ninth context | Retain failed/incomplete logs;18 fresh-JVM batches passed48 unique cases, without changing candidate business code. |
| Candidate harness SPA fallback404 under .temp | Allow dotfiles for the fixed index.html sendFile path in candidate-only harness. |
| Preview image500 due to missing Java parameter metadata | Recompile preview fixture with -parameters; actual image response200 verified. |
| Preview automatic image-estimate404 | Add offline image model/capability/pricing to candidate-only fixture; final three browser runs have no application API/page/image errors. |
