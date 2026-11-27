# Task Plan: Phase One Internal Operation Proposal

## Goal
Implement phase one in verified batches, prioritizing new files and minimal existing-file integration.

## Next Step
User requested a checkpoint before continuing. Resume from docs/handoff-20261124.md: verify CAM permission for XinheAssetsCVMRole on the new COS bucket, then restore and verify all 150 cached style display images. Do not mark live acceptance complete.

## Current Phase
Phase 13 (Integrated verification and runbook)

## Phases

### Phase 1: Requirements & Discovery
- [x] Understand user intent
- [x] Identify constraints
- [x] Document in findings.md
- **Status:** complete

### Phase 2: Planning & Structure
- [x] Define approach
- [x] Create project structure
- **Status:** complete

### Phase 3: Proposal Authoring
- [x] Write proposal, design, scenarios and implementation tasks
- [x] Record expected file changes, comments and commit rules
- **Status:** complete

### Phase 4: Plan Verification
- [x] Verify referenced paths and requirement coverage
- [x] Distinguish planned tests from executed checks
- **Status:** complete

### Phase 5: Delivery
- [x] Review outputs
- [x] Prepare linked delivery summary
- **Status:** complete

### Phase 6: Review Revisions and Phone Invitations
- [x] Replace mandatory account-plus-team creation with optional tenant creation
- [x] Add explicit no-SMS invitation flow and minimum password recovery
- [x] Refine administrator initialization, COS expiry investigation and endpoint shutdown matrix
- [x] Split commits and new-deployment versus migration acceptance
- [x] Verify consistency across proposal, design, tasks and scenarios
- **Status:** complete

### Phase 7: Registration Implementation Batch
- [x] Prepare branch and build tools
- [x] Implement conditional SMS and registration capability with minimal existing-file wiring
- [x] Pass focused backend/frontend tests and required lint checks
- [x] Commit exact A/M/D inventory
- **Status:** complete

### Phase 8: First Administrator Initialization
- [x] Implement transactional three-state bootstrap and guard legacy grants
- [x] Verify bootstrap, rollback and external-mode compatibility
- [x] Record exact A/M/D and commit
- **Status:** complete

### Phase 9: Administrator Provisioning and Invitations
- [x] Implement account-only provisioning and optional new-owner tenant with authorization and transaction
- [x] Add provisioning/lookup UI and no-SMS invitation guidance
- [x] Verify permissions, rollback, session preservation and invitations; commit exact inventory
- **Status:** complete

### Phase 10: Administrator Password Recovery
- [x] Add administrator reset with existing session invalidation and audit
- [x] Add account lookup reset form and security/session tests
- [x] Run required checks and commit exact inventory
- **Status:** complete

### Phase 11: External Operation Restrictions
- [x] Record exact endpoint/security/scheduler matrix
- [x] Restrict external operations and expose shared frontend capabilities
- [x] Verify retained grants/accounting and disabled-route side effects; commit
- **Status:** complete

### Phase 12: COS Delivery
- [ ] Verify credential expiry source and inventory delivery callers
- [x] Implement shared COS signing, mode validation and CI callback key separation
- [ ] Verify expiry/renewal/CDN compatibility and document live-cloud acceptance gaps
- **Status:** in_progress

### Phase 13: Integrated verification and runbook
- [x] Build production frontend and executable backend JAR
- [x] Write internal operation runbook with actual limits and recovery conditions
- [ ] Complete remaining local tests, rollback rehearsal and real-environment acceptance
- **Status:** in_progress

## Decisions Made
| Decision | Rationale |
|----------|-----------|
| Planning only | User requested an implementation plan before code changes |
| Implementation authorized | User subsequently requested step-by-step execution |
| Prefer new files | Existing files only receive necessary wiring, routes and calls |
| Reuse existing services | Avoid new billing, permissions or storage frameworks |

## Errors Encountered
| Error | Resolution |
|-------|------------|
| OpenSpec CLI not available | Author compatible artifacts manually; report CLI validation unavailable |
