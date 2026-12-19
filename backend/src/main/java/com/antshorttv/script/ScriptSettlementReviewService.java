package com.antshorttv.script;

import com.antshorttv.accounting.AiTextUsage;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.platform.PlatformAuthorizationService;
import com.antshorttv.points.AiPointReservationMapper;
import com.antshorttv.points.AiPointSettlementService;
import com.antshorttv.security.CurrentPrincipal;
import com.antshorttv.workflowagent.run.WorkflowAgentModelCall;
import com.antshorttv.workflowagent.run.WorkflowAgentRunRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ScriptSettlementReviewService {
    private static final String PERMISSION = "PLATFORM_SCRIPT_SETTLEMENT_REVIEW";
    static final String REVIEW = "SETTLEMENT_REVIEW_REQUIRED";
    private static final Set<String> TERMINAL = Set.of("SUCCEEDED", "FAILED", "TIMED_OUT", "CANCELED");
    private final JdbcTemplate jdbc;
    private final WorkflowAgentRunRepository calls;
    private final AiPointReservationMapper reservations;
    private final AiPointSettlementService points;
    private final AiExecutionService executions;
    private final PlatformAuthorizationService authorization;
    private final CurrentPrincipal principal;

    public ScriptSettlementReviewService(JdbcTemplate jdbc, WorkflowAgentRunRepository calls,
        AiPointReservationMapper reservations, AiPointSettlementService points, AiExecutionService executions,
        PlatformAuthorizationService authorization, CurrentPrincipal principal) {
        this.jdbc = jdbc;
        this.calls = calls;
        this.reservations = reservations;
        this.points = points;
        this.executions = executions;
        this.authorization = authorization;
        this.principal = principal;
    }

    public boolean canReview() {
        return principal.get().filter(user -> user.impersonation() == null)
            .filter(user -> authorization.roleCodes(user.userId()).contains("PLATFORM_ADMIN"))
            .map(user -> authorization.hasPermission(user.userId(), PERMISSION)).orElse(false);
    }

    public record Action(String outcome, String reason, Long actor, LocalDateTime time) {}
    public record View(String status, String reason, BigDecimal frozenPoints, BigDecimal settledPoints,
                       int recordedCalls, int confirmedCalls, int unverifiedAttempts, boolean canReview,
                       long version, List<Action> history, List<Long> exemptCalls) {}

    public View describe(long tenant, long execution) {
        var r = reservations.selectByExecutionId(execution);
        if (r == null || !r.tenantId.equals(tenant)) {
            return new View("NOT_RECORDED", null, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, 0, false, 0, List.of(), List.of());
        }
        boolean pending = REVIEW.equals(r.status);
        boolean admin = canReview();
        var proof = pending ? evidence(tenant,execution) : new Evidence(List.of(),List.of(),0,0);
        List<Action> history = admin ? jdbc.query("""
            select outcome,reason,actor_id,created_at from script_settlement_review_action
             where tenant_id=? and reservation_id=? order by id desc limit 20
            """, (rs,i) -> new Action(rs.getString(1),rs.getString(2),rs.getObject(3,Long.class),
                rs.getTimestamp(4).toLocalDateTime()),tenant,r.id) : List.of();
        return new View(r.status, pending ? proof.action() : null,
            r.reservedPoints.subtract(r.settledPoints).subtract(r.releasedPoints).max(BigDecimal.ZERO), r.settledPoints,
            proof.billable.size()+proof.exempt.size(), proof.exempt.size()+(int)proof.billable.stream().filter(AiTextUsage::complete).count(),
            proof.missingAttempts, pending && admin, proof.version, history, admin ? proof.exempt : List.of());
    }

    @Transactional
    public void review(long tenant,long task,long execution,long version,String note,String action) {
        if (!canReview()) throw new BusinessException(ErrorCode.FORBIDDEN, "仅有结算复核权限的平台管理员可操作。");
        apply(tenant,task,execution,principal.require().userId(),reason(note),version,action);
    }

    @Transactional
    public void autoReview(long tenant,long task,long execution) {
        apply(tenant,task,execution,null,null,0,null);
    }

    static String reason(String text) {
        String value = text == null ? "" : text.strip();
        if (value.isEmpty() || value.length() > 500) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请填写 1 至 500 字的操作原因。");
        }
        return value;
    }

    private void apply(long tenant,long task,long executionId,Long actor,String note,long version,String action) {
        var execution = executions.requireTaskForUpdate(executionId);
        if (!execution.tenantId.equals(tenant) || !"SCRIPT_ANALYSIS_TASK".equals(execution.businessType)
            || !ScriptAnalysisExecutionCoordinator.SCENE.equals(execution.scene) || !Long.valueOf(task).equals(execution.businessId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "执行记录与解析任务不匹配。");
        }
        if (!TERMINAL.contains(execution.status) || jdbc.queryForList("""
            select id from script_analysis_task where tenant_id=? and id=? and execution_id=? for update
            """,Long.class,tenant,task,executionId).isEmpty()) {
            if (actor == null) return;
            throw new BusinessException(ErrorCode.AI_EXECUTION_STATUS_INVALID, "解析执行已变更或尚未结束，请刷新后复核。");
        }
        var r = reservations.selectByExecutionId(executionId);
        if (r == null || !r.tenantId.equals(tenant) || !REVIEW.equals(r.status)) return;
        if (!java.util.Objects.equals(r.executionVersion,execution.executionVersion)
            || !java.util.Objects.equals(r.businessId,execution.businessId) || !execution.businessType.equals(r.businessType)) {
            throw new BusinessException(ErrorCode.AI_EXECUTION_STATUS_INVALID,"预占与执行记录不匹配，无法复核。");
        }
        if (actor == null && (r.id < jdbc.queryForObject("select first_reservation_id from script_settlement_review_start",Long.class)
            || jdbc.queryForObject("select count(*) from script_settlement_review_action where tenant_id=? and reservation_id=? and actor_id is not null and outcome='DEFERRED'",Integer.class,tenant,r.id)>0)) return;
        var proof = evidence(tenant,executionId);
        if (actor != null && version != proof.version) throw new BusinessException(ErrorCode.AI_EXECUTION_STATUS_INVALID,"调用记录已变化，请刷新重试。");
        if (actor != null && "DEFER".equals(action)) {
            audit(tenant,r.id,actor,"DEFERRED",note);
            return;
        }
        if ("USAGE_UNVERIFIED".equals(proof.action()) || (actor != null && !proof.action().equals(action))) {
            if (actor == null) return;
            throw new BusinessException(ErrorCode.AI_EXECUTION_STATUS_INVALID,"计费证据不足或已变化，请刷新后核对。");
        }
        String key = "script-settlement-review:" + r.id + ":" + proof.version;
        String explanation = actor == null ? "系统核对全部调用用量" : note;
        if (!proof.exempt.isEmpty()) explanation += "；工具协议明确拒绝，免计 " + proof.exempt;
        var settled = proof.billable.isEmpty() ? points.release(r.id,key+":release") :
            points.settleCumulative(r.id,AiTextUsage.totals(proof.billable),null,null,key);
        if (REVIEW.equals(settled.status)) {
            // Roll back a failed settlement attempt, including incremental reservations and ledger entries.
            throw new BusinessException(ErrorCode.AI_EXECUTION_STATUS_INVALID,"无法完成结算，请检查余额及计费规则。");
        }
        executions.updateSettlementSummary(settled);
        audit(tenant,r.id,actor,settled.status,explanation);
    }

    public Evidence evidence(long tenant,long execution) {
        var recorded = AiTextUsage.distinctCalls(calls.modelCallsForExecution(execution,tenant));
        var logged = recorded.stream().map(WorkflowAgentModelCall::attemptId)
            .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        var expected = jdbc.queryForList("""
            select id from ai_execution_attempt where execution_id=?
             and (provider_contacted=true or status in ('TIMED_OUT','ABANDONED','STARTED'))
            """,Long.class,execution);
        int missing = (int)expected.stream().filter(id -> !logged.contains(id)).count();
        var valid = jdbc.queryForList("""
            select a.id from ai_execution_attempt a join ai_execution_task e on a.execution_id=e.id
            where e.tenant_id=? and e.id=? and a.execution_version=e.execution_version and a.status not in ('STARTED','TIMED_OUT','ABANDONED')
              and not exists (select 1 from ai_call_log l where l.execution_id=e.id and l.attempt_id=a.id
                and (l.tenant_id<>e.tenant_id or l.execution_version is null or l.execution_version<>e.execution_version
                  or l.model_id is null or coalesce(e.resolved_model_id,e.requested_model_id) is null
                  or l.model_id<>coalesce(e.resolved_model_id,e.requested_model_id)))
            """,Long.class,tenant,execution);
        if (!valid.containsAll(logged) || !valid.containsAll(expected) || valid.isEmpty()) missing++;
        // Only the documented Chat/tool incompatibility qualifies, never a generic 400 or a timeout.
        var exempt = jdbc.queryForList("""
            select id from ai_call_log where tenant_id=? and execution_id=? and attempt_id is not null
             and provider='GPTPROTO_TEXT' and status='FAILED' and transport_outcome='FAILED' and business_outcome='NOT_REACHED'
             and provider_request_id is null and external_task_id is null and prompt_tokens is null and completion_tokens is null
             and cached_input_tokens is null and cache_write_tokens is null and total_tokens is null
             and error_message like 'AI_RESPONSE_INVALID AI 服务商返回 HTTP 400，URL：https://gptproto.com/v1/chat/completions，%'
             and error_message like '%"message":"Function tools with reasoning_effort are not supported for global.openai.gpt-6.2-sol in /v1/chat/completions. To use function tools, use /v1/responses.%'
             order by id
            """,Long.class,tenant,execution);
        var billable = recorded.stream().filter(call -> !exempt.contains(call.callLogId())).toList();
        if (billable.size()+exempt.size()!=recorded.size()) missing++;
        return new Evidence(billable,exempt,missing,valid.stream().mapToLong(Long::longValue).max().orElse(0));
    }

    private void audit(long tenant, long reservation, Long actor, String outcome, String reason) {
        jdbc.update("""
            insert into script_settlement_review_action (tenant_id,reservation_id,actor_id,outcome,reason,created_at)
            values (?,?,?,?,?,now())
            """, tenant, reservation, actor, outcome, reason);
    }

    public record Evidence(List<WorkflowAgentModelCall> billable,List<Long> exempt,int missingAttempts,long version) {
        public String action() {
            if (missingAttempts != 0 || (billable.isEmpty() && exempt.isEmpty()) || billable.stream().anyMatch(call ->
                call.callLogId()==null || call.attemptId()==null || !AiTextUsage.complete(call))) return "USAGE_UNVERIFIED";
            return billable.isEmpty() ? "RELEASE" : "SETTLE";
        }
    }
}
