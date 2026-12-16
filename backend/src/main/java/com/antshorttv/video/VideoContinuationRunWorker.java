package com.antshorttv.video;

import com.antshorttv.authsession.AuthenticatedUser;
import com.antshorttv.rbac.ProjectPermissionGuard;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
class VideoContinuationRunWorker {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(VideoContinuationRunWorker.class);
    private final JdbcTemplate jdbc;
    private final VideoContinuationRunRepository runs;
    private final VideoContinuationRunService service;
    private final ProjectPermissionGuard permissions;
    private final boolean enabled;

    VideoContinuationRunWorker(JdbcTemplate jdbc, VideoContinuationRunRepository runs,
        VideoContinuationRunService service, ProjectPermissionGuard permissions,
        @Value("${ai.video-continuation.enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.runs = runs;
        this.service = service;
        this.permissions = permissions;
        this.enabled = enabled;
    }

    void process(long runId) {
        if (!enabled) return;
        var rows = jdbc.queryForList("""
            select tenant_id,project_id,created_by,status from video_continuation_run
            where id=? and active_slot=1 and status in ('PENDING','RUNNING','CANCELING','PAUSED')
            """, runId);
        if (rows.isEmpty()) return;
        var row = rows.get(0);
        long tenant = ((Number) row.get("tenant_id")).longValue();
        long project = ((Number) row.get("project_id")).longValue();
        long creator = ((Number) row.get("created_by")).longValue();
        boolean canceling = "CANCELING".equals(row.get("status"));
        boolean paused = "PAUSED".equals(row.get("status"));
        var previous = SecurityContextHolder.getContext();
        var security = SecurityContextHolder.createEmptyContext();
        security.setAuthentication(new UsernamePasswordAuthenticationToken(new AuthenticatedUser(creator, "",
            "video-continuation:" + runId, LocalDateTime.now().plusMinutes(1)), null, List.of()));
        SecurityContextHolder.setContext(security);
        String token = UUID.randomUUID().toString();
        VideoContinuationRunRepository.Step claimed = null;
        try {
            // Reconcile accepted work even when no further production is allowed.
            var steps = runs.steps(tenant, project, runId);
            for (var step : steps) {
                if (List.of("SUBMITTED", "SUBMIT_UNKNOWN").contains(step.status())) {
                    var results = jdbc.query("""
                        select r.id from video_continuation_step s join ai_video_result r on r.task_id=s.task_id
                        where s.run_id=? and s.storyboard_id=? and r.tenant_id=? and r.project_id=?
                            and r.storyboard_id=s.storyboard_id and r.status='ACTIVE' order by r.id limit 1
                        """, (rs, index) -> rs.getLong("id"), runId, step.storyboardId(), tenant, project);
                    if (!results.isEmpty()) runs.reconcile(tenant, project, runId, step.storyboardId(), results.get(0), LocalDateTime.now());
                    runs.reconcileFailure(tenant, project, runId, step.storyboardId(), LocalDateTime.now());
                }
            }
            if (canceling || paused) return;
            permissions.require(tenant, project, "STORYBOARD:EDIT");
            permissions.require(tenant, project, "AI_VIDEO_TASK:CREATE");
            permissions.require(tenant, project, "AI_SERVICE:USE");
            for (var step : steps) {
                if ("WAITING".equals(step.status())) runs.bindPredecessor(tenant, project, runId, step.storyboardId());
            }
            claimed = runs.claim(tenant, project, runId, token, LocalDateTime.now());
            if (claimed != null) service.submit(tenant, project, runId, claimed.storyboardId(), token);
        } catch (Exception exception) {
            var now = LocalDateTime.now();
            boolean changed = claimed == null ? runs.pause(tenant, project, runId, now)
                : runs.pauseClaim(tenant, project, runId, claimed.storyboardId(), token, now);
            String reason = exception instanceof com.antshorttv.common.BusinessException business
                ? business.getErrorCode().name() : exception.getClass().getSimpleName();
            if (changed) log.warn("Continuation run {} paused ({})", runId, reason);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
