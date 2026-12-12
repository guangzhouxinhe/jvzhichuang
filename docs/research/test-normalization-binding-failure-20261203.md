# Test normalization failure investigation

## Scope

Read-only production inspection on 2026-12-03, Asia/Shanghai. No deployment,
production data edits, or paid generation retries. Credentials are excluded.

## Verified evidence

- Authenticated UI: tenant 1, project 2 (Test), 60/60 episode processing displayed;
  overall analysis failed with the split-binding ownership error.
- Current normalization API: FAILED, snapshot 11, execution 456.
- Execution 456: phase ASSET_NORMALIZATION, business SCRIPT_AI_OPERATION 211,
  failed 2026-12-01 19:27:41.
- Agent run 892: model step succeeded; save_asset_normalization failed with
  WORKFLOW_AGENT_TOOL_INVALID. The submitted splits all use PROP sourceId 19.
- Earlier run 800 submitted the same four binding IDs against PROP 19 and failed
  with the same error.
- Read-only production SQL: snapshot 11 belongs to execution 456 and contains
  465 current bindings and 616 historical bindings.
- Frozen snapshot 11 contains no current binding for PROP 19 and none of the
  four submitted binding IDs in its current bindings collection.

| Binding ID | Frozen collection | Type | Asset ID | Episode ID | Episode number | Frozen status | Retired at |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 113 | historicalBindings | PROP | 19 | 11 | 10 | RETIRED | 2026-12-01 19:08:20 |
| 250 | historicalBindings | PROP | 19 | 21 | 20 | RETIRED | 2026-12-01 19:09:21 |
| 392 | historicalBindings | PROP | 19 | 37 | 36 | RETIRED | 2026-12-01 19:10:56 |
| 553 | historicalBindings | PROP | 19 | 54 | 53 | RETIRED | 2026-12-01 19:12:30 |

The live binding table independently agrees with these frozen statuses and
timestamps. A fifth historical binding, 36, belongs to PROP 19 / episode ID 3
(episode 2), but was not submitted for splitting.

Snapshot 10 (execution 447) and snapshot 11 are FAILED; both decision_json and
result_json are NULL. No successful normalization result was recorded for them.

## Root cause

This is use of retired bindings for an active-binding split, not a mismatch of
the historical asset owner: all four IDs really did belong to PROP 19.
The first submitted split references 113; it is absent from the current-binding
map and triggers the ownership validation error. All four submitted IDs fail
the same current-binding membership requirement.

Local source explains the contract gap: AssetNormalizationService.capture keeps
current and historical bindings separate; compactInventory exposes historical
bindings for assets with no current bindings, without their retirement fields.
AssetNormalizationDecision accepts historical bindings as identity evidence
for merging, but builds its split lookup only from current bindings.
The actual promptSnapshot of production run 892 asks for splits by binding ID
without explicitly prohibiting historical binding IDs. Its execution policy
allows only one model call and one save, leaving no correction round.

Thus the model submitted obsolete relationships supplied as historical context,
and the server correctly rejected them. The generic error obscures the actual
reason. Current live absence alone was insufficient proof; the frozen snapshot
provides the decisive evidence.

## Recommendations (not implemented)

1. Keep the current-binding ownership guard. Do not revive retired relationships
   or silently drop invalid splits to force success.
2. Explicitly label historical bindings as evidence-only and non-splittable in
   the model input and prompt. Clearly identify the allowed current split IDs.
3. Include split index, binding ID, source asset and inactive/mismatched reason
   in validation diagnostics.
4. Add focused regression coverage for historical-only assets and retired split
   IDs before authorizing a fix.
5. After a validated fix, evaluate normalization-only recovery against current
   state, rather than rerunning all 60 episodes. Any paid retry remains subject
   to separate authorization.

## Limits

No repair was attempted. The upstream reason each old binding was retired was
not audited; retirement itself is not established as a defect. The entire
deployed artifact was not compared with local source. Runtime failure,
submitted parameters and frozen binding membership were verified in production.

## Minimal fix release (2026-12-06)

- Added the approved current/historical binding rules to the per-run model input
  in AssetNormalizationService; kept all binding validation and inventory data.
- Added two focused service tests. The missing-instruction test failed before
  the fix; all 17 service tests passed after it. Tests also passed using the
  actual deployed class with only the approved instruction constant patched.
- Full Maven test compilation is blocked by an unrelated syntax error in
  StoryboardPromptOptimizeServiceTest.java:39. Selected tests were compiled
  separately and executed with surefire:test; this is not a full-suite pass.
- Deployment base: /opt/antv/releases/20261205-storyboard-missing-assets.
- New release: /opt/antv/releases/normalization-bindings-20261206.
- Candidate JAR entry comparison confirmed exactly one changed entry:
  BOOT-INF/classes/com/antshorttv/script/AssetNormalizationService.class.
- JAR SHA-256: 477bcac25c5f88c413d51bb8b02525210c1df2b9468a0748ca129ecada0dbea4.
- Post-switch verification: current symlink points to the new release,
  antv service active, server-local actuator health UP, public HTTPS HTTP 200.
- Previous release retained for rollback. No paid normalization submitted and
  no manual business-data changes made. Test recovery is not yet accepted.
- Deployment helper: scripts/normalization-binding-release.py. It checks the
  exact base release and JAR digest, preserves other entries, and rolls back
  the symlink/service if the new release fails its health check.
