# Tasks

## 0. Douyin retrieval feasibility gate

- [ ] 0.1 Verify BugPK as the primary supplier using the five authorized sample videos and two negative cases in `design.md`. Document work identification, actual video fields, complete file download, verified COS write and model-side readability, failure codes, production limits and terms for retrieval, storage and AI analysis. If the gate fails, keep automatic share-link import disabled and retain local upload.
- [ ] 0.2 Verify TikHub independently on the same samples and negative cases. Confirm the documented media mapping against actual responses and check billing for successful and unavailable works. Keep fallback disabled unless this gate passes; a verified BugPK-only launch may proceed.

## 1. Tenant-scoped task foundation

- [ ] 1.1 Add additive recreation task and draft-shot persistence with tenant/project ownership, stable draft versions, source COS object identity, source time ranges, editable shot data, retry state, and composite access indexes; verify migration tests and schema checks prove no media-byte or base64 columns exist.
- [ ] 1.2 Add recreation API contracts and service operations for tenant-scoped task creation, list/detail, draft editing, and retry, reusing verified COS upload sessions and existing video-understanding execution/usage accounting where compatible; verify service/controller tests reject cross-tenant task and upload-session IDs before task creation.
- [ ] 1.3 Add task creation and progress tests for pending, running, succeeded, retryable failure, repeated retry, and tenant-scoped listing; update the recreation workflow documentation and verify documented task states match API responses.
- [ ] 1.4 After the BugPK gate passes, implement the asynchronous Douyin import worker with BugPK as primary, bounded file transfer and the existing COS writer. Verify short-link and share-text handling, response-body failures even on HTTP 200, invalid media/redirect rejection, cross-project isolation, and COS verification before any model call or point reservation.
- [ ] 1.5 After the TikHub gate passes, add one budget-limited, sequential TikHub fallback to the same worker. Test one fallback query on classified BugPK timeout, rate limit or unusable media; no query on primary success, permanent rejections, budget exhaustion or downstream failures; and local upload availability when neither channel succeeds. Verify concurrent duplicates and ambiguous TikHub timeouts do not repeat the paid lookup.

## 2. Draft analysis and safe import

- [ ] 2.1 Analyze the verified COS object through the existing video-understanding path using a task-scoped URL. Validate and persist ordered source observations and separate editable prompts with asset placeholders. Verify invalid ranges and unknown placeholders fail without importing storyboards, and analysis retries reuse the COS object.
- [ ] 2.2 Implement draft edit and project-asset mapping with tenant/project authorization on every referenced identity; verify foreign-project and foreign-tenant asset IDs are rejected without data mutation or point reservation.
- [ ] 2.3 Implement explicit transactional import from a confirmed draft version into existing project storyboards and asset bindings, retaining source video object path and source time range; verify import is idempotent or conflicts safely and subsequent analysis does not overwrite imported storyboards/results.
- [ ] 2.4 Add backend tests and API documentation for draft version conflicts, import authorization, source provenance, and non-destructive re-analysis; verify the recreation spec scenarios are covered.
- [ ] 2.5 Add product main and derived SKU three-view references using existing project asset and image-task mechanisms where compatible; verify one product supports a main set and two independent SKU sets, and an incomplete or foreign set cannot be imported or submitted for generation.

## 3. Dedicated frontend workspace

- [ ] 3.1 Add a permission-gated first-level `爆款复刻` route/menu entry adjacent to `视频拆剧`, plus route access handling; verify authorized members can open the route and unauthorized members cannot reach it via direct URL.
- [ ] 3.2 Build the share-link input, target project selection, import and analysis progress, and task history. Keep local upload available when import is disabled or fails. Verify paste accepts a supported link or share text containing one link, fallback keeps the same task, and tenant task history is isolated.
- [ ] 3.3 Build editable shot review with source-time preview, prompt/dialogue editing, target-project asset mapping, draft version awareness, and explicit import confirmation; verify cancelling review leaves project storyboards unchanged and confirming imports only the current draft version.
- [ ] 3.4 Add frontend service/types and focused page tests for tenant-scoped list, progress polling, upload rejection, draft edits, stale version conflicts, import confirmation, and retry; verify loading, empty, failure, and permission states render correctly.
- [ ] 3.5 Add product three-view preview, upload, explicit SKU derivation and selection to the recreation workspace; verify choosing a different SKU changes only the selected shot's product references and does not start video generation.

## 4. Existing generation and COS integration

- [ ] 4.1 Route imported storyboards through existing project video task creation, model validation, reference resolution, point estimation/reservation, execution log, retry, and task-center visibility; verify generation tests assert existing accounting lifecycle is used and cross-project requests reserve no points.
- [ ] 4.2 Persist source videos, uploaded replacement images, derived images, and generated video bytes through the existing COS upload/object-storage services and tenant/project object key conventions; verify tests confirm SQL rows contain object keys/metadata only and generation results use the existing COS writer.
- [ ] 4.3 Review object retention/deletion references for recreation drafts, imported storyboards, assets including product three-view sets, and generated tasks; add reference-guard tests proving cleanup cannot delete objects still in use.

## 5. Integration verification

- [ ] 5.1 Run focused recreation backend and frontend tests, backend migrations/schema validation, frontend lint/type checks, and the project OpenSpec validation; record exact commands and results in the change notes.
- [ ] 5.2 Walk the end-to-end flow with two tenants: paste a share link, verify import to COS, analyze the video, edit the prompts and map assets, import the draft, generate one shot, and retry one failed shot. Verify the other tenant cannot read task/media references, target asset changes reuse source analysis, and all image/video bytes remain in COS.
