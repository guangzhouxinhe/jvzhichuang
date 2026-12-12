# R1 Generation Safety Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Workspace approval is pending; this file is not evidence that code was implemented.

**Goal:** Prevent late provider responses and stale inventory from changing a newer resource incarnation, and prevent consumers/bindings from crossing provider scope or generation.

**Architecture:** Extend the existing Pool and database records; retain its account lease, quota, admission and task lifecycle. Use short conditional database transitions and a durable operation record surrounding external IO. Preserve the existing public preparation/creation signatures until their scoped replacements and callers are migrated together.

**Tech Stack:** Java17, Spring Boot3.3.5, JdbcTemplate/TransactionTemplate, Flyway, MySQL, JUnit/Mockito/H2.

**Spec:** `implementation-contract.md` sections2-3, `roadmap.md` R1/G02/G03; acceptance A12/A13/A21/A49/A50/A54/A64. This is the first R1 deliverable, not the complete R1-R5 implementation plan.

## Global Constraints

- No production deployment, paid generation, new remote deletion, COS mutation or cloud configuration changes.
- Preserve other uncommitted changes; do not stage/commit the entire existing Pool/Client diff as this task's work.
- No database row lock is held during external IO in production paths. H2 tests that already use an enclosing rollback transaction are not proof of that invariant.
- Keep 45/40/50 thresholds, 21-second admission and current inference quotas unchanged in this task.
- Unknown creation is never retried as a fresh generation solely because a lease or HTTP deadline expired.
- CAS failure never mutates the current resource or binding; it does not discard the old operation's evidence.
- New lifecycle-driven deletion remains disabled. No COS files are candidates.
- Changes must preserve call sites in manual ingestion, storyboard recovery, free creation and continuation.

## Baseline and File Ownership

The current checkout is dirty at `6d32b93965d15ba814fc6ca32db7960d1daf623c`; V182-V191 and continuation files are required untracked dependencies. Ask/resolve the pending workspace choice before business-code edits. Re-scan migrations at implementation time; do not reserve V192 without rechecking.

Owning files:

- `backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java`: capture, admission, conditional state transitions, scoped pin and reconciliation.
- `backend/src/main/java/com/antshorttv/avatar/ArkAssetClient.java`: existing two-argument getAsset is already present; use it, do not overwrite concurrent tail support.
- `backend/src/main/java/com/antshorttv/avatar/VirtualAvatarService.java`: capture before polling, claim-safe task/binding completion.
- Append-only migration under `backend/src/main/resources/db/migration`: resource/consumer/binding generation and operation evidence.
- Tests: existing `ArkAssetPoolTest`, `ArkAssetClientTest`, `VirtualAvatarServiceTest`; add an isolated non-transactional concurrency class if needed so production commit boundaries can be observed.

## Task 1: Reproduce Late Delete Corruption Before Changing Schema

**Interfaces:** Preserve existing `maintain()`, `deleteAsset(project,id)` and `pinVideo(taskId,snapshot)`. This task introduces no new callable API.

- [ ] Add this deterministic regression in `ArkAssetPoolTest`; the stub models a deletion returning after reconciliation/rebuild changed the live row.

```java
@Test void lateDeleteMustNotEvictARebuiltRow() throws Exception {
    when(client.listAssets("second-project")).thenReturn(List.of());
    for (int i = 0; i < 45; i++) assets.add(asset("asset-" + i));
    long resource = managed("asset-0");
    doAnswer(call -> {
        assets.removeIf(n -> n.path("Id").asText().equals("asset-0"));
        assets.add(asset("asset-next"));
        jdbc.update("update ark_managed_resource set provider_id='asset-next',"
            + "status='ACTIVE',created_at=now(),last_used_at=now() where id=?", resource);
        return null;
    }).when(client).deleteAsset("default", "asset-0");
    pool.maintain();
    assertThat(jdbc.queryForObject("select status from ark_managed_resource where id=?",
        String.class, resource)).isEqualTo("ACTIVE");
    assertThat(jdbc.queryForObject("select provider_id from ark_managed_resource where id=?",
        String.class, resource)).isEqualTo("asset-next");
    verify(client, never()).deleteAsset("default", "asset-next");
}
```

- [ ] Run `mvn -o -f backend/pom.xml -Dtest=ArkAssetPoolTest#lateDeleteMustNotEvictARebuiltRow test` using the existing local Maven executable. Expect assertion failure: current code writes EVICTED by row ID. Compilation/dependency failures do not count as red.
- [ ] Implement the minimal predecessor check in `evicted`: update only expected scope/project/providerId/status; only clear bindings when exactly one row changed. This first check is not sufficient for ABA where the provider ID repeats, which Task2 covers.

For delete callers, pass the newly claimed DELETING row/version, not the pre-claim ACTIVE scan map. For a confirmed GetAsset NotFound outside deletion, use the actual captured query state. A blanket `status='DELETING'` predicate would incorrectly disable legitimate missing-resource reconciliation; a stale `status='ACTIVE'` predicate would reject every successful delete.

```sql
update ark_managed_resource
set status='EVICTED',error_message=null,updated_at=now()
where id=? and scope_key=? and provider_project=?
  and provider_id=? and status=?;
```

- [ ] Run the regression and existing deletion/UNKNOWN tests. Review any behavior changes before proceeding; do not mark A49 complete yet.

## Task 2: Durable Generation and Operation Fences

**Consumes:** Current transaction manager, Pool resource row, legacy unique(scope,project,type,owner), current task/consumer relationships.

**Produces:** An immutable operation capture used by create/delete/query/reconcile. Proposed Java value lives inside Pool unless a second real owner needs it:

```java
record ResourceVersion(long id, String scope, String providerProject,
                       long generation, String operationToken,
                       String providerId, String expectedStatus) {}
```

Migration additions:

```sql
alter table ark_managed_resource add column generation bigint not null default 0;
alter table ark_managed_resource add column operation_token varchar(64) null;
alter table ark_asset_consumer add column resource_generation bigint not null default 0;
alter table asset_visual_variant add column virtual_avatar_resource_id bigint null;
alter table asset_visual_variant add column virtual_avatar_generation bigint null;
create table ark_resource_operation (
  operation_token varchar(64) primary key,
  resource_id bigint not null,
  resource_generation bigint not null,
  action varchar(16) not null,
  scope_key varchar(128) not null,
  provider_project varchar(255) not null,
  provider_id varchar(255) null,
  provider_name varchar(128) null,
  status varchar(32) not null,
  error_code varchar(128) null,
  created_at timestamp not null default current_timestamp,
  updated_at timestamp not null default current_timestamp
);
create index idx_ark_operation_resource on ark_resource_operation(resource_id,resource_generation);
```

Operation states: `DECLARED`, `SUCCEEDED`, `REJECTED`, `UNKNOWN`, `LATE_SUCCEEDED`, `LATE_REJECTED`, `LATE_UNKNOWN`. These describe provider evidence only; resource readiness still uses existing resource statuses. No signed URL or raw provider payload goes in the journal.

- [ ] Add the migration/schema test, verify legacy resource/consumer rows default to generation0 and historical task fields remain unchanged.
- [ ] Extend the Task1 race to set `generation=generation+1` and restore the same providerId before the old response arrives. Expect new ACTIVE generation to survive; this must fail without generation CAS even when Task1 passes.
- [ ] Add create-success, create-timeout, query-Active, query-Failed and delete-rejection late-response cases. Assert current generation/providerId/status/binding remain intact and old-operation evidence persists.
- [ ] In a short transaction, claim creation only from NEW or EVICTED, increment generation, allocate token, persist per-operation provider name, insert DECLARED journal record, and set SUBMITTING. Persist this before IO. Existing UNKNOWN retains its old token/name and cannot advance.

```sql
update ark_managed_resource
set generation=generation+1,operation_token=?,provider_name=?,
    status='SUBMITTING',provider_id=null,error_message=null,updated_at=now()
where id=? and scope_key=? and provider_project=? and generation=?
  and status in ('NEW','EVICTED');
```

- [ ] Use a name derived from the durable token, not just owner_key: title prefix limited to20 characters plus `-av-` plus32 hex token characters fits the existing64-character client limit. Legacy UNKNOWN names remain unchanged for reconciliation.
- [ ] Persist response evidence for the captured token, then conditionally project the outcome to the resource using id/scope/project/generation/token/expectedStatus. Do not overwrite a newer journal success with a later failure from another handler.
- [ ] Capture candidates before inventory IO. Reconcile only those captures, not a fresh post-IO list of newly SUBMITTING/DELETING resources. Verify newly created resources absent from an older inventory are not evicted/adopted.
- [ ] Run Pool plus manual/recovery/free-creation tests, then review the journal and CAS paths. Existing rollback-style tests are supplemented by committed-row tests for the pre-IO evidence boundary.

## Task 3: Scoped Consumer and Binding Acquisition

**Consumes:** `ResourceVersion`; two-argument `ArkAssetClient.getAsset(String projectName,String id)` already exists.

**Produces:** Pool internal pin accepts the expected resource version/providerId. Public `pinVideo`/`pinFreeCreation` remain entry points; task ownership is resolved from the actual task/creation row, not trusted solely from snapshot fields.

- [ ] Add two resources with the same providerId in default and second-project, and tasks in distinct tenant/project ownership. Test exact scoped acquisition; ambiguity without frozen scope must fail safely instead of selecting the first row.
- [ ] Add an ordinary role-image pin test matching the tail safety: after discovery but before pin, change providerId/generation. Assert zero consumer insertion for the stale version, and no new video submission.
- [ ] Add idempotent double pin: one task/current generation gives one consumer; another task gives a second consumer. A task trying to overwrite its live old-generation association is rejected unless a validated preparation transition authorizes it.
- [ ] Under the resource lock, reload full current row, compare scope/project/generation/providerId and allowable state, then insert consumer generation. Final video consumers require ACTIVE; persistent preparation waiters may protect pending states but never DELETING. Do not use an unrestricted upsert that silently moves an existing live consumer.
- [ ] Manual poll captures the managed version before IO; completion updates task only with its claim token and binds variant only after its frozen source and resource version remain current. A failed CAS must not mark the business task successful with a stale binding.
- [ ] Bind `virtual_avatar_asset_id/resource_id/generation` together. Clear new bindings only when all3 match and tenant/project match. Legacy ID-only bindings require unique provable project ownership; no global ID-only update.

```sql
update asset_visual_variant
set virtual_avatar_asset_id=null,virtual_avatar_resource_id=null,
    virtual_avatar_generation=null,updated_at=now()
where tenant_id=? and project_id=? and virtual_avatar_asset_id=?
  and virtual_avatar_resource_id=? and virtual_avatar_generation=?;
```

- [ ] Test simultaneous old image replacement and old deletion with the new binding intact. Verify free-creation resources cannot clear a project variant.
- [ ] Run manual, recovery, ordinary-reference and continuation tests, then review caller compatibility and permission isolation.

## Task 4: Claim-Time Revalidation and Integration Gate

**Consumes:** Captured resource generation and scoped consumer protection.

**Produces:** One deletion claim path shared by high-water reclamation and unused tails, without expanding deletion eligibility.

- [ ] Test an old scan candidate that becomes recently used, pinned, UNKNOWN, or a new generation before claim. Under-lock re-read must reject it; `inUse(oldMap)` alone is insufficient.
- [ ] Delete claim transaction reloads current row, verifies expected generation/providerId/state, current protection and candidate reason, then writes DELETING/token/journal. After commit, perform provider IO; on response apply Task2 CAS.
- [ ] Re-read exact expected provider ID in pin transaction for ordinary pictures as well as tails. Verify pin-first blocks deletion, delete-first blocks pin, rollback leaves neither a submitted task nor an unprotected accepted request.
- [ ] Add no-row-lock-during-IO test: block the mock client with a latch and use a separate connection to acquire/release the resource/project row lock. Use time-bounded futures and always release latches in finally. Run this in committed transactions, not the class-level rollback transaction.
- [ ] Run all affected suites and migration tests. Record which A12/A13/A21/A49/A50/A54/A64 assertions are now proven, and which remain dependent on R2/R3/R4 or MySQL.
- [ ] Review scoped task diff against the copied baseline; do not include unrelated preexisting changes. Commit only after requested workspace isolation is resolved and local checks pass.

## Preflight Consistency Review

| Pair/task | Shared contract | Resolution |
|---|---|---|
| Task1/Task2 | eviction expected version | Task1 proves the provider-ID regression; Task2 extends it to generation/ABA and journal evidence |
| Task2/Task3 | resource generation and consumer/binding generation | New pins use captured generation; legacy zero generation stays readable; no forced historical delete |
| Task2/Task4 | operation token and claim transaction | Token allocated at claim, reused during uncertain reconciliation, not changed merely on retry polling |
| Task3/Task4 | resource row lock | Pin and delete both reload/check the exact generation under the same row lock |
| Task1 | test models rebuild with stub | Explicitly deterministic state-transition regression, not claimed multi-instance/MySQL acceptance |
| Task2 | unique operation name vs legacy UNKNOWN | Preserve old names for legacy unknown, allocate new names only for a newly admitted generation |
| Task3 | public API compatibility vs scoped internal pin | Derive owner from actual task rows; snapshot scope is consistency evidence, never authority |
| Task4 | no long IO locks vs transactional tests | Dedicated committed-transaction test required; rollback-style tests do not establish this property |

## Completion Boundaries

This plan does not implement source deduplication/backfill, ordinary-video preparation, unknown-state admin actions, COS copy recovery, run preparation, archive admission or controlled cleanup UI. They remain required in R1b-R5 and in the active goal. Passing this plan is not permission to activate new cleanup.
