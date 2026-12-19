# Design

## Context

See `proposal.md` for motivation and scope. The application already has an independent video-decomposition page and asynchronous analysis/retry/accounting workflow. Project video generation already resolves structured storyboard references and stores generated video files in COS. `ObjectStorageKeyFactory` supplies tenant/project-scoped keys, and `ObjectStorageService` handles verified uploads, media access and storage operations. The new workflow needs shot-level source timing and confirmed import semantics that the read-only screenplay result does not provide.

## Goals / Non-Goals

**Goals:**
- Give recreation its own first-level menu item and dedicated task/review workspace.
- Reuse existing upload sessions, AI execution/point accounting, project access, storyboard editing, generation, task center and COS services where contracts fit.
- Isolate task data and media object references by tenant and authorized project.
- Store media bytes in COS, keeping only workflow data and object references in relational storage.

**Non-Goals:**
- Build a commerce catalog (listing, pricing, inventory) or generate a batch of videos automatically from all SKUs.
- Replace existing video decomposition or screenplay review flows.
- Create a second media bucket, a second video generation system, or persist media bytes/base64 in SQL.
- Promise frame-accurate recreation or exact reproduction of actors, motion, camera work, text, or audio.

## Decisions

See [Hypit 裁剪与前端规划](./hypit-integration.md) for the licensing gate, module boundaries, Studio interaction design, and proposed rollout. This is a planning supplement, not approval to vendor or deploy Hypit.

### Dedicated page, separate workflow contract

Add a first-level `爆款复刻` route adjacent to `视频拆剧` in the creation menu, following existing permission-driven menu visibility and request guards. Keep recreation task and shot-draft APIs separate from screenplay decomposition because the latter returns immutable screenplay text and has different review/import semantics. Reuse its verified COS upload sessions and the existing `VIDEO_UNDERSTANDING` model routing and AI call accounting where the request/result contracts permit. Add only the recreation-specific task lifecycle, editable shot structure, source time range and source-asset mapping needed by the new flow.

### Project selection and tenant boundary

Bind each task to the current tenant and an authorized target project. Require the active member/project access checks on every list, detail, edit, retry, import, asset mapping and generation operation. Validate upload-session ownership and every asset/storyboard ID against the same tenant/project before mutating state or reserving points. Use tenant-scoped database queries and tenant/project composite indexes/constraints for recreation records. Do not expose a task merely because its numeric ID is known.

### External share-link import: Douyin first

**Channel selection.** [Kickart's high-similarity API](https://docs.volcengine.com/docs/creative-agent/viral-similarity-api?lang=zh) requires a directly readable media URL in `ref_video`; it does not resolve a Douyin share page into a file. Use two third-party candidates, not Douyin official download APIs. Verify each supplier's terms cover server-side retrieval, COS storage and AI analysis of owned or licensed works before enabling that supplier. No page scraping, session replay or attempts to bypass access restrictions.

- **Primary: BugPK.** Use the dedicated [Douyin resolver](https://api.bugpk.com/doc-douyin.html), `GET https://api.bugpk.com/api/douyin` with query `url`, rather than its multi-platform endpoint. It is advertised as public/free. Its published `type: live` example has `data.url` and `data.video_backup` set to `null`; it is not proof of ordinary-video delivery. Verify the ordinary-video response type, media fields, stable work ID source, business error meanings, download behavior and production usage limits with authorized samples. Do not use images, live-photo clips or `author.id` in place of the original video or its work ID.
- **Fallback: TikHub.** Use the [Douyin Web share-link endpoint](https://docs.tikhub.io/257556744e0), `GET /api/v1/douyin/web/fetch_one_video_by_share_url`, with `share_url` and a server-side Bearer token. Its generic work-data schema does not guarantee a downloadable media field; verify it separately. [Published endpoint metadata](https://api.tikhub.io/api/v1/tikhub/user/get_endpoint_info?endpoint=%2Fapi%2Fv1%2Fdouyin%2Fweb%2Ffetch_one_video_by_share_url) lists a base price of USD 0.001 per request and discount eligibility. Unavailable works may still be billed when returned as HTTP 200 with `filter_detail`. Neither pricing nor API success proves media delivery.

**Link-to-file flow.**

1. Extract exactly one HTTPS URL from pasted text; accept `v.douyin.com` shares and `www.douyin.com/video/...` work pages. Check tenant membership, project access and source-use confirmation, then create a project-scoped import task. Send only the extracted URL to the selected provider's fixed endpoint. Use one worker and one common download/validation/COS path; only the request and response mapping differ by provider.
2. Check both HTTP status and response body. Require a stable work ID and candidate HTTPS video URL. Match a known input work ID against the resolved work. For short links, prove the work ID comes from a verified response field or the official Douyin redirect target; if testing requires following the short link, allow only redirects between the approved Douyin share/work hosts and do not scrape page bodies. Do not guess fields from example responses or accept cover/embed URLs as files.
3. Fetch candidate media into a bounded temporary file. Allow only media hosts confirmed during validation; revalidate redirects and block private/internal destinations, DNS rebinding and credential forwarding. Apply transfer deadlines and a size cap even without `Content-Length`. Using the existing media inspection pattern, check container, video track, duration and dimensions. Require a complete standalone video in an analysis-supported container with audio preserved when present; reject HTML, images, playlists and truncated files.
4. Try BugPK first. Switch once, in the same task, only when a validated failure mapping identifies a channel problem: network timeout, rate limit, upstream 5xx, unusable response for an otherwise eligible video, or an expired/broken media URL not caused by an access restriction. Do not switch on invalid input, private/deleted/restricted/non-video works, unknown business errors, security validation failures, file-limit rejection, COS errors or analysis errors. No parallel lookups, automatic loops or repeat TikHub calls after an ambiguous timeout; deduplicate concurrent submissions within the same tenant/project. Switch only if TikHub is enabled and the paid fallback budget allows it. Record provider, outcome and fallback reason as metadata; do not log credentials, raw share text or temporary media URLs.
5. Use `ObjectStorageKeyFactory.projectOriginal` and `ObjectStorageService.uploadOriginal` to write and verify the tenant/project COS original. Remove temporary files on failure or completion. Persist stable platform/source ID, object key, file metadata and stage, not video bytes. Only after COS verification may `ModelAccessibleVideoUrlResolver` sign the object for analysis. Analysis retries reuse the verified object without a supplier lookup. If both channels fail, or fallback is disabled, offer local upload. Failed import makes no model call and reserves no analysis points, but supplier queries may still incur charges.

**Go/no-go.** Independently test each supplier from the target deployment network with the same 5 owned or licensed video samples across short/full links, at least two source accounts, and a mix of durations. For each sample, record redacted work-ID and media field evidence, complete decodable file, matching COS metadata and model-side readability. Test a restricted/unavailable work and a non-video link; neither may fall through to the other supplier or model accounting. Record actual costs, failure codes and production-use terms. BugPK must pass before automatic import is enabled; an unverified TikHub fallback stays off without blocking verified BugPK-only import. Before enabling TikHub, simulate BugPK timeout, rate limit and unusable media to verify a single fallback call, and simulate both channels failing to verify the local upload path.

### Shot analysis and prompt drafts

At execution time, sign the verified COS object with the existing model-access URL resolver. Pass that URL with a recreation-specific analysis instruction through the existing video-understanding path. The initial approach is one call returning ordered shots with separate source observations and editable generation prompts. Observations record source time ranges, visible composition, camera movement and actions, audible dialogue, and identifiable source assets. Prompts preserve shot direction and timing while representing replaceable subjects by stable placeholders. Mark ambiguous evidence for manual review. Validate ranges and placeholder consistency before publishing the draft. Changes to the target asset or SKU reuse the draft observations and update references through the existing prompt compiler without starting another video analysis.

### Confirmed import into existing storyboard production

Store draft shots with stable IDs, order, source start/end positions, editable prompt/dialogue/visual fields and source-to-project asset mappings. Draft editing remains separate from project storyboards. Import is an explicit, transactional operation that validates the draft version, project access and asset ownership before creating/updating storyboard rows and bindings. Store source video object path and source time range as storyboard provenance so the video workbench can locate the reference segment. Subsequent analysis creates a new draft version; it does not rewrite imported storyboards or their generation results.

### COS is the media byte store

Use the existing verified upload-session flow and `ObjectStorageKeyFactory` tenant/project namespaces for source videos and replacement image uploads. Use the existing object-storage generation path for derived images and generated video results. Relational rows may hold object keys, content type, size, dimensions/duration, ownership, task state, prompts, shot timing, asset links and execution references. They must not hold source/generated media bytes, base64 data, or frequently rewritten media-content copies. Do not add a second COS client or bypass object verification. Any object cleanup must use existing reference checks and must not delete an object still referenced by a draft, project asset, storyboard, or generation task.

### Product reference sets and derived SKUs

Keep one main three-view set per product and one independently selectable set per derived SKU. Each set identifies front, side and back views for the same product appearance. A user can supply the views through the existing image upload path or explicitly request a derived set using the main set and the SKU's visual differences as input to the existing image task path. Reuse the project's asset/visual-variant conventions where they fit; keep the product-to-SKU relation and view references as recreation metadata rather than adding a commerce catalog.

Bind each product replacement to the selected main set or exact SKU and view-set version. Validate tenant/project ownership and completeness before import and before submitting generation. Compile references from only that set, applying existing model limits; do not silently substitute a missing view from the main set or another SKU. Updating one set does not change the references already captured in submitted tasks. Store and serve all view images through existing tenant/project COS paths; retain referenced versions under the existing cleanup guards.

### Reuse existing generation and accounting

After import, submit shot generation through the existing project-scoped video task service, reference validation/compiler, point estimation/reservation/settlement and task center. Store results through the existing COS result writer. This preserves provider/model limits, retry behavior, execution snapshots and existing user-visible task history rather than introducing parallel billing or video execution.

## Risks / Trade-offs

- [Video understanding may return coarse or inconsistent timestamps] → Keep shot ranges editable, validate range ordering/bounds, and show the original video at the selected range before import.
- [Some provider outputs may not match a stable shot schema] → Validate and persist raw provider evidence using existing execution diagnostics; fail the draft stage without partially importing project storyboards.
- [A draft can become stale while the project changes] → Bind to a draft version and revalidate project access, asset ownership and import preconditions inside the import transaction.
- [COS upload succeeds but task creation fails] → Preserve existing upload-session verification and use explicit cleanup/retention behavior; never treat database rollback as deleting the COS object.
- [Large reference files can increase analysis cost] → Estimate points and apply existing provider duration/file constraints before reserving and submitting analysis.
- [A playable share page may not offer authorized access to video bytes] → Verify each platform with authorized samples and expose a clear import failure with a local upload fallback.

## Migration Plan

1. Add additive tenant-scoped recreation task/draft-shot metadata tables and menu permission seed data. No existing media object is copied or rewritten.
2. Deploy APIs and workers with task creation disabled until the schema and routes are available.
3. Deploy and enable the dedicated page and permission for authorized tenant members.
4. Roll back by disabling/removing the menu permission and worker. Preserve COS objects and task records for audit/retry; do not perform bulk object deletion as part of rollback.

## Open Questions

- BugPK primary and TikHub fallback are not yet enabled. BugPK ordinary-video response fields and production-use limits, TikHub media field and actual charges, and both suppliers' usage terms remain release gates.
- Final video-understanding provider/model and any provider-specific maximum duration require a sample-based quality and cost check before implementation is frozen. This does not change the single-source-video, single-target-project workflow contract.
