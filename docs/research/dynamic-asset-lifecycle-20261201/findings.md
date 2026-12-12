# Findings & Decisions

## Requirements
- User requests a whole-project module-by-module dynamic ingestion/eviction audit and roadmap, with goal mode enabled.
- Screenshot is a proposal: repeated registrations and high-water cleanup; project archive should trigger release. It is not authorization to delete assets.

## Research Findings
- ArkAssetPool: manual identity is task+attempt, automatic image identity is tenant+project+path-or-URL digest, tail identity is tenant+project+clip.
- Manual createResource calls currently omit tenant/project/source path. Adoption returns early for existing managed provider IDs.
- maintain() inventories about every 300 seconds through ArkAvatarRecoveryWorker; standard cleanup uses 45/40 thresholds with code ceiling 50; unused tails and pending deletion retries are exceptions.
- inUse() protects consumer tasks, unknown video submissions/queries, manual tasks and continuation reservations; exact terminal/delete implications require module audit.
- ProjectService.updateStatus currently updates status and log, with no asset cleanup hook in that method.
- Prior turn read focused test source; no tests executed and no production inspection performed.
- Free creation has project_id=null, shares account capacity, and pins only recovery snapshots. User retry/regenerate rebuilds from source media without retaining the prepared provider mapping.
- Free creation in-use protection intentionally survives terminal local execution when provider_started_at exists but provider_result_json does not. This needs a reconciliation exit, not a TTL-based forced release.
- Client inventories both AIGC/LivenessFace with pagination validation; creates share a 21-second admission interval in the pool. Actual external quota/rate values have not been verified.
- ContinuationTailAssets reservations last 30 minutes and are created only by VideoContinuationSettingsService.save; chain-run submit checks local clip readiness but has no matching reservation call in its path. With ark-tail-enabled=true, a fresh chained successor can reach require(activeTail) without preparation. Runtime reproduction remains pending.
- VideoTailClipCleanup deletes staging objects only, not formal materials or source videos. Provider eviction must not be conflated with this cleanup.
- ProjectAccessResolver and ProjectPermissionGuard check membership/menu capability but not ARCHIVED status. Video/manual-ingestion paths examined do not establish an archive write barrier; lifecycle cleanup needs a common admission gate and archive/reopen concurrency fence.
- Manual UNKNOWN can be reconciled in ark_managed_resource by name, while virtual_avatar_task remains FAILED/SUBMISSION_UNKNOWN and retry is forbidden. There is no observed back-propagation from pool reconciliation to that task.
- Manual STORAGE_FAILED retries keep provider_asset_id, but pool inUse protects only QUEUED/RUNNING manual tasks; after eviction, retry may query the old deleted ID. More aggressive cleanup needs retry-source reconstruction first.
- Source image replacement clears variant binding but does not signal provider eviction. This is safe for in-flight frozen versions; future cleanup must distinguish old-version consumers from the new variant.
- Audio/voice references currently use storage URLs rather than Ark registrations; source_project_id can differ from target project and SYSTEM_AUDIO_ASSET is global. Whole-project physical deletion would have wider consequences than provider-cache cleanup.
- Pool reconcile only repairs UNKNOWN/SUBMITTING/DELETING, not every absent ACTIVE/PROCESSING resource. External deletion can leave stale local identity until demand/getAsset or a reclamation attempt discovers it.
- Inventory derives provider projects from configuration and historical rows, not continuous account-wide project discovery; quota constants are code values, not verified live entitlement.
- Found local Maven executable under .temp/tools. Initial sandbox test attempt could not read parent POM/cache; escalated offline retry is compiling/running the five selected classes.
- Focused Maven run finished successfully: 55 tests, 0 failures/errors/skips; per-class XML reports independently checked.
- Cross-check found run-step frozen providerAssetIds are not protected before ai_video_task creation; pool inUse does not include pending run steps. Added frozen-source re-resolution to R3 and acceptance A39, avoiding whole-run indefinite pinning.
- Final documents cover M01-M12, R0-R5 and 39 unique acceptance IDs; 63 explicit/shorthand source-line references and document links validated.

## Technical Decisions

### Consolidated Strategy: 2026-12-02
- User agrees to revise planning after the explanation: ingest when required, share valid assets in the same project, account for each video consumer independently, release usage at confirmed completion, and evict by resource class/lifecycle/capacity rather than after every video.
- Do not infer approval for implementation, production operations, whole-team cross-project sharing, or registering every URL reference in Ark.
- Existing role-image consumer code permits multiple task associations; tail-sharing tests are not sufficient acceptance for multi-member character-image generation. Add explicit role-image success/cancel/unknown/high-water/archive races and independent billing assertions.
- Consolidated roadmap now maps all M01-M12 modules and C01-C05 copy chains to impact responses and acceptance IDs; G01-G07 remain required gates. R0 must finalize interfaces and locking before implementation; this revision does not invent schema or reserve migration numbers.
- Added ten cases A55-A64 (64 total planned), distinguishing warm reuse from account registration admission, shared-waiter cancellation from operation reconciliation, and stable role-image identity from task/billing identity.
- Documentation checks passed for all identifiers, six delivery stages and eleven links. Prior 55/124 test runs remain historical; no runtime validation occurred during consolidation.

### Second Review: 2026-12-02
- Original roadmap preserved COS formal files but did not explicitly inventory CopyObject flows or test copy durability/retry contracts. Completed caller/failure-path analysis in review-20261202.md and added requirements to R0-R5 and A40-A54.
- Confirmed cross-bucket async image copy is used by workbench image results and free creation. Source bucket/region/prefix are frozen in ai_async_image_task; target bucket comes from current ObjectStorageProperties. AsyncImageCopyService validates trusted URL, same region, source ETag, no overwrite and target content/metadata.
- Confirmed same-bucket copy serves upload finalization, local image binding, project covers, inspiration media, drama covers, frame captures, tail clips and single-file downloads. CI callback self-copy changes derived storage class only; it is not a new business source.
- AsyncImageCopyService always HEADs upstream before replay; same-bucket 409 verification also reads source. A copied target without committed metadata may be unrecoverable through the normal replay path once its source expires. Runtime reproduction pending.
- OpenSpec CLI unavailable again; a broad search was truncated and a Windows literal wildcard failed. Narrowed to concrete source files and owning symbols rather than retrying the same search.
- Seven supplementary findings cover copy/registry gaps, reused-resource late writes, storage/provider configuration identity, copy/rendition equivalence, archive/billing completion, independent cleaners, and telemetry/bounded cleanup. These are source-path risks, not newly reproduced incidents.
- Historical COS runbook says replication was absent in its old environment; current cloud replication/lifecycle/CAM configuration was not inspected. Do not equate object-level CopyObject with whole-bucket replication.
- First new offline suite passed 70 tests across seven actual classes. An eighth requested class name did not exist and was not executed; actual FailedDisplayOutputCleanupPersistenceTest separately passed 54 tests. Eight actual classes / 124 tests passed, zero failures/errors/skips; all reports checked. No unseen test counted.

| Decision | Rationale |
|----------|-----------|
| Reuse current pool/worker and safety boundaries where correct | Avoid speculative replacement of the subsystem |

## Issues Encountered
| Issue | Resolution |
|-------|------------|
| Two isolated audit agents failed with unsupported_encrypted_agent_content before doing work | Continue all module audits in root session; no claimed delegated findings |
| rg literal wildcard paths fail on Windows | Use directory targets with -g filename filters |

## Resources
- backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java
- backend/src/main/java/com/antshorttv/avatar/VirtualAvatarService.java
- backend/src/main/java/com/antshorttv/project/ProjectService.java
- openspec/changes/add-seedance-avatar-recovery-and-capacity/design.md
