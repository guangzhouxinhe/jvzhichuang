# Findings & Decisions

## Requirements
- Plan phase one only: administrator provisioning and grants, no public SMS registration, no WeChat/payment/miniapp operations, private COS delivery. Preserve modules for recovery. No skill changes.
- Minimize application changes; document exact A/M/D files in future commits and explain changed behavior with concise comments.

## Research Findings
- AuthService.register verifies SMS, inserts user, then creates a session. Do not call it for administrator provisioning: it would replace the operator session.
- TenantMemberService has list/remove/leave/transferOwner, no account creation. PlatformTenantController has list/detail/assignTrial/updateStatus, no provisioning.
- TenantService.create binds the new tenant owner to CurrentPrincipal. Administrator provisioning must explicitly use the new account, without impersonating it.
- PlatformAdminBootstrap assigns a role only to an existing user. Empty databases need controlled initial-user creation after registration closes.
- AdminTenantGrantService already has administrator authorization, authenticator verification, idempotency, transactional grants and audit. Reuse it.
- TencentSmsProperties has unconditional @Validated/@NotBlank; AntShortTvApplication explicitly enables its binding. Conditional sender wiring alone will not remove startup dependency.
- CommercialPaymentLifecycleScheduler is already conditional on commercial.wechat.enabled. Keep subscription grant and AI accounting schedulers.
- MediaDeliveryGrantService constructs CdnTypeDSigner directly. ObjectStorageService already has public COS signing for models and downloads.
- CloudInfiniteProcessingService.token uses cdnTypeDKey for CI callbacks. Separate callback signing before making CDN configuration optional.
- MiniappSecurityConfig has a separate filter chain; a shutdown rule only in SecurityConfig is insufficient unless chain coverage is checked.
- Frontend login links to registration; SidebarAccount links to recharge. Route/menu hiding alone cannot disable APIs.
- Invitation creation supports phone numbers without existing users; acceptance requires the matching authenticated account. No SMS is sent by the inspected invitation flow. Internal operation recommends provisioning first, manually delivering credentials/link, then accepting as MEMBER.
- Code search found no password-change/reset business implementation; include minimal administrator reset with target-session revocation instead of deferring all recovery.
- Current COS credential adapter forwards key/token, not expiry; investigate actual expiry access before implementation. COS renewal must not blindly reuse the CDN two-hour threshold.

## Technical Decisions
| Decision | Rationale |
|----------|-----------|
| Package grants, no new balance API | Existing audited, authenticated flow already supports allocation |
| No schema migration by default | Reuse user, tenant, member, ledger and audit structures |
| Local immutable object keys | Change URL delivery without rewriting object records |
| Manual OpenSpec artifacts | CLI unavailable; no dependency installation needed for planning |
| Default account-only provisioning | Avoid unnecessary per-user teams; optional team creation and existing invitations cover both cases |
| Single-instance first administrator initialization | Avoid distributed initialization races with different configured phone numbers |
| Separate new deployment and migration acceptance | Historical migration work applies only when switching existing data/services |

## Issues Encountered
| Issue | Resolution |
|-------|------------|
| OpenSpec command unavailable | Manual artifact authoring; CLI validation not claimed |

## Resources
- openspec/changes/enable-internal-operation-phase-one/design.md

## First administrator implementation
- Legacy PlatformAdminBootstrap runs at startup and from authentication; both public grant methods now skip internal mode.
- New conditional ApplicationRunner has @Transactional on the externally invoked run method; account, role and audit participate in one transaction.
- Reuses RegisterRequest validation metadata via Validator.validateValue, existing PasswordEncoder and mappers; no SMS placeholder or registration call.
- Existing role assignment (even for a disabled account) stops first initialization; disabled selected accounts are rejected instead of silently reactivated.
- Task 1.4 is split into its own verifiable commit before provisioning; no frontend contract changes.

## Provisioning discovery
- TenantService.create performs no automatic trial grant and ties ownership to current principal. Extract its shared body behind an owner-explicit administrator-guarded entry, preserving original public behavior and attributing audit to the operator.
- Provisioning must not call AuthService.register (SMS and session creation). Reuse RegisterRequest field constraints through Validator.validateValue and the existing encoder.
- Account-only lookup needs a platform administrator exact-mobile endpoint; existing tenant listing cannot expose users without membership.
- Verified provisioning and invitation acceptance do not call automatic trial grants; trial assignment is a separate platformtenant endpoint, to be reviewed with commercial shutdown (task 1.11 remains pending).
- Final UI tests so far: 4 provisioning + 12 tenant page + 9 delivery/member/invitation + 9 login/detail = 34 passed. Backend: 6 internal provisioning/invitation + 4 original tenant + 7 existing invitation passed; added cancellation rejection assertion awaiting final focused run.

## Password reset batch
- AuthSessionService.invalidateAll already increments tokenVersion and revokes active sessions; reuse without modifying existing session logic.
- New reset service writes encoded password then invalidates sessions and audits inside one transaction; no account status change, no credential response/session issue.
- Next commercial discovery: disable POST tenant commercial/orders, POST order/refresh, POST platform orders/reconcile (provider calls), WeChat notify and /api/team-miniapps, /api/wechat/component, /api/miniapp operations; retain order GET/history, subscription/grants, platform catalog administration and drama-library CRUD. Exact security chains and scheduler paths still need symbol inspection before implementing the matrix.

## COS investigation started
- External restrictions committed as 3457fa7. TencentCosConfiguration contains nested TencentCloudCredentialsAdapter; it discards any expiry by converting Credential to BasicSessionCredentials.
- ObjectStorageService.modelAccessUrl already signs public Host before replacing internal URL host; expiry currently request-only, not bounded by temporary token.
- Local cached Tencent common 3.1.213 Credential javap shows only secretId/key/token, no expiry. DefaultCredentialsProvider lookup failed with cache permission error; approved read-only inventory found only that common jar. Need identify resolved SDK/provider jar before deciding expiry implementation; no expiry inference from arbitrary TTL.
- Correct resolved SDK is monolithic tencentcloud-sdk-java 3.1.1180 (previous rg inventory missed ignored cached jar). Its Credential adds Updater but exposes no expiry. CvmRoleCredential source reads metadata ExpiredTime into private int and refreshes within 300s; no public expiry getter. Default provider tries env, profile, CVM, then OIDC.
- Avoid reflection/private SDK access and avoid arbitrary TTL. Need explicit expiring snapshot provider for COS mode: read authoritative CVM metadata or explicit token+expiry together; static keys have no token expiry. CDN default provider compatibility must remain intact.
- MediaDeliveryGrantService unconditionally constructs CdnTypeDSigner and stores 7-day authorization; video threshold currently fixed CDN setting. Shared COS signer must bound stored/reported expiry and batch fast path consistently, not only ObjectStorageService.publicUrl.
- CI retry discovery: coordinator preserves existing callback hash on failed/stale retries. Independent key switching must select a matching legacy token before provider submission; existing callbacks authenticate from persisted hashes. ObjectStorageKeyFactory rejects absolute URLs, so historical URL conversion is not automatic.
- Actual COS SDK 5.6.227 offline test proves generatePresignedUrl ignores request.setCosCredentials; fixed-snapshot COSClient is required. CosDeliverySigner now creates/shuts down a signing-only fixed-credential client, signs public Host, clamps to authoritative expiry minus 30 seconds and truncates seconds. Real SDK signature test passes. Consider client reuse per snapshot only if performance requires; no network invoked for signing.
- Shared MediaUrlSigner now feeds grants, ObjectStorageService COS public/model/download links and drama playback effective expiry. Application grant expiry remains persisted authorization; response expiry is clamped per actual snapshot. MaterialFileAccessService returns /materials paths (authorized delivery downstream), but historical http(s) values pass through unchanged and need migration handling.
- Verified /materials/{tenant}/{project}/** invokes ProjectPermissionGuard before issuing grant. LegacyMediaUrlResolver maps only configured CDN/current bucket hosts and numeric project paths back to this route, strips old query signatures, rejects userinfo/ports/traversal/double-encoding, preserves unknown records. ObjectStorageService PostConstruct needed conditional CDN signer creation; now covered by explicit initialize in COS integration test.
- Complete Spring startup evidence now exists for COS without CDN credentials; credentials are deliberately fetched lazily, so this does not establish live CAM metadata access. Cover services have additional legacy origin parsing beyond MaterialFileAccessService and now use controlled resolver in COS mode.
