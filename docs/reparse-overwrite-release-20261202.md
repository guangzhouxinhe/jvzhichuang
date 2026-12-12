# Episode Prompt Overwrite Release

## Scope

- The single-episode regenerate button sends `overwritePrompts: true` after explicit destructive confirmation.
- Manual prompt edits are no longer preserved for that action. The existing storyboard replacement transaction generates fresh prompt documents, including duration/dialogue references when supplied by the agent.
- Requests without the flag keep prior preservation behavior. Material overwrite and automatic-generation admission guards are unchanged.
- No paid reparse is submitted by this deployment. Existing episode data only changes when the user requests regeneration.

## Candidate

- Baseline: `/opt/antv/releases/storyboard-insertion-20261202`.
- Baseline backend SHA-256: `67f378f3e0219b8f53303a47525e59a863502427feebba91f61ca0e9065e5084`.
- Candidate backend SHA-256: `b1c2504976a2c197b68d3a7c58af1dba800fe45e346c3bedd09e65231b98188c`.
- Candidate index SHA-256: `7d55193f6422c0d6cd68d7f362229f21cbc2a670de54f6bd6237b1dc8f26f431`.
- Candidate directory: `.temp/reparse-release-20261202-v2`.
- Binary patch against verified deployed classes, not a clean-source full build. Existing insertion functionality and V191 are retained; no new migration.
- Frontend source comparison against the deployed insertion snapshot allows only `service.ts`, `storyboard.tsx`, and `storyboard.test.tsx` changes.

## Verification

- Regression reproduced before the fix: manual storyboard stayed unchanged; frontend omitted the explicit flag.
- Candidate backend: 68 tests passed (50 data-service, 7 adapter, 11 transaction).
- Candidate frontend: 182 storyboard tests passed, including confirmation, cancel, and request payload assertions.
- Production frontend build passed.
- Biome and TypeScript checks passed after generating Umi types. Existing 16 warnings and 4 informational items remain.
- Antd lint exited successfully with 9 existing static-feedback usage warnings.
- No live paid generation or full end-to-end overwrite acceptance performed.

## Deployment

- Status: deployed successfully on 2026-12-02 at approximately 17:53 CST after existing execution 536 became terminal. First attempt intentionally aborted before stopping the backend or switching the release.
- First encrypted preflight backup: `/opt/antv/backups/reference-preflight-20261202T094538Z-399070`; integrity verified. This is a same-host backup, not an offsite or COS backup.
- Public nginx configuration restored after the first drain timeout.
- Target release: `/opt/antv/releases/reparse-overwrite-20261202`.
- Immediate compatible rollback: `/opt/antv/releases/storyboard-insertion-20261202`, followed by backend restart. Do not roll back to the older pre-reference release.
- Deployment script revalidates the live baseline, backs up runtime/configuration/database, drains active executions, takes a final encrypted database snapshot with the application stopped, switches the symlink, restarts, and checks health. A startup failure restores the prior release.
- Deployment evidence: `/opt/antv/reparse-release-20261202/deployment-result.json` after successful cutover.
- Successful-cutover backup: `/opt/antv/backups/reference-preflight-20261202T095229Z-b86d99`; encrypted runtime/configuration/database integrity verified.
- Final stopped-application database backup SHA-256: `d13e7b807008555f5056c4f5da733fea0b9b967277d35ca5aebb93fc61b8c19fc`.
- Backend health `UP`; Flyway remains V191; nginx configuration validated and public access restored. Sessions were not revoked.
- Public index, `umi.a6e395f4.js`, and `p__projects__production-workbench__storyboard.49f79757.async.js` hashes match the candidate manifest.
- Playwright production login-page smoke check passed. Only observed console error was an unrelated blocked third-party analytics request; authenticated regeneration was not exercised.
