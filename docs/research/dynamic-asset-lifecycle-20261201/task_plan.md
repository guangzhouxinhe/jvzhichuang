# Task Plan: Dynamic Asset Lifecycle Audit

## Goal
Audit and implement the approved dynamic asset lifecycle roadmap R0-R5, preserving current business behavior, durable source media, independent requests/billing and concurrent work. Phases 1-7 delivered the audit/strategy; Phase 8 completed the separately authorized cleanup of 42 provider assets, preserving 8 groups. On 2026-12-02 the user authorized development in native goal mode. Deployment, paid validation and further remote deletion remain separate authorization gates.

## Next Step
Resolve the pending isolated-worktree consent, then preserve required dirty-source dependencies and execute r1-generation-plan.md after R0 contract review. Fresh local baseline51 passed. Preserve the original checkout and shared planning pointer; external R0 release gates remain unverified.

## Current Phase
Phase 9: R0 Development Baseline and Implementation Contracts

## Phases

### Phase 1: Requirements & Discovery
- [x] Understand user intent: comprehensive module-by-module exploration and planning
- [x] Identify constraints: dirty shared tree; no code changes, deployment, paid calls, or remote deletion
- [x] Document prior findings and evidence boundaries
- **Status:** complete

### Phase 2: Module Evidence
- [x] Audit pool, client, manual ingestion, workers and tests
- [x] Audit normal video generation, automatic recovery and free creation
- [x] Audit continuation clips, reservations and chained runs
- [x] Audit archive/delete/restore, source assets, storage, UI and observability
- **Status:** complete

### Phase 3: Synthesis and Roadmap
- [x] Distinguish confirmed code behavior from runtime hypotheses
- [x] Produce per-module impact and cross-module failure scenarios
- [x] Define minimal phased changes and dependency order
- [x] Define concrete acceptance cases and rollout safeguards
- **Status:** complete

### Phase 4: Testing & Verification
- [x] Verify source references and challenge high-risk findings
- [x] Verify module coverage and existing test gaps
- [x] Validate document structure and record checks actually run
- **Status:** complete

### Phase 5: Delivery
- [x] Review final audit and roadmap
- [x] Deliver linked Chinese documents and concise module summary
- **Status:** complete

### Phase 6: Second Review and Bucket Copy Coverage
- [x] Trace bucket copy, same-bucket promotion and their consumers
- [x] Review overlooked cross-module implementation contracts
- [x] Add evidence-backed gaps, roadmap gates and acceptance cases
- [x] Validate document references and report limits
- **Status:** complete

### Phase 7: Consolidated Strategy Revision
- [x] Reconcile prior audit, supplementary review and latest user clarification
- [x] Consolidate the master roadmap and module impact/response matrix
- [x] Add independent multi-user character-image and billing/cancellation acceptance cases
- [x] Validate cross-document consistency and distinguish planning from implementation
- **Status:** complete

### Phase 8: Authorized One-Time Virtual Library Cleanup
- [x] Reestablish production login without persisting the supplied password
- [x] Reconcile remote inventory and current protected references; identify 29 assets with unproven ownership
- [x] Safely delete authorized idle provider copies and reconcile exact local bindings, or report protected blockers
- [x] Verify remaining inventory and application health; record operations without secrets
- **Status:** complete

### Phase 9: R0 Development Baseline and Implementation Contracts
- [x] Activate native goal mode with local-development scope and separate production gates
- [x] Read the approved roadmap, supplementary review and A01-A64 acceptance matrix
- [x] Identify the dirty feature branch, current HEAD and implementation dependencies
- [ ] Confirm workspace isolation and preserve the required source baseline
- [x] Run fresh pool/manual/recovery/copy baseline tests and record exact results
- [ ] Specify identity, generation, provider scope, lock order, preparation/cancellation, copy evidence and lifecycle contracts
- [ ] Map executable tasks and acceptance IDs; list unverified cloud/runtime gates explicitly
- **Status:** in_progress

### Phase 10: R1 Identity and Generation Safety
- [ ] Add failing tests for shared image identity, tenant/project/version isolation and late responses
- [ ] Implement scoped identity, generation/operation fencing and consumer linkage
- [ ] Reconcile provable manual ownership without deleting unknown historical resources
- [ ] Verify and review R1 with active deletion disabled
- **Status:** pending

### Phase 11: R2 Preparation and Recovery
- [ ] Unify manual/recovery preparation and ordinary-generation mapping reuse without forcing URL registration
- [ ] Preserve independent waiters, consumers, cancellation, unknown-state protection and billing
- [ ] Implement copy/registration recovery from trusted durable evidence without paid regeneration
- [ ] Verify and review R2 including role-image multi-consumer scenarios
- **Status:** pending

### Phase 12: R3 Continuation Readiness
- [ ] Prepare fresh chained-run tails and frozen image versions before each step
- [ ] Preserve atomic reservation-to-consumer transition, source version and unknown-state recovery
- [ ] Verify two/three-step runs, cancellation/restart/race cases without paid calls
- **Status:** pending

### Phase 13: R4 Lifecycle Admission and Durable Cleanup Intent
- [ ] Add transactional lifecycle version and durable archive/soft-delete intent
- [ ] Gate new production while preserving accepted result storage, callbacks, cancellation and settlement
- [ ] Verify archive/reopen, shared consumers and old-worker races
- **Status:** pending

### Phase 14: R5 Controlled Reclamation and Delivery
- [ ] Add class-prioritized bounded reclamation, dry-run/allowlist controls and stage observability
- [ ] Update existing UI status/retry presentation without misleading regeneration actions
- [ ] Run cross-module regression, relevant MySQL/browser checks and independent review
- [ ] Report each A01-A64 outcome with evidence and explicitly unexecuted external checks
- [ ] Prepare gated rollout/rollback documentation without production activation
- **Status:** pending

## Decisions Made
| Decision | Rationale |
|----------|-----------|
| Isolated docs/research directory; explicit plan file paths | Do not change another task's shared planning pointer |
| Preserve COS originals and business records | Provider cache eviction is not business asset deletion |
| Source audit, not deployed-state assertion | Current workspace contains concurrent uncommitted changes |
| User authorized local R0-R5 development in goal mode on 2026-12-02 | Development is now in scope; deployment/paid calls/new remote deletion remain separate |
| Do not derive a clean baseline from HEAD alone | Required continuation code and V182-V191 migrations are currently untracked/dirty |

## Errors Encountered
| Error | Resolution |
|-------|------------|
| openspec CLI unavailable during preceding exploration | Inspect existing OpenSpec artifacts directly; do not install tools |
| Subagents fail with unsupported_encrypted_agent_content | Audit inline; do not retry an identical incompatible dispatch |
| rg cannot expand wildcard path arguments on Windows | Use -g filters on a directory |
| Maven sandbox could not resolve cached parent POM | Escalated offline rerun succeeded, 55 tests passed |
| Initial combined reference scan matched zero references | Rejected incomplete check; corrected scan validated 63 references |
| Second-review Maven sandbox could not read cached parent | Approved offline run passed; no remote dependency fetching |
| Requested cleanup test class name did not exist | Did not count it; found actual PersistenceTest and ran separately |
| Broad search truncated / guessed metrics filename absent | Narrowed to source symbols and found CosStorageMetrics by filename search |
| SSH alias unresolved / initial password authentication failed | Direct IP and user clarification restored login; credentials not persisted |
| Production recovery query used free_creation_id | Schema inspection showed source_creation_id/retry_creation_id; corrected read-only query |
| Standalone helper lacked MySQL root defaults | Explicit existing /root/.my.cnf restored SELECT 1; no credential printed |
| antv SIGTERM143 produced failed state with MainPID0 | EXIT trap restored service; normalize failed state only after verifying no process |
| Immediate post-delete inventory still contained one asset | Stopped safely; later read confirmed deletion; bounded polling and explicit approved-set continuation added/tested |
| Guessed application-test.properties absent | Actual test configuration is backend/src/test/resources/application.yml using isolated H2/mock provider |
