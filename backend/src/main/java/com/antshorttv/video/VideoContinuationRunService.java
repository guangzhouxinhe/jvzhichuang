package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.points.PointAccountingService;
import com.antshorttv.project.ProjectProductionAdmission;
import com.antshorttv.security.TenantContextResolver;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class VideoContinuationRunService {
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired private com.fasterxml.jackson.databind.ObjectMapper json;
    @org.springframework.beans.factory.annotation.Autowired private VideoTailPreparationRepository preparations;
    @org.springframework.beans.factory.annotation.Autowired private VideoTailClipRepository clips;
    @org.springframework.beans.factory.annotation.Autowired private VideoContinuationSourceService sources;
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.rbac.ProjectPermissionGuard permissions;
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.points.AiPointEstimateCalculator pricing;
    @org.springframework.beans.factory.annotation.Autowired private PointAccountingService accounting;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private ContinuationTailAssets tailAssets;
    private final org.springframework.transaction.support.TransactionTemplate transactions;
    private final VideoContinuationSequenceService sequence;
    private final VideoContinuationRunRepository runs;
    private final AiVideoTaskService tasks;
    private final TenantContextResolver tenants;
    private final boolean enabled;

    VideoContinuationRunService(VideoContinuationSequenceService sequence, VideoContinuationRunRepository runs,
        AiVideoTaskService tasks, TenantContextResolver tenants,
        org.springframework.transaction.PlatformTransactionManager transactionManager,
        @Value("${ai.video-continuation.enabled:false}") boolean enabled) {
        this.sequence = sequence;
        this.runs = runs;
        this.tasks = tasks;
        this.tenants = tenants;
        this.transactions = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        this.transactions.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.enabled = enabled;
    }

    public long start(Long tenantId, Long projectId, int episodeNo, BigDecimal budget,
        List<VideoContinuationSequenceService.Choice> choices, List<CreateAiVideoTaskRequest> requests) {
        if (!enabled) throw invalid("Video continuation is disabled.");
        var context = tenants.requireActiveMember(tenantId);
        requireStartPermissions(tenantId, projectId);
        if (budget == null || budget.signum() < 0 || requests == null) throw invalid("Invalid run input.");
        var shots = freeze(tenantId, projectId, episodeNo, choices, requests);
        return transactions.execute(status -> {
            ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
            requireStartPermissions(tenantId, projectId);
            return runs.create(tenantId, projectId, episodeNo, context.userId(), budget, shots, LocalDateTime.now());
        });
    }

    private List<VideoContinuationRunRepository.Shot> freeze(Long tenantId, Long projectId, int episodeNo,
        List<VideoContinuationSequenceService.Choice> choices, List<CreateAiVideoTaskRequest> requests) {
        if (requests == null) throw invalid("Missing shot requests.");
        var planned = sequence.plan(tenantId, projectId, episodeNo, choices);
        var inputs = new HashMap<Long, CreateAiVideoTaskRequest>();
        for (var request : requests) {
            if (request == null || request.storyboardId() == null || request.prompt() == null
                || request.prompt().isBlank() || inputs.put(request.storyboardId(), request) != null)
                throw invalid("Invalid or duplicate shot request.");
        }
        var generatedIds = planned.stream().filter(item -> item.reusedResultId() == null)
            .map(VideoContinuationSequenceService.Item::storyboardId).collect(java.util.stream.Collectors.toSet());
        if (!inputs.keySet().equals(generatedIds)) throw invalid("Requests must match generated shots exactly.");
        var shots = new ArrayList<VideoContinuationRunRepository.Shot>();
        for (var item : planned) {
            String snapshot = item.reusedResultId() == null
                ? tasks.freezeContinuation(tenantId, projectId, inputs.get(item.storyboardId())).toString() : "{}";
            shots.add(new VideoContinuationRunRepository.Shot(item.storyboardId(), item.predecessorStoryboardId(),
                item.reusedResultId(), item.breakBefore(), item.keepAudio(), item.expectedSelectedResultId(),
                snapshot, item.sourceResultId()));
        }
        return shots;
    }

    record PreviewStep(long storyboardId, Long predecessorStoryboardId, Long reusedResultId,
        Long sourceResultId, boolean breakBefore, boolean keepAudio, boolean pendingTail, BigDecimal points) {}
    record Preview(BigDecimal totalPoints, BigDecimal paidBalance, boolean sufficient, List<PreviewStep> steps) {}

    @Transactional(readOnly = true)
    public Preview preview(Long tenantId, Long projectId, int episodeNo,
        List<VideoContinuationSequenceService.Choice> choices, List<CreateAiVideoTaskRequest> requests) {
        if (!enabled) throw invalid("Video continuation is disabled.");
        tenants.requireActiveMember(tenantId);
        requireStartPermissions(tenantId, projectId);
        var shots = freeze(tenantId, projectId, episodeNo, choices, requests);
        var context = new com.antshorttv.points.AiPointEstimateCalculator.Context(tenantId);
        var result = new ArrayList<PreviewStep>();
        BigDecimal total = BigDecimal.ZERO;
        for (var shot : shots) {
            boolean continuation = shot.predecessorStoryboardId() != null && !shot.breakBefore();
            boolean pending = false;
            BigDecimal points = BigDecimal.ZERO;
            if (shot.reusedResultId() == null) {
                pending = continuation && (shot.sourceResultId() == null || clips.readyFor(tenantId, projectId,
                    shot.storyboardId(), shot.sourceResultId(), shot.keepAudio()) == null);
                com.fasterxml.jackson.databind.JsonNode frozen;
                try { frozen = json.readTree(shot.snapshotJson()); }
                catch (com.fasterxml.jackson.core.JsonProcessingException exception) { throw invalid("Invalid frozen request."); }
                var estimate = pending ? tasks.pointEstimatePendingContinuation(tenantId, projectId, frozen)
                    : tasks.pointEstimateFrozenContinuation(tenantId, projectId, frozen,
                        new VideoContinuationSettingsService.Settings(continuation, shot.sourceResultId(), shot.keepAudio()));
                points = pricing.calculate(tenantId, estimate, context).points();
            }
            total = total.add(points);
            result.add(new PreviewStep(shot.storyboardId(), shot.predecessorStoryboardId(), shot.reusedResultId(),
                shot.sourceResultId(), shot.breakBefore(), shot.keepAudio(), pending, points));
        }
        var balances = jdbc.query("select balance-trial_balance from team_point_account where tenant_id=?",
            (rs, index) -> rs.getBigDecimal(1), tenantId);
        BigDecimal paid = balances.isEmpty() ? BigDecimal.ZERO : balances.get(0);
        return new Preview(total, paid, total.compareTo(paid) <= 0, List.copyOf(result));
    }

    private BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }

    enum Action { PAUSE, RESUME, CANCEL }
    private void requireStartPermissions(Long tenantId, Long projectId) {
        permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:CREATE");
        permissions.require(tenantId, projectId, "AI_SERVICE:USE");
    }

    public boolean canStart(Long tenantId, Long projectId) {
        return available(tenantId, projectId) && allowed(tenantId, projectId, "STORYBOARD:EDIT")
            && allowed(tenantId, projectId, "AI_VIDEO_TASK:CREATE") && allowed(tenantId, projectId, "AI_SERVICE:USE");
    }

    public boolean available(Long tenantId, Long projectId) {
        tenants.requireActiveMember(tenantId);
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        return enabled;
    }
    record Attempt(long taskId, String status, BigDecimal reservedPoints, LocalDateTime archivedAt) {}
    record Progress(int position, long storyboardId, Long predecessorStoryboardId, Long sourceResultId,
        Long resultId, Long taskId, String status, boolean breakBefore, boolean keepAudio, BigDecimal reservedPoints,
        Long currentSelectedResultId, List<Attempt> attempts, boolean preparationFailed, boolean preparationUnavailable) {}
    record Status(long id, int episodeNo, String status, BigDecimal budgetLimit, BigDecimal reservedPoints,
        long createdBy, boolean available, List<Progress> steps, boolean canEdit, boolean canGenerate) {}

    private boolean allowed(Long tenantId, Long projectId, String permission) {
        try {
            permissions.require(tenantId, projectId, permission);
            return true;
        } catch (BusinessException exception) {
            if (exception.getErrorCode() != ErrorCode.FORBIDDEN) throw exception;
            return false;
        }
    }

    @Transactional(readOnly = true)
    public Status status(Long tenantId, Long projectId, long runId) {
        var viewer = tenants.requireActiveMember(tenantId);
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        var rows = jdbc.queryForList("""
            select id,episode_no,status,budget_limit,created_by from video_continuation_run
            where tenant_id=? and project_id=? and id=?
            """, tenantId, projectId, runId);
        if (rows.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND, "Continuation run not found.");
        var row = rows.get(0);
        long creator = ((Number) row.get("created_by")).longValue();
        boolean canEdit = allowed(tenantId, projectId, "STORYBOARD:EDIT");
        boolean canGenerate = enabled && canEdit && creator == viewer.userId()
            && allowed(tenantId, projectId, "AI_VIDEO_TASK:CREATE") && allowed(tenantId, projectId, "AI_SERVICE:USE");
        var attempts = new HashMap<Long, List<Attempt>>();
        jdbc.query("""
            select storyboard_id,task_id,status,reserved_points,archived_at from video_continuation_attempt
            where run_id=? order by archived_at,task_id
            """, rs -> {
                attempts.computeIfAbsent(rs.getLong("storyboard_id"), key -> new ArrayList<>()).add(
                    new Attempt(rs.getLong("task_id"), rs.getString("status"), rs.getBigDecimal("reserved_points"),
                        rs.getTimestamp("archived_at").toLocalDateTime()));
            }, runId);
        var steps = jdbc.query("""
            select s.position_no,s.storyboard_id,s.predecessor_storyboard_id,s.source_result_id,s.result_id,s.task_id,
                s.status,s.break_before,s.keep_audio,s.reserved_points,b.current_video_result_id,
                case when s.status='WAITING' and s.task_id is null and s.break_before=false
                    and (p.status='FAILED' or c.status='FAILED' or s.tail_failure is not null) then true else false end as preparation_failed,
                case when s.status='WAITING' and s.task_id is null and s.break_before=false
                    and p.status='PREPARED' and (c.id is null or (c.status='READY' and m.id is null))
                    then true else false end as preparation_unavailable
            from video_continuation_step s left join storyboard b on b.id=s.storyboard_id
                and b.tenant_id=? and b.project_id=? and b.deleted_at is null
            left join video_tail_preparation p on p.tenant_id=b.tenant_id and p.project_id=b.project_id
                and p.storyboard_id=s.storyboard_id and p.source_result_id=s.source_result_id and p.keep_audio=s.keep_audio
            left join video_tail_clip c on c.id=p.clip_id and c.tenant_id=p.tenant_id and c.project_id=p.project_id
            left join material m on m.id=c.material_id and m.tenant_id=c.tenant_id and m.project_id=c.project_id
                and m.status='ACTIVE' and m.deleted_at is null and m.material_type='VIDEO' and m.storage_path=c.object_key
            where s.run_id=? order by s.position_no
            """, (rs, index) -> new Progress(rs.getInt("position_no"), rs.getLong("storyboard_id"),
                rs.getObject("predecessor_storyboard_id", Long.class), rs.getObject("source_result_id", Long.class),
                rs.getObject("result_id", Long.class), rs.getObject("task_id", Long.class), rs.getString("status"),
                rs.getBoolean("break_before"), rs.getBoolean("keep_audio"), rs.getBigDecimal("reserved_points"),
                rs.getObject("current_video_result_id", Long.class),
                List.copyOf(attempts.getOrDefault(rs.getLong("storyboard_id"), List.of())),
                rs.getBoolean("preparation_failed"), rs.getBoolean("preparation_unavailable")), tenantId, projectId, runId);
        return new Status(runId, ((Number) row.get("episode_no")).intValue(), (String) row.get("status"),
            (BigDecimal) row.get("budget_limit"), steps.stream().map(Progress::reservedPoints)
                .filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add),
            creator, enabled, steps, canEdit, canGenerate);
    }

    @Transactional
    public Status control(Long tenantId, Long projectId, long runId, Action action) {
        var context = tenants.requireActiveMember(tenantId);
        permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        var current = status(tenantId, projectId, runId);
        if (action == null) throw invalid("Missing continuation action.");
        if (action == Action.RESUME) {
            if (!enabled) throw invalid("Video continuation is disabled.");
            if (current.steps().stream().anyMatch(Progress::preparationUnavailable))
                throw invalid("Continuation tail material is unavailable.");
            if (current.createdBy() != context.userId())
                throw new BusinessException(ErrorCode.FORBIDDEN, "Only the creator can resume this run.");
            permissions.require(tenantId, projectId, "AI_VIDEO_TASK:CREATE");
            permissions.require(tenantId, projectId, "AI_SERVICE:USE");
            ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
        }
        var now = LocalDateTime.now();
        boolean changed = switch (action) {
            case PAUSE -> runs.pause(tenantId, projectId, runId, now);
            case RESUME -> runs.resume(tenantId, projectId, runId, now);
            case CANCEL -> runs.cancel(tenantId, projectId, runId, now);
        };
        if (!changed) throw invalid("Continuation state does not allow this action.");
        return status(tenantId, projectId, runId);
    }

    @Transactional(readOnly = true)
    public Status latest(Long tenantId, Long projectId, int episodeNo) {
        tenants.requireActiveMember(tenantId);
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        if (episodeNo <= 0) throw invalid("Invalid episode number.");
        var ids = jdbc.query("""
            select id from video_continuation_run where tenant_id=? and project_id=? and episode_no=?
            order by id desc limit 1
            """, (rs, index) -> rs.getLong("id"), tenantId, projectId, episodeNo);
        return ids.isEmpty() ? null : status(tenantId, projectId, ids.get(0));
    }

    @Transactional(readOnly = true)
    public String conflictPreview(Long tenantId, Long projectId, long runId, long storyboardId, Long resultId) {
        var current = status(tenantId, projectId, runId);
        var step = current.steps().stream().filter(item -> item.storyboardId() == storyboardId
            && "RESULT_CONFLICT".equals(item.status())).findFirst()
            .orElseThrow(() -> invalid("Conflict no longer available. Refresh the run."));
        if (resultId == null || (!resultId.equals(step.resultId()) && !resultId.equals(step.currentSelectedResultId())))
            throw invalid("Result is not part of this conflict.");
        return "/" + sources.requireResult(tenantId, projectId, storyboardId, resultId).storageKey();
    }

    @Transactional
    public Status retryPreparation(Long tenantId, Long projectId, long runId, long storyboardId) {
        var current = status(tenantId, projectId, runId);
        if (!current.canGenerate()) throw invalid("Run is not available for preparation retry.");
        ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
        var locked = jdbc.queryForList("""
            select id from video_continuation_run where tenant_id=? and project_id=? and id=?
                and active_slot=1 and status='PAUSED' for update
            """, tenantId, projectId, runId);
        if (locked.isEmpty()) throw invalid("Run is not available for preparation retry.");
        current = status(tenantId, projectId, runId);
        var step = current.steps().stream().filter(item -> item.storyboardId() == storyboardId && item.preparationFailed())
            .findFirst().orElseThrow(() -> invalid("Preparation failure changed. Refresh the run."));
        sources.require(tenantId, projectId, storyboardId, step.sourceResultId());
        var preparation = preparations.find(tenantId, projectId, storyboardId, step.sourceResultId(), step.keepAudio());
        var now = LocalDateTime.now(java.time.ZoneOffset.UTC);
        boolean changed = jdbc.update("""
            update video_continuation_step set tail_failure=null,tail_next_check=current_timestamp,tail_claim_token=null
            where run_id=? and storyboard_id=? and tail_failure is not null
            """, runId, storyboardId) != 0;
        if (preparation != null) {
            changed |= preparations.retry(tenantId, projectId, storyboardId, preparation.id(), now);
            if (preparation.clipId() != null) changed |= clips.retry(tenantId, projectId, preparation.clipId(), now);
        }
        if (!changed || !runs.resume(tenantId, projectId, runId, LocalDateTime.now()))
            throw invalid("Preparation state changed. Refresh the run.");
        return status(tenantId, projectId, runId);
    }

    @Transactional
    public Status retry(Long tenantId, Long projectId, long runId, long storyboardId, long confirmedTaskId) {
        if (!enabled) throw invalid("Video continuation is disabled.");
        var context = tenants.requireActiveMember(tenantId);
        permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:CREATE");
        permissions.require(tenantId, projectId, "AI_SERVICE:USE");
        ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
        var locked = jdbc.queryForList("""
            select created_by from video_continuation_run where tenant_id=? and project_id=? and id=?
                and active_slot=1 and status='PAUSED' for update
            """, tenantId, projectId, runId);
        if (locked.isEmpty() || ((Number) locked.get(0).get("created_by")).longValue() != context.userId())
            throw invalid("Only the creator can retry a paused run.");
        var steps = jdbc.queryForList("""
            select s.status,coalesce(s.reserved_points,0)-(select coalesce(sum(a.reserved_points),0)
                from video_continuation_attempt a where a.run_id=s.run_id and a.storyboard_id=s.storyboard_id) as reserved_points
            from video_continuation_step s join ai_video_task t on t.id=s.task_id
            where s.run_id=? and s.storyboard_id=? and s.task_id=? and s.status in ('FAILED','CANCELED')
                and t.tenant_id=? and t.project_id=? and t.storyboard_id=s.storyboard_id
                and t.status in ('FAILED','CANCELED')
                and (t.external_status is null or t.external_status not like '%UNKNOWN')
                and not exists (select 1 from ai_video_result r where r.task_id=t.id and r.status='ACTIVE')
            for update
            """, runId, storyboardId, confirmedTaskId, tenantId, projectId);
        if (steps.isEmpty()) throw invalid("Task changed or its outcome is not confirmed. Refresh before retrying.");
        var step = steps.get(0);
        var now = LocalDateTime.now();
        jdbc.update("""
            insert into video_continuation_attempt (run_id,storyboard_id,task_id,status,reserved_points,archived_at)
            values (?,?,?,?,?,?)
            """, runId, storyboardId, confirmedTaskId, step.get("status"),
            step.get("reserved_points") == null ? BigDecimal.ZERO : step.get("reserved_points"), now);
        // Keep cumulative reservations on the step; retry never refunds or rewrites the original task.
        jdbc.update("""
            update video_continuation_step set status='WAITING',task_id=null,result_id=null,claim_token=null,lease_until=null
            where run_id=? and storyboard_id=?
            """, runId, storyboardId);
        if (!runs.resume(tenantId, projectId, runId, now)) throw invalid("Resolve the remaining blocked step before retrying.");
        return status(tenantId, projectId, runId);
    }

    @Transactional
    public Status resolveConflict(Long tenantId, Long projectId, long runId, long storyboardId,
        Long confirmedSelection, boolean acceptCandidate) {
        tenants.requireActiveMember(tenantId);
        permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        status(tenantId, projectId, runId);
        if (!runs.resolveConflict(tenantId, projectId, runId, storyboardId, confirmedSelection,
            acceptCandidate, LocalDateTime.now()))
            throw invalid("Conflict or current selection changed. Refresh before confirming.");
        return status(tenantId, projectId, runId);
    }

    public Long submit(Long tenantId, Long projectId, long runId, long storyboardId, String token) {
        if (!enabled) throw invalid("Video continuation is disabled.");
        var context = tenants.requireActiveMember(tenantId);
        var read = jdbc.queryForList("""
            select s.* from video_continuation_run r join video_continuation_step s on s.run_id=r.id
            where r.tenant_id=? and r.project_id=? and r.id=? and r.created_by=? and r.active_slot=1
                and s.storyboard_id=?
            """, tenantId, projectId, runId, context.userId(), storyboardId);
        if (read.isEmpty()) throw invalid("Continuation step is not available to this user.");
        var step = read.get(0);
        if (step.get("task_id") instanceof Number existing) return existing.longValue();
        if (!runs.owns(tenantId, projectId, runId, storyboardId, token, LocalDateTime.now()))
            throw invalid("Continuation claim expired or paused.");
        var settings = stepSettings(step);
        var clip = settings.enabled() && settings.sourceResultId() != null
            ? clips.readyFor(tenantId, projectId, storyboardId, settings.sourceResultId(), settings.keepAudio()) : null;
        java.util.function.Supplier<AiVideoTaskResponse> prepared = null;
        if (!settings.enabled() || (clip != null && (tailAssets == null
            || (matchesTail(step, clip) && tailAssets.ready(tenantId, projectId, clip))))) {
            try {
                prepared = tasks.prepareFrozenContinuation(tenantId, projectId,
                    json.readTree((String) step.get("snapshot_json")), settings, false, runId, () -> {
                        ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
                        jdbc.queryForList("select id from video_continuation_run where id=? for update", runId);
                        if (!runs.owns(tenantId, projectId, runId, storyboardId, token, LocalDateTime.now()))
                            throw invalid("Continuation claim expired or paused.");
                    });
            } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
                throw invalid("Invalid frozen request.");
            } catch (BusinessException exception) {
                if (clip == null || tailAssets == null || exception.getErrorCode() != ErrorCode.VALIDATION_ERROR
                    || tailAssets.ready(tenantId, projectId, clip)) throw exception;
            }
        }
        var persist = prepared;
        return transactions.execute(status -> submitPrepared(tenantId, projectId, runId, storyboardId, token,
            context.userId(), settings, (String) step.get("snapshot_json"), clip, persist));
    }

    private Long submitPrepared(Long tenantId, Long projectId, long runId, long storyboardId, String token,
        long userId, VideoContinuationSettingsService.Settings settings, String snapshot,
        VideoTailClipRepository.Ready capturedClip, java.util.function.Supplier<AiVideoTaskResponse> persist) {
        if (persist != null) accounting.lockAccount(tenantId);
        ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
        var rows = jdbc.queryForList("""
            select created_by,budget_limit,status from video_continuation_run
            where tenant_id=? and project_id=? and id=? and active_slot=1 for update
            """, tenantId, projectId, runId);
        if (rows.isEmpty() || ((Number) rows.get(0).get("created_by")).longValue() != userId)
            throw invalid("Continuation run is not available to this user.");
        var steps = jdbc.queryForList("select * from video_continuation_step where run_id=? and storyboard_id=?",
            runId, storyboardId);
        if (steps.isEmpty()) throw invalid("Continuation step not found.");
        var step = steps.get(0);
        if (step.get("task_id") instanceof Number existing) return existing.longValue();
        if (!runs.owns(tenantId, projectId, runId, storyboardId, token, LocalDateTime.now()))
            throw invalid("Continuation claim expired or paused.");
        if (!settings.equals(stepSettings(step)) || !java.util.Objects.equals(snapshot, step.get("snapshot_json")))
            throw invalid("Continuation inputs changed during preparation.");
        Long source = settings.sourceResultId();
        boolean keepAudio = settings.keepAudio();
        if (settings.enabled()) {
            if (source == null) throw invalid("Previous-shot result is not bound.");
            sources.require(tenantId, projectId, storyboardId, source);
            var readyClip = clips.readyFor(tenantId, projectId, storyboardId, source, keepAudio);
            if (readyClip == null) {
                jdbc.update("""
                    update video_continuation_step set tail_clip_id=null,tail_owner_key=null,tail_next_check=null,
                        tail_claim_token=null,tail_failure=null where run_id=? and storyboard_id=? and tail_clip_id is not null
                    """, runId, storyboardId);
                long preparationId = preparations.enqueue(tenantId, projectId, storyboardId, source,
                    keepAudio, userId, LocalDateTime.now(java.time.ZoneOffset.UTC));
                var preparation = preparations.status(tenantId, projectId, storyboardId, preparationId);
                var clip = preparation.clipId() == null ? null : clips.status(tenantId, projectId, preparation.clipId());
                boolean failed = "FAILED".equals(preparation.status()) || (clip != null && "FAILED".equals(clip.status()));
                // A completed preparation with no usable material cannot make progress by polling.
                boolean unavailable = "PREPARED".equals(preparation.status())
                    && (clip == null || "READY".equals(clip.status()));
                yieldStep(runId, storyboardId, token);
                if (failed || unavailable) runs.pause(tenantId, projectId, runId, LocalDateTime.now());
                return null;
            }
            if (tailAssets != null) {
                tailAssets.waitForRun(tenantId, projectId, runId, storyboardId, readyClip);
                boolean readyInArk = tailAssets.ready(tenantId, projectId, readyClip);
                if (readyInArk) jdbc.update("update video_continuation_step set tail_failure=null where run_id=? and storyboard_id=? and tail_failure is not null",
                    runId, storyboardId);
                if (!readyInArk || !readyClip.equals(capturedClip)) {
                    yieldStep(runId, storyboardId, token);
                    if (!readyInArk && matchesTail(step, readyClip) && step.get("tail_failure") != null)
                        runs.pause(tenantId, projectId, runId, LocalDateTime.now());
                    return null;
                }
            }
        }
        if (persist == null) {
            yieldStep(runId, storyboardId, token);
            return null;
        }
        var task = persist.get();
        BigDecimal reserved = jdbc.queryForObject("""
            select p.reserved_points from ai_point_reservation p join ai_video_task t on t.execution_id=p.execution_id
            where t.tenant_id=? and t.project_id=? and t.id=?
            """, BigDecimal.class, tenantId, projectId, task.id());
        BigDecimal total = jdbc.queryForObject("select coalesce(sum(reserved_points),0) from video_continuation_step where run_id=?",
            BigDecimal.class, runId);
        if (reserved == null || total.add(reserved).compareTo((BigDecimal) rows.get(0).get("budget_limit")) > 0)
            throw invalid("Continuation budget exceeded.");
        jdbc.update("""
            update video_continuation_step set task_id=?,reserved_points=coalesce(reserved_points,0)+?,status='SUBMITTED',
                claim_token=null,lease_until=null,tail_clip_id=null,tail_owner_key=null,tail_next_check=null,
                tail_claim_token=null,tail_failure=null
            where run_id=? and storyboard_id=?
            """, task.id(), reserved, runId, storyboardId);
        jdbc.update("delete from video_continuation_image_waiter where run_id=? and storyboard_id=?", runId, storyboardId);
        return task.id();
    }

    private boolean matchesTail(java.util.Map<String, Object> step, VideoTailClipRepository.Ready clip) {
        return step.get("tail_clip_id") instanceof Number id && id.longValue() == clip.clipId();
    }

    private void yieldStep(long runId, long storyboardId, String token) {
        jdbc.update("""
            update video_continuation_step set status='WAITING',claim_token=null,lease_until=null
            where run_id=? and storyboard_id=? and claim_token=?
            """, runId, storyboardId, token);
    }

    private VideoContinuationSettingsService.Settings stepSettings(java.util.Map<String, Object> step) {
        return new VideoContinuationSettingsService.Settings(
            step.get("predecessor_storyboard_id") != null && !Boolean.TRUE.equals(step.get("break_before")),
            step.get("source_result_id") instanceof Number number ? number.longValue() : null,
            Boolean.TRUE.equals(step.get("keep_audio")));
    }
}
