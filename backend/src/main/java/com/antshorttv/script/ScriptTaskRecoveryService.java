package com.antshorttv.script;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.platform.PlatformAuthorizationService;
import com.antshorttv.security.CurrentPrincipal;
import com.antshorttv.security.TenantContext;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ScriptTaskRecoveryService {
    private static final String TASK = """
        select t.id,t.project_id,t.script_id,t.script_version_id,t.execution_id,
               t.status,t.overall_progress,t.current_stage,s.current_version_id,p.status project_status
          from script_analysis_task t join script s
            on s.id=t.script_id and s.tenant_id=t.tenant_id and s.project_id=t.project_id
          join project p on p.id=t.project_id and p.tenant_id=t.tenant_id
         where t.tenant_id=? and t.id=? and s.deleted_at is null and p.deleted_at is null
        """;
    private static final String EPISODES = """
          from script_episode ep
          left join episode_auto_storyboard_event e on e.tenant_id=ep.tenant_id and e.project_id=ep.project_id
            and e.script_id=ep.script_id and e.episode_id=ep.id and e.episode_key=ep.stable_key
            and e.source_fingerprint=ep.content_fingerprint and e.policy_version='AUTO_STORYBOARD_V1'
          left join ai_execution_task x on x.id=e.execution_id and x.tenant_id=e.tenant_id
         where ep.tenant_id=? and ep.project_id=? and ep.script_id=? and ep.script_version_id=?
           and ep.status='ACTIVE' and ep.retired_at is null
        """;
    private static final String UNDISPATCHED = "e.status in ('PENDING','RETRYABLE','BLOCKED_FUNDS') and e.execution_id is null";
    private final JdbcTemplate jdbc;
    private final ScriptSettlementReviewService settlements;
    private final CurrentPrincipal principal;
    private final PlatformAuthorizationService platform;
    public ScriptTaskRecoveryService(JdbcTemplate jdbc, ScriptSettlementReviewService settlements,
        CurrentPrincipal principal, PlatformAuthorizationService platform) {
        this.jdbc = jdbc;
        this.settlements = settlements;
        this.principal = principal;
        this.platform = platform;
    }

    public record Recovery(Analysis analysis, ScriptSettlementReviewService.View settlement, Dispatch dispatch, Long executionId) {}
    public record Analysis(String status, int progress, String stage, String normalizationStatus, long recognized, long total) {}
    public record Dispatch(String status, long total, long pending, long dispatched, long generationFailed,
                           long protectedCount, long dispatchFailed, long blockedFunds, long deferred, long inFlight,
                           long version, long controlRevision, String reason, String operator, LocalDateTime changedAt,
                           boolean canControl) {}
    public record DispatchScope(long projectId, List<Long> episodeIds) {}
    private record Control(long revision, boolean paused, String reason, String operator, LocalDateTime at) {}

    public Recovery describe(TenantContext context, long id) {
        long tenant = context.tenantId();
        Map<String, Object> task = task(tenant, id);
        if (task == null) return null;
        long project = number(task, "project_id"), version = number(task, "script_version_id"), script = number(task, "script_id");
        boolean current = Long.valueOf(version).equals(number(task, "current_version_id"));
        boolean archived = "ARCHIVED".equals(task.get("project_status"));
        String normalization = jdbc.queryForList("""
            select status from script_asset_normalization_snapshot
             where tenant_id=? and project_id=? and script_id=? and script_version_id=?
             order by id desc limit 1
            """, String.class, tenant, project, script, version).stream().findFirst().orElse("NOT_RECORDED");
        String extraction = jdbc.queryForList("""
            select e.status from script_asset_extraction_owner o join ai_execution_task e on e.id=o.execution_id
             where o.tenant_id=? and o.project_id=? and o.script_id=?
            """, String.class, tenant, project, script).stream().findFirst().orElse(null);
        var counts = jdbc.queryForList("""
            select coalesce(e.status,'NOT_RECORDED') event_status, x.status generation_status,
                   case when e.next_attempt_at > now() then true else false end deferred, count(*) count
            """ + EPISODES + """
            group by coalesce(e.status,'NOT_RECORDED'), x.status, case when e.next_attempt_at > now() then true else false end
            """, tenant, project, script, version);
        long total=0, pending=0, dispatched=0, generationFailed=0, protectedCount=0, dispatchFailed=0, funds=0, deferred=0, inFlight=0, recognized=0;
        for (var row : counts) {
            long count = number(row, "count");
            total += count;
            String state = (String) row.get("event_status");
            if (!"NOT_RECORDED".equals(state)) recognized += count;
            switch (state) {
                case "DISPATCHED" -> {
                    dispatched += count;
                    if (List.of("FAILED","TIMED_OUT","CANCELED").contains(String.valueOf(row.get("generation_status"))))
                        generationFailed += count;
                }
                case "PROTECTED" -> protectedCount += count;
                case "BLOCKED_AUTH","FAILED" -> dispatchFailed += count;
                case "DISPATCHING" -> inFlight += count;
                case "PENDING","RETRYABLE","BLOCKED_FUNDS" -> {
                    pending += count;
                    if ("BLOCKED_FUNDS".equals(state)) funds += count;
                    else if (truth(row.get("deferred"))) deferred += count;
                }
                default -> { }
            }
        }
        Control control = control(tenant, project, version, false);
        String analysis = (String) task.get("status");
        String state = !current ? "OLD_VERSION" : archived ? "ARCHIVED" : control.paused() ? "PAUSED"
            : extraction != null && !"SUCCEEDED".equals(extraction) ? "WAITING_ANALYSIS"
            : extraction == null && pending == 0 && !List.of("SUCCEEDED", "COMPLETED").contains(analysis) ? "WAITING_ANALYSIS"
            : !"SUCCEEDED".equals(normalization) && !"NOT_RECORDED".equals(normalization) ? "WAITING_NORMALIZATION"
            : pending > 0 && funds == pending ? "BLOCKED_FUNDS" : pending > 0 && deferred == pending ? "DEFERRED"
            : pending > 0 || inFlight > 0 ? "PENDING" : generationFailed > 0 ? "GENERATION_FAILED"
            : dispatchFailed > 0 ? "DISPATCH_FAILED" : dispatched + protectedCount > 0 ? "DISPATCHED"
            : "NOT_RECORDED";
        return new Recovery(new Analysis(analysis, number(task, "overall_progress").intValue(),
            (String) task.get("current_stage"), normalization, recognized, total),
            settlements.describe(tenant, number(task, "execution_id")),
            new Dispatch(state, total, pending, dispatched, generationFailed, protectedCount, dispatchFailed,
                funds, deferred, inFlight, version, control.revision(), control.reason(), control.operator(),
                control.at(), current && !archived && canControl(context)), number(task, "execution_id"));
    }

    public DispatchScope preview(TenantContext context, long id) {
        if (!canControl(context)) throw denied();
        long tenant = context.tenantId();
        var task = task(tenant, id);
        requireCurrent(task);
        long project = number(task, "project_id"), script = number(task, "script_id"), version = number(task, "script_version_id");
        var episodeIds = jdbc.queryForList("select ep.id " + EPISODES + " and " + UNDISPATCHED + """
            and not exists (select 1 from storyboard b where b.tenant_id=ep.tenant_id and b.project_id=ep.project_id
              and b.deleted_at is null and (b.episode_id=ep.id or
                (b.episode_id is null and b.script_id=ep.script_id and b.episode_no=ep.episode_no)))
            """, Long.class, tenant, project, script, version);
        return new DispatchScope(project, episodeIds);
    }

    @Transactional
    public void control(TenantContext context, long id, long expectedVersion, long expectedRevision, boolean paused, String reason) {
        if (!canControl(context)) throw denied();
        reason = ScriptSettlementReviewService.reason(reason);
        long tenant = context.tenantId();
        var task = task(tenant, id);
        requireCurrent(task);
        long project = number(task, "project_id"), version = number(task, "script_version_id"), script = number(task, "script_id");
        Map<String,Object> locked = jdbc.queryForMap("""
            select s.current_version_id, p.status project_status
              from script s join project p on p.id=s.project_id and p.tenant_id=s.tenant_id
             where s.tenant_id=? and s.id=? and s.deleted_at is null and p.deleted_at is null for update
            """, tenant, script);
        var previous = control(tenant, project, version, true);
        if (version != expectedVersion || !Long.valueOf(version).equals(number(locked, "current_version_id"))
            || "ARCHIVED".equals(locked.get("project_status"))) throw invalidState();
        if (previous.paused() == paused) return;
        if (previous.revision() != expectedRevision) throw invalidState();
        jdbc.update("""
            insert into script_storyboard_dispatch_control (tenant_id,project_id,script_version_id,paused,reason,changed_by,changed_at)
            values (?,?,?,?,?,?,now())
            """, tenant, project, version, paused, reason, context.userId());
    }

    public void review(TenantContext context, long id, long expectedExecution, String note, boolean confirm) {
        if (!settlements.canReview()) throw denied();
        var task = task(context.tenantId(), id);
        if (task == null || !Long.valueOf(expectedExecution).equals(number(task, "execution_id"))) throw invalidState();
        settlements.review(context.tenantId(), id, expectedExecution, note, confirm);
    }

    private boolean canControl(TenantContext context) {
        return principal.get().filter(user -> user.impersonation() == null && user.userId().equals(context.userId()))
            .map(user -> "OWNER".equals(context.memberType()) || platform.roleCodes(user.userId()).contains("PLATFORM_ADMIN")
                || Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists (select 1 from member_role mr join `role` r on r.id=mr.role_id
                     where mr.member_id=? and r.tenant_id=? and r.code='ADMIN' and r.role_type='SYSTEM'
                       and r.status='ACTIVE' and r.deleted_at is null)
                    """, Boolean.class, context.memberId(), context.tenantId())))
            .orElse(false);
    }

    private Control control(long tenant, long project, long version, boolean lock) {
        return jdbc.query("""
            select c.id,c.paused,c.reason,coalesce(u.nickname,concat('#',c.changed_by)) operator_name,c.changed_at
              from script_storyboard_dispatch_control c left join app_user u on u.id=c.changed_by
             where c.tenant_id=? and c.project_id=? and c.script_version_id=? order by c.id desc limit 1
            """ + (lock ? " for update" : ""), (row, i) -> new Control(row.getLong("id"), row.getBoolean("paused"),
                row.getString("reason"), row.getString("operator_name"), row.getTimestamp("changed_at").toLocalDateTime()),
            tenant, project, version).stream().findFirst().orElse(new Control(0, false, null, null, null));
    }

    private Map<String,Object> task(long tenant, long id) {
        return jdbc.queryForList(TASK, tenant, id).stream().findFirst().orElse(null);
    }

    private void requireCurrent(Map<String,Object> task) {
        if (task == null || !number(task,"script_version_id").equals(number(task,"current_version_id"))
            || "ARCHIVED".equals(task.get("project_status"))) throw invalidState();
    }

    private static Long number(Map<String,Object> row, String name) {
        return row.get(name) instanceof Number number ? number.longValue() : null;
    }

    private static boolean truth(Object value) {
        return Boolean.TRUE.equals(value) || value instanceof Number number && number.intValue() != 0;
    }

    private static BusinessException denied() {
        return new BusinessException(ErrorCode.FORBIDDEN, "当前账号无权执行此操作。");
    }

    private static BusinessException invalidState() {
        return new BusinessException(ErrorCode.AI_EXECUTION_STATUS_INVALID, "任务状态或剧本版本已变更，请刷新后重试。");
    }
}
