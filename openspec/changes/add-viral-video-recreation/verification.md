# Viral Video Recreation Verification

## Release baseline

- Production frontend/backend release: `/opt/antv/releases/2026122618-81b0cdb`
- Source commit: `81b0cdbe3410824a18a905dddac4d955bcbcd341`
- Public entry: `https://aigc.h-xz.cn/viral-recreation/`
- `antv.service`: `active`
- Flyway: `V259__viral_recreation.sql` applied

## Verified in the release

- Dedicated, permission-gated `爆款复刻` route with the existing creation-menu access checks.
- Local COS upload, supported-platform link parsing, model selection, analysis progress, task history, editable shot drafts, source-time preview, version conflict handling, retry, single-shot generation and FFmpeg export.
- Product main three-view sets and independent derived SKU three-view sets. Product object keys use the `products/{tenant}/{product}/{sku}/...` namespace and are not mixed with the asset-library namespace.
- Product/SKU view versions are frozen and revalidated server-side before import or generation.
- Existing project access checks, point estimate/reservation/settlement, video task execution and COS result writing are reused.
- Focused frontend tests (48), recreation backend flow tests (3), product-library flow tests, COS storage tests (30), migration/schema checks, clean frontend build and clean backend package passed.
- Playwright/Edge checks passed for route rendering, no horizontal overflow, sample comparison, shot switching/source-time seeking and unauthorized direct access (403).

## Remaining production gates

### Share-link retrieval

BugPK and TikHub have not passed the authorized-sample retrieval, complete-file, COS-write and model-readability gate. Automatic share-link downloading therefore remains disabled; local upload is the supported path. No scraping, session replay or bypass behavior was enabled.

### Video-understanding model

Read-only production query on 2026-12-26 found no enabled `VIDEO_UNDERSTANDING` model and no provider advertising `VIDEO_UNDERSTANDING` in `ai_provider.supported_types`. Existing providers expose text, image, video generation and voice capabilities only. The page shows `暂无可用的视频理解模型，请联系管理员配置。` and does not reserve analysis points or pretend a text model can analyze a video.

Enabling this gate requires an administrator to configure a real, authorized video-understanding provider/model through the existing AI service management flow, then run a short COS-backed analysis and verify model readability, usage accounting and failure recovery. No credentials or guessed model codes were added by this release.

## Acceptance status

The recreation workspace is live and safe for local-upload/product/SKU/generation flows. Full reference-video AI analysis and automatic platform-link import remain explicitly blocked by the two external configuration/authorization gates above.
