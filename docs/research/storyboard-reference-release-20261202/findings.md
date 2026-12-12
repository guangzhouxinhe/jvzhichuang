# Findings & Decisions

## 2026-12-02 Production Discovery
- Read-only SSH authenticated to the documented TencentOS host.
- Current release: /opt/antv/releases/tail-ref-20261201-102507; backend is inside that release.
- antv active, service user antv, env file /opt/antv/shared/env; approximately 27GB available.
- Live JAR SHA256: 95313bd39af48a0461da0c7de7e566fc05e3521b8f5c24f527ad1233da6c8b26.
- Live index.html SHA256: 726a8e156dc5ef3207bc596350ea6e9702c3e9d6347d11c19bb968bca82b5d84.
- Historical artifact backup JAR SHA256 was bb38143bf8181df42f7fa5260da531bf2d14caa2ec5e25507a1b5f4430d344d9; not the current binary.
- Database MySQL 8.4.13, utf8mb4_unicode_ci, strict modes including ONLY_FULL_GROUP_BY. Prior local test used 8.4.0/utf8mb4_0900_ai_ci.
- Local artifact target JAR is dated 2026-11-30; cannot deploy it as current feature output.
- Separate asset-snapshot task recorded a one-class WorkflowAgentRunner patch on Dec 1; current feature source must retain that behavior.
- No SSH alias or private key file exists in the inspected .ssh directory. Password used only for interactive SSH authentication.
- Production has 187 InnoDB tables (~328.81MB), 2,098 storyboards, one storyboard Agent, no triggers/routines/events; Flyway latest is V187.
- Encrypted preflight snapshot: /opt/antv/backups/reference-preflight-20261202T013116Z-fc85f8. Database, runtime and configuration archives all decrypted/read successfully; SQL completion marker present.
- Key is separate under /root/.antv-backup-keys, root-only; not downloaded or printed. Same-host key/backup custody is not protection against total host loss; independent secure custody remains a release gate.
- Backup was online with single-transaction; no maintenance freeze, COS media copy or cross-filesystem transaction. Must take a final coordinated backup at cutover.
- Isolated restore/migration passed on the actual MySQL 8.4.13 server/collation: V187 -> V190, applied=3, repeat=0, agents=1, unchangedTables=184. Custom Agent prompt and unrelated fields/bindings preserved; two protocol markers added once; revision +2. No application context/workers started.
- Restricted verification account had only USAGE globally and access to its isolated schema; production access denied with MySQL1044. Exact deployed Java migration classes were used for historical Flyway validation.
- Downloaded live-backend.jar SHA256 matches production. Recheck after rehearsal: production V187, isolated V190, antv active, current release and live JAR hash unchanged.
- Flyway still warns its officially tested MySQL support ends at 8.1. This rehearsal does not prove candidate runtime or supplier behavior.

## Requirements
- Candidate verification must use the frozen candidate classes and frontend dist, not local build output.
- No production cutover, production schema write, service restart or paid generation in this readiness task.

## Research Findings
- Candidate backend SHA256: 43538b3682c62bbebd212404747ff1cc0ac9ec18660a1182fc2952fea0fdf0de. Assembly preserves 2122 live entries and changes59; composite artifact, not a clean-source build.
- Candidate document parser accepts v2/v3; current live parser accepts v2 and rejects v3. Direct old-binary rollback after v3 writes is unsafe.
- Candidate frontend excludes pending PromptAssistant entry/provider and narrows Tailwind discovery to explicit src. Only candidate inputs changed. Fresh candidate browser/layout checks passed; prior local screenshots were not reused as acceptance evidence.
- Whole-class AiVideoTaskControllerTest repeatedly rebuilds application contexts. Its second incomplete run exhausted the configured512MB heap around the ninth context; batching verification avoids accumulating contexts but does not diagnose a production memory leak.
- Final verification:348 unique backend cases in27 classes (44 XML files), plus four preview fixture reports recorded separately. Candidate frontend283 tests passed; build/type/Biome/antd checks completed with existing warnings, not warning-free.
- Final backend audit verified2077 extracted class/library entries against candidate bytes and133 actual runtime libraries against deployed library bytes. All738 frontend inputs and177 outputs still match the frozen frontend manifest. Main JAR unchanged.
- Three final browser runs passed: default reference flow, six-width layout, standalone voice. They used candidate classes/dist with isolated H2/mock supplier execution, not production data. No application API/image/page errors; third-party analytics connection errors remain in logs.
- Browser screenshots confirm readable desktop/375/390px controls, loaded frame thumbnail, voice player fitting375px. Native text undo groups part of a typed string; structured tool/frame identities and redo/save/reload passed. No claim of atomic whole-string undo or native IME event tracing.

## Release Decision: NO-GO
- Local candidate acceptance is complete, not production-release acceptance. No production migration, restart, deployment, paid generation or historical replay performed.
- v3-compatible rollback artifact/rehearsal is missing. Direct old-binary rollback after v3 writes is unsafe; whole-database restore is not an automatic fallback because it can lose tasks and billing changes.
- Backup archives and separate key are still on the same host; independent protected custody and a coordinated final maintenance-window snapshot remain open. Current binary was downloaded/hash-checked but not added to a new Git artifact commit; the existing Git backup is a different historical binary.
- Full frontend source-to-live provenance/scope remains unproven. A matching historical index hash does not establish identity of all live frontend files.
- Actual production-version migration rehearsal passed, but candidate audio-path REGEXP and run-member service queries have not run against that restoredMySQL8.4.13 copy. LocalMySQL8.4.0 evidence is not substituted.
- Last production check was the successful post-migration-rehearsal check before SSH disconnected. No new remote check was performed during browser acceptance; recheck current baseline before any future cutover.

## Technical Decisions
| Decision | Rationale |
|----------|-----------|

## Issues Encountered
| Issue | Resolution |
|-------|------------|

## Resources
- .temp/reference-release-20261202/candidate-02/final-verification.json: read-only hash/report checks and final browser log digests; does not rebaseline source-hashes.json.
- .temp/reference-release-20261202/frontend-candidate/manifest.json:738 inputs/177 artifacts; index f8e8667e2ec474efc33ff7b8955eaf131c67398d8dcf9a1296e131fe4df0633c.
- .temp/reference-release-20261202/browser-default-final.log, browser-layout-final.log, browser-standalone-voice.log.
- .temp/reference-release-20261202/.temp/: screenshots, including reference-tools-desktop.png, reference-tools-mobile.png, reference-layout-375.png and reference-current-voice-375.png.
