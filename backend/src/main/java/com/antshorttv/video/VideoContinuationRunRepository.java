package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.project.ContinuationMediaReferences;
import com.antshorttv.project.ProjectMediaReferenceGuard;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class VideoContinuationRunRepository {
    private final JdbcTemplate jdbc;
    private final VideoContinuationSourceService sources;
    @org.springframework.beans.factory.annotation.Autowired private ProjectMediaReferenceGuard mediaReferences;

    VideoContinuationRunRepository(JdbcTemplate jdbc, VideoContinuationSourceService sources) {
        this.jdbc = jdbc; this.sources = sources;
    }

    record Shot(long storyboardId, Long predecessorStoryboardId, Long reusedResultId,
        boolean breakBefore, boolean keepAudio, Long expectedSelectedResultId, String snapshotJson, Long sourceResultId) {}
    record Step(int position, long storyboardId, Long predecessorStoryboardId, Long expectedSelectedResultId,
        Long resultId, String snapshotJson, String status, Long sourceResultId) {}

    @Transactional
    public long create(long tenantId, long projectId, int episodeNo, long createdBy, BigDecimal budget,
        List<Shot> shots, LocalDateTime now) {
        if (tenantId <= 0 || projectId <= 0 || episodeNo <= 0 || createdBy <= 0 || budget == null
            || budget.signum() < 0 || shots == null || shots.isEmpty()) throw new IllegalArgumentException("Invalid run");
        var seen = new HashSet<Long>();
        for (var shot : shots) {
            if (shot == null || shot.storyboardId() <= 0 || seen.contains(shot.storyboardId())
                || shot.snapshotJson() == null || shot.snapshotJson().isBlank()
                || (shot.sourceResultId() != null && (shot.sourceResultId() <= 0 || shot.breakBefore()
                    || shot.predecessorStoryboardId() == null))
                || (shot.predecessorStoryboardId() != null && !shot.breakBefore() && shot.reusedResultId() == null
                    && shot.sourceResultId() == null && !seen.contains(shot.predecessorStoryboardId())))
                throw new IllegalArgumentException("Invalid frozen sequence");
            seen.add(shot.storyboardId());
        }
        if (mediaReferences != null) {
            var paths = new java.util.LinkedHashSet<String>();
            for (var shot : shots) {
                var references = ContinuationMediaReferences.read(shot.snapshotJson());
                paths.addAll(references.paths());
                for (Long id : references.imageResultIds()) mediaReferences.requireImageResultAvailable(id);
            }
            mediaReferences.requireAvailable(paths.toArray(String[]::new));
        }
        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        try {
            jdbc.update(connection -> {
                var statement = connection.prepareStatement("""
                    insert into video_continuation_run
                        (tenant_id,project_id,episode_no,active_slot,status,budget_limit,created_by,created_at,updated_at)
                    values (?,?,?,1,'PENDING',?,?,?,?)
                    """, java.sql.Statement.RETURN_GENERATED_KEYS);
                statement.setLong(1, tenantId); statement.setLong(2, projectId); statement.setInt(3, episodeNo);
                statement.setBigDecimal(4, budget); statement.setLong(5, createdBy);
                statement.setObject(6, now); statement.setObject(7, now);
                return statement;
            }, key);
        } catch (org.springframework.dao.DuplicateKeyException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Episode already has an active continuation run.");
        }
        long id = key.getKey().longValue();
        for (int position = 0; position < shots.size(); position++) {
            var shot = shots.get(position);
            jdbc.update("""
                insert into video_continuation_step (run_id,position_no,storyboard_id,predecessor_storyboard_id,
                    break_before,keep_audio,expected_selected_result_id,result_id,snapshot_json,status,source_result_id)
                values (?,?,?,?,?,?,?,?,?,?,?)
                """, id, position, shot.storyboardId(), shot.predecessorStoryboardId(), shot.breakBefore(),
                shot.keepAudio(), shot.expectedSelectedResultId(), shot.reusedResultId(), shot.snapshotJson(),
                shot.reusedResultId() == null ? "WAITING" : "REUSED", shot.sourceResultId());
        }
        if (shots.stream().allMatch(shot -> shot.reusedResultId() != null)) {
            jdbc.update("update video_continuation_run set status='SUCCEEDED',active_slot=null where id=?", id);
        }
        return id;
    }

    @Transactional
    public Step claim(long tenantId, long projectId, long runId, String token, LocalDateTime now) {
        if (token == null || token.isBlank() || token.length() > 64 || now == null)
            throw new IllegalArgumentException("Invalid claim");
        var runs = jdbc.queryForList("""
            select id from video_continuation_run where tenant_id=? and project_id=? and id=?
                and active_slot=1 and status in ('PENDING','RUNNING') for update
            """, tenantId, projectId, runId);
        if (runs.isEmpty()) return null;
        var pending = steps(tenantId, projectId, runId).stream()
            .filter(step -> !List.of("REUSED", "SUCCEEDED").contains(step.status())).findFirst();
        if (pending.isEmpty()) return null;
        var step = pending.get();
        int updated = jdbc.update("""
            update video_continuation_step set status='PREPARING',claim_token=?,lease_until=?
            where run_id=? and storyboard_id=?
                and (predecessor_storyboard_id is null or break_before=true or source_result_id is not null)
                and (status='WAITING' or (status='PREPARING' and lease_until<=?))
            """, token, now.plusMinutes(10), runId, step.storyboardId(), now);
        if (updated == 0) return null;
        jdbc.update("update video_continuation_run set status='RUNNING',updated_at=? where id=?", now, runId);
        return new Step(step.position(), step.storyboardId(), step.predecessorStoryboardId(),
            step.expectedSelectedResultId(), step.resultId(), step.snapshotJson(), "PREPARING", step.sourceResultId());
    }

    boolean owns(long tenantId, long projectId, long runId, long storyboardId, String token, LocalDateTime now) {
        return jdbc.queryForObject("""
            select count(*) from video_continuation_step s join video_continuation_run r on r.id=s.run_id
            where r.tenant_id=? and r.project_id=? and r.id=? and r.active_slot=1
                and r.status in ('PENDING','RUNNING') and s.storyboard_id=?
                and s.status='PREPARING' and s.claim_token=? and s.lease_until>?
            """, Long.class, tenantId, projectId, runId, storyboardId, token, now) == 1;
    }

    @Transactional
    public boolean bindPredecessor(long tenantId, long projectId, long runId, long storyboardId) {
        var runs = jdbc.queryForList("""
            select id from video_continuation_run where tenant_id=? and project_id=? and id=?
                and active_slot=1 and status in ('PENDING','RUNNING') for update
            """, tenantId, projectId, runId);
        if (runs.isEmpty()) return false;
        var results = jdbc.query("""
            select p.result_id from video_continuation_step s
            join video_continuation_step p on p.run_id=s.run_id and p.storyboard_id=s.predecessor_storyboard_id
            where s.run_id=? and s.storyboard_id=? and s.status='WAITING' and s.break_before=false
                and s.source_result_id is null and p.position_no<s.position_no
                and p.status in ('REUSED','SUCCEEDED') and p.result_id is not null
            """, (rs, index) -> rs.getLong("result_id"), runId, storyboardId);
        if (results.isEmpty()) return false;
        long source = results.get(0);
        sources.require(tenantId, projectId, storyboardId, source);
        return jdbc.update("""
            update video_continuation_step set source_result_id=?
            where run_id=? and storyboard_id=? and status='WAITING' and source_result_id is null
            """, source, runId, storyboardId) == 1;
    }

    @Transactional
    public boolean pauseClaim(long tenantId, long projectId, long runId, long shot, String token, LocalDateTime now) {
        if (jdbc.queryForList("select id from video_continuation_run where id=? for update", runId).isEmpty()
            || !owns(tenantId, projectId, runId, shot, token, now)) return false;
        return pause(tenantId, projectId, runId, now);
    }

    @Transactional
    public boolean pause(long tenantId, long projectId, long runId, LocalDateTime now) {
        int updated = jdbc.update("""
            update video_continuation_run set status='PAUSED',updated_at=?
            where tenant_id=? and project_id=? and id=? and active_slot=1 and status in ('PENDING','RUNNING')
            """, now, tenantId, projectId, runId);
        if (updated == 0) return false;
        jdbc.update("""
            update video_continuation_step set status='WAITING',claim_token=null,lease_until=null
            where run_id=? and status='PREPARING'
            """, runId);
        jdbc.update("""
            update video_continuation_step set tail_claim_token=null,tail_next_check=current_timestamp
            where run_id=? and tail_claim_token is not null
            """, runId);
        jdbc.update("delete from video_continuation_image_waiter where run_id=?", runId);
        return true;
    }

    @Transactional
    public boolean resume(long tenantId, long projectId, long runId, LocalDateTime now) {
        return jdbc.update("""
            update video_continuation_run set status='PENDING',updated_at=?
            where tenant_id=? and project_id=? and id=? and active_slot=1 and status='PAUSED'
                and not exists (select 1 from video_continuation_step s
                    where s.run_id=video_continuation_run.id and s.status in ('RESULT_CONFLICT','FAILED','CANCELED'))
            """, now, tenantId, projectId, runId) == 1;
    }

    @Transactional
    public boolean cancel(long tenantId, long projectId, long runId, LocalDateTime now) {
        var rows = jdbc.queryForList("""
            select id from video_continuation_run where tenant_id=? and project_id=? and id=? and active_slot=1 for update
            """, tenantId, projectId, runId);
        if (rows.isEmpty()) return false;
        jdbc.update("""
            update video_continuation_step set status='CANCELED',claim_token=null,lease_until=null
            where run_id=? and ((status in ('WAITING','PREPARING') and task_id is null) or status='RESULT_CONFLICT')
            """, runId);
        jdbc.update("delete from video_continuation_image_waiter where run_id=?", runId);
        // Unknown or in-flight work retains the episode slot until reconciliation proves it terminal.
        long unfinished = jdbc.queryForObject("""
            select count(*) from video_continuation_step where run_id=?
                and status not in ('REUSED','SUCCEEDED','FAILED','CANCELED','SKIPPED')
            """, Long.class, runId);
        jdbc.update("update video_continuation_run set status=?,active_slot=?,updated_at=? where id=?",
            unfinished == 0 ? "CANCELED" : "CANCELING", unfinished == 0 ? null : 1, now, runId);
        return true;
    }

    Long active(long tenantId, long projectId, int episodeNo) {
        var ids = jdbc.query("""
            select id from video_continuation_run where tenant_id=? and project_id=? and episode_no=? and active_slot=1
            """, (rs, index) -> rs.getLong("id"), tenantId, projectId, episodeNo);
        return ids.isEmpty() ? null : ids.get(0);
    }

    @Transactional
    public boolean reconcile(long tenantId, long projectId, long runId, long storyboardId,
        long resultId, LocalDateTime now) {
        var run = jdbc.queryForList("""
            select status from video_continuation_run where tenant_id=? and project_id=? and id=?
                and active_slot=1 and status in ('PENDING','RUNNING','CANCELING','PAUSED') for update
            """, tenantId, projectId, runId);
        if (run.isEmpty()) return false;
        var candidates = jdbc.queryForList("""
            select s.expected_selected_result_id,r.video_url,r.material_id from video_continuation_step s
            join ai_video_task t on t.id=s.task_id and t.tenant_id=? and t.project_id=?
                and t.storyboard_id=s.storyboard_id and t.status='SUCCEEDED' and t.deleted_at is null
            join ai_video_result r on r.task_id=t.id and r.tenant_id=t.tenant_id and r.project_id=t.project_id
                and r.storyboard_id=s.storyboard_id and r.status='ACTIVE' and r.id=?
            where s.run_id=? and s.storyboard_id=? and s.status in ('SUBMITTED','SUBMIT_UNKNOWN')
            """, tenantId, projectId, resultId, runId, storyboardId);
        if (candidates.isEmpty()) return false;
        if ("CANCELING".equals(run.get(0).get("status"))) {
            jdbc.update("""
                update video_continuation_step set status='SUCCEEDED',result_id=?
                where run_id=? and storyboard_id=?
                """, resultId, runId, storyboardId);
            cancel(tenantId, projectId, runId, now);
            return true;
        }
        var selected = jdbc.queryForList("""
            select current_video_result_id from storyboard where tenant_id=? and project_id=? and id=?
                and deleted_at is null for update
            """, tenantId, projectId, storyboardId);
        if (selected.isEmpty()) return false;
        var result = candidates.get(0);
        if (!java.util.Objects.equals(selected.get(0).get("current_video_result_id"), result.get("expected_selected_result_id"))) {
            jdbc.update("update video_continuation_step set status='RESULT_CONFLICT',result_id=? where run_id=? and storyboard_id=?",
                resultId, runId, storyboardId);
            jdbc.update("update video_continuation_run set status='PAUSED',updated_at=? where id=?", now, runId);
            return false;
        }
        jdbc.update("""
            update ai_video_result set is_selected=false,updated_at=?
            where tenant_id=? and project_id=? and storyboard_id=? and is_selected=true
            """, now, tenantId, projectId, storyboardId);
        jdbc.update("update ai_video_result set is_selected=true,updated_at=? where id=?", now, resultId);
        jdbc.update("""
            update storyboard set current_video_result_id=?,current_video_material_id=?,current_video_url=?,updated_at=?
            where tenant_id=? and project_id=? and id=?
            """, resultId, result.get("material_id"), result.get("video_url"), now, tenantId, projectId, storyboardId);
        jdbc.update("update video_continuation_step set status='SUCCEEDED',result_id=? where run_id=? and storyboard_id=?",
            resultId, runId, storyboardId);
        long remaining = jdbc.queryForObject("""
            select count(*) from video_continuation_step where run_id=? and status not in ('REUSED','SUCCEEDED')
            """, Long.class, runId);
        if (remaining == 0) jdbc.update("""
            update video_continuation_run set status='SUCCEEDED',active_slot=null,updated_at=? where id=?
            """, now, runId);
        return true;
    }

    @Transactional
    public boolean reconcileFailure(long tenantId, long projectId, long runId, long storyboardId, LocalDateTime now) {
        var run = jdbc.queryForList("""
            select status from video_continuation_run where tenant_id=? and project_id=? and id=?
                and active_slot=1 for update
            """, tenantId, projectId, runId);
        if (run.isEmpty()) return false;
        var tasks = jdbc.queryForList("""
            select t.status,t.external_status from video_continuation_step s join ai_video_task t on t.id=s.task_id
            where s.run_id=? and s.storyboard_id=? and s.status in ('SUBMITTED','SUBMIT_UNKNOWN')
                and t.tenant_id=? and t.project_id=? and t.storyboard_id=s.storyboard_id
                and t.status in ('FAILED','CANCELED')
            """, runId, storyboardId, tenantId, projectId);
        if (tasks.isEmpty()) return false;
        String external = (String) tasks.get(0).get("external_status");
        boolean unknown = external != null && external.endsWith("UNKNOWN");
        jdbc.update("update video_continuation_step set status=? where run_id=? and storyboard_id=?",
            unknown ? "SUBMIT_UNKNOWN" : tasks.get(0).get("status"), runId, storyboardId);
        if ("CANCELING".equals(run.get(0).get("status"))) cancel(tenantId, projectId, runId, now);
        else jdbc.update("update video_continuation_run set status='PAUSED',updated_at=? where id=?", now, runId);
        return true;
    }

    @Transactional
    public boolean resolveConflict(long tenantId, long projectId, long runId, long storyboardId,
        Long confirmedSelection, boolean acceptCandidate, LocalDateTime now) {
        var run = jdbc.queryForList("""
            select id from video_continuation_run where tenant_id=? and project_id=? and id=?
                and active_slot=1 and status='PAUSED' for update
            """, tenantId, projectId, runId);
        if (run.isEmpty()) return false;
        var steps = jdbc.queryForList("""
            select result_id from video_continuation_step where run_id=? and storyboard_id=? and status='RESULT_CONFLICT'
            """, runId, storyboardId);
        if (steps.isEmpty()) return false;
        var selected = jdbc.queryForList("""
            select current_video_result_id from storyboard where tenant_id=? and project_id=? and id=?
                and deleted_at is null for update
            """, tenantId, projectId, storyboardId);
        if (selected.isEmpty() || !java.util.Objects.equals(selected.get(0).get("current_video_result_id"), confirmedSelection))
            return false;
        if (acceptCandidate) {
            long candidate = ((Number) steps.get(0).get("result_id")).longValue();
            sources.requireResult(tenantId, projectId, storyboardId, candidate);
            jdbc.update("""
                update video_continuation_step set status='SUBMITTED',expected_selected_result_id=?
                where run_id=? and storyboard_id=?
                """, confirmedSelection, runId, storyboardId);
            jdbc.update("update video_continuation_run set status='RUNNING' where id=?", runId);
            if (!reconcile(tenantId, projectId, runId, storyboardId, candidate, now))
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Conflict candidate is no longer available.");
            jdbc.update("update video_continuation_run set status='PAUSED',updated_at=? where id=? and active_slot=1", now, runId);
        } else {
            if (confirmedSelection == null) return false;
            sources.requireResult(tenantId, projectId, storyboardId, confirmedSelection);
            jdbc.update("""
                update video_continuation_step set status='REUSED',result_id=?,expected_selected_result_id=?
                where run_id=? and storyboard_id=?
                """, confirmedSelection, confirmedSelection, runId, storyboardId);
            long remaining = jdbc.queryForObject("""
                select count(*) from video_continuation_step where run_id=? and status not in ('REUSED','SUCCEEDED')
                """, Long.class, runId);
            if (remaining == 0) jdbc.update("""
                update video_continuation_run set status='SUCCEEDED',active_slot=null,updated_at=? where id=?
                """, now, runId);
        }
        return true;
    }

    List<Step> steps(long tenantId, long projectId, long runId) {
        return jdbc.query("""
            select s.* from video_continuation_step s join video_continuation_run r on r.id=s.run_id
            where r.tenant_id=? and r.project_id=? and r.id=? order by s.position_no
            """, (rs, index) -> new Step(rs.getInt("position_no"), rs.getLong("storyboard_id"),
                rs.getObject("predecessor_storyboard_id", Long.class), rs.getObject("expected_selected_result_id", Long.class),
                rs.getObject("result_id", Long.class), rs.getString("snapshot_json"), rs.getString("status"),
                rs.getObject("source_result_id", Long.class)), tenantId, projectId, runId);
    }
}
