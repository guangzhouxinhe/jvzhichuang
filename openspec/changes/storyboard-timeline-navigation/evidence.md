# P0 Evidence

## Baseline

- 2026-12-05 anonymous online resource review: `https://aigc.h-xz.cn/` returned 200; video route assets were `p__projects__production-workbench__video.cd0bad24.async.js` and `p__projects__production-workbench__video.b2055e41.chunk.css`.
- Online bundle confirms a 145px auto-fit, vertically scrolling card grid, existing sequential `onEnded` behavior, placeholder preview timer, local media metadata duration, and session selection by tenant/project.
- Login-state browser verification was unavailable because the existing Playwright Edge profile was occupied. SSH production read was unavailable because the configured key was rejected. These are explicitly unverified.

## Local implementation evidence

- Baseline command: `npm run test -- src/pages/projects/production-workbench/video-workbench-state.test.ts src/pages/projects/production-workbench/VideoPreviewPlayer.test.tsx src/pages/projects/production-workbench/video-workbench.test.tsx`
- Baseline result: 3 files, 28 tests passed.
- 2026-12-05 fresh focused results: 5 files, 45 tests passed (`video-timeline-state`, `VideoStoryboardTimeline`, `VideoPreviewPlayer`, `video-workbench-state`, `video-workbench`). This includes keyboard range seek, zoom/playhead return, pointer-cancel restoration, media identity reset, async seek isolation, episode-generation isolation, and task-drawer pause coverage.
- Fresh verification: `npm run tsc` passed; targeted Biome lint passed for the four touched timeline/workbench files; `npm run build` passed.
- 2026-12-05 continuation: added manual-scroll follow suspension, explicit playhead return, Home/End handling, visible focus styling, reduced-motion behavior, shorter-media seek clamping, and historical fallback URL pinning during refresh; focused workbench/timeline/player tests remain green.
- 2026-12-05 performance fixture: a 100-shot mixed ready/missing/estimated episode rendered with exactly two media-summary batches (<=50 IDs each) and one mounted `<video>`; no full-project history or per-shot metadata probing was started. This is a deterministic component/integration check, not a browser FPS benchmark.
- 2026-12-05 state reconciliation evidence: `reconcileSelectedStoryboardId` preserves an existing storyboard ID across insertion and selects the first remaining storyboard after deletion; `VideoPreviewPlayer` clamps restored time to a shortened measured duration; workbench tests keep a historical fallback URL stable while refresh returns new history data.
- Project-wide `npm run test -- src/pages/projects/production-workbench` is not green: 74 files/769 tests passed and 3 unrelated existing suites failed (`VideoAudioExtractionModal`, `StoryboardAssetReferenceEditor.voice`, `ContinuationShotSelection`). These failures are outside the timeline files and are not counted as acceptance.
- Project-wide `npm run lint` is not green because the dirty repository contains existing diagnostics in preview/free-creation and other files; the changed timeline/workbench files pass targeted Biome and TypeScript checks. `npx antd lint ./src` completed with 9 existing usage warnings and 0 deprecated/a11y/performance findings.
- Final focused command set: 5 core files, 50 tests passed; `npm run tsc`, scoped Biome lint and `npm run build` passed. Project-wide test/lint caveats above remain explicitly recorded rather than suppressed.
- Requirement audit: ordered proportional segments/filter highlighting (timeline tests); media identity/estimated duration/history fallback (state/player/workbench tests); cross-segment seek and race isolation (player/workbench tests); missing/failed media (player tests); scoped restoration (workbench/state tests); accessible scalable navigation (timeline tests plus CSS focus/reduced-motion); episode-output separation (workbench tests). Browser authenticated runtime and production backend remain unverified.
- Browser attempt: local dev server started successfully on `http://localhost:8000`, but the protected workbench redirected to `/user/login`; no test credentials or authenticated browser session was supplied. Therefore 6.2 remains intentionally incomplete rather than inferred from jsdom tests. The dev server was stopped after the attempt.
- Intended rollback scope is limited to the timeline/workbench files and their tests/style/OpenSpec evidence: `VideoStoryboardTimeline.tsx`, `video-timeline-state.ts`, `VideoPreviewPlayer.tsx`, `video-workbench-state.ts`, `video-workbench.tsx`, `video-workbench.css`, and corresponding tests/docs. No deployment was performed.
- Browser multi-viewport and 100-shot performance checks remain unverified; the occupied browser profile and lack of authenticated production access still block those checks. No deployment or paid operation was run.

## Duration and identity policy

- Current storyboard route exposes `currentShotVideoUrl`, `currentVideoUrl`, historical result `videoUrl`, result `coverUrl`, and planned `durationSeconds`.
- The player is the only currently verified source of media-measured duration (`loadedmetadata`); planned storyboard duration remains estimated when no active source is available.
- The implementation does not persist signed URLs, does not alter selected results, and does not issue generation, composition, selection, or download requests.
- 2026-12-05 follow-up: `video-workbench-state` now exposes a stable `mediaKey` based on bound/result identity rather than URL text; bound composed media no longer borrows a historical result cover. Navigation restoration stores only scoped episode, storyboard, local time, media identity and zoom, never the URL; malformed values are rejected.
- 2026-12-05 follow-up tests: 5 focused files, 43 tests passed after adding media identity, next-match, zoom, pointer-seek and pointer-cancel coverage; the timeline now restores drag-start position on pointer cancellation. TypeScript and all six changed-file Biome checks passed.

## Browser acceptance evidence (2026-12-05)

- A local-only validation harness served fixed bootstrap/workspace/media/task responses through `frontend/public/timeline-browser-sw.js`. It used no production credentials, no real media account, and no mutation handler; the harness was removed after capture. The invalid tiny data URL in the fixture was intentionally not treated as proof of real media playback.
- Screenshots and metric captures:
  - `browser-evidence/timeline-viewport-1440.png` / `browser-evidence/timeline-viewport-1440.json`
  - `browser-evidence/timeline-viewport-1920.png` / `browser-evidence/timeline-viewport-1920.json`
  - `browser-evidence/timeline-viewport-375.png` / `browser-evidence/timeline-viewport-375.json`
  - `browser-evidence/timeline-viewport-1280x600.png` / `browser-evidence/timeline-viewport-1280x600.json`
- All four metric captures reported `documentScrollWidth === documentClientWidth === viewport width` and `pageHorizontalOverflow: false`. The timeline intentionally retained an internal horizontal scroller: scroll widths were `1770` at 1440px/1920px/375px and `1770` at 1280x600, with the viewport client widths constrained to the available content area (`1302`, `1742`, `265`, and `1142`). This confirms browsing is contained in the rail rather than leaking page-level overflow.
- At 1440px and 1920px the player and rail were vertically separated; at 375px controls wrapped into two rows inside the content column and the rail controls wrapped without crossing the page edge. At 1280x600 the player ended at y=`325.56` and the rail began at y=`339.56`, leaving a positive gap. Primary workbench actions stayed within the viewport in every capture.
- The accessibility tree exposed `region "分镜时间导轨"`, labelled slider `本集时间 … 秒`, labelled state filter, labelled shot buttons, and `回到播放头`. A real browser `Home` key changed the cumulative slider to `0`, and `End` changed it to `35` for the fixed 40-second estimated episode. Selecting `ready` left all 8 shot segment buttons mounted (`display: flex`), proving filtering highlights rather than removes segments. The rail viewport accepted horizontal scrolling while the segment set remained intact. Exactly one `<video>` element was present when the ready clip was mounted.
- The browser resource log contained only the fixed bootstrap/workspace/media/version/task reads. No generation, composition, selection, download, or other write request was initiated during acceptance. The local harness did not proxy writes.
- These checks complete the local layout/accessibility/interaction portion of 6.2 and the requirement audit in 6.4. Production authenticated runtime, real signed media playback, backend permissions, and online deployment remain explicitly unverified; no deployment or paid operation was performed.

## Final focused verification (2026-12-05)

- `npm run test -- video-timeline-state.test.ts VideoStoryboardTimeline.test.tsx VideoPreviewPlayer.test.tsx video-workbench-state.test.ts video-workbench.test.tsx`: 5 files, 50 tests passed.
- `npm run tsc`: passed.
- Targeted `npx biome lint` on the seven timeline/workbench TypeScript files: passed. A broader `biome check` still reports formatting/import diagnostics in the dirty worktree; no formatter rewrite was applied.
- `npm run build`: passed. `openspec validate storyboard-timeline-navigation --strict`: passed.

## Release status (2026-12-05)

- This implementation was intentionally **not deployed**. The production release notes that existed in the dirty worktree are historical evidence from an earlier, superseded turn and are not an acceptance claim for this change.
- No backend restart, database migration, generation, composition, selection, download, or other production write was performed for the current implementation.

## Current local acceptance (2026-12-05)

- A local-only service-worker harness was used to enter the protected route without production credentials. The current page showed the condensed rail shape: ruler, horizontal duration-proportional cards, blue selected state, playhead, and four icon-only controls (`适应全集`, `缩小导轨`, `放大导轨`, `回到播放头`). No state filter or “下一个匹配” control remained, and the page had no document-level horizontal overflow.
- The browser interaction probe confirmed four mounted shot cards, selected-shot switching, one mounted `<video>`, a contained internal horizontal scroller, and a visible playhead. The fixture used an intentionally invalid tiny data URL; this is layout/interaction evidence only, not real media playback evidence.
- The service worker was unregistered and the temporary harness file was removed. The local dev server was stopped after verification. Production authenticated runtime and signed-media playback remain unverified pending a separately authorized online acceptance.

## Authorized frontend rollout (2026-12-05)

- After separate user authorization, `/opt/antv/current` was switched to `/opt/antv/releases/202612052020-timeline-navigation-v2`. The prior release `/opt/antv/releases/202612041345-d6d30789` was retained for rollback.
- The uploaded frontend archive matched the local SHA-256 `40811687bd9b51367f083e1c919846b76038557cd5abb14901851dd1a40ab35f`. The public homepage, main bundle, and video route JS/CSS each returned HTTP 200 and matched the local build byte for byte. The temporary browser fixture was absent from the deployed directory.
- The backend JAR is byte-identical to the prior release, `antv.service` remained active without a restart, and no database changes or media jobs were performed. The public capabilities endpoint returned 200; unauthenticated bootstrap returned 401, and the browser redirected the video route to login with the return path intact.
- Authenticated playback of existing production media and authenticated timeline interaction remain pending user acceptance.
