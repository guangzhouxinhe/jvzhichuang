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

    public record View(String status, String reason, BigDecimal frozenPoints, BigDecimal settledPoints,
                       int recordedCalls, int confirmedCalls, int unverifiedAttempts, boolean canReview,
                       String lastReviewNote) {}

    public View describe(long tenant, Long executionId) {
        if (executionId == null) return new View("PENDING", null, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, 0, false, null);
        var reservation = reservations.selectByExecutionId(executionId);
        if (reservation == null || !reservation.tenantId.equals(tenant)) {
            return new View("NOT_RECORDED", null, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, 0, false, null);
        }
        boolean pending = REVIEW.equals(reservation.status);
        Evidence evidence = pending ? evidence(tenant, executionId) : new Evidence(List.of(), 0);
        String note = pending ? jdbc.queryForList("""
            select reason from script_settlement_review_action where tenant_id=? and reservation_id=?
            and outcome='DEFERRED' order by id desc limit 1
            """, String.class, tenant, reservation.id).stream().findFirst().orElse(null) : null;
        boolean mayReview = pending && canReview();
        return new View(reservation.status,
            pending ? evidence.complete() ? "EVIDENCE_READY" : "USAGE_UNVERIFIED" : null,
            reservation.reservedPoints.subtract(reservation.settledPoints).subtract(reservation.releasedPoints).max(BigDecimal.ZERO),
            reservation.settledPoints, evidence.calls().size(), (int) evidence.calls().stream().filter(AiTextUsage::complete).count(),
            evidence.missingAttempts(), mayReview, mayReview ? note : null);
    }

    @Transactional
    public void review(long tenant, long task, long execution, String note, boolean confirmSettlement) {
        if (!canReview()) throw new BusinessException(ErrorCode.FORBIDDEN, "仅有结算复核权限的平台管理员可操作。");
        apply(tenant, task, execution, principal.require().userId(), reason(note), null, confirmSettlement);
    }

    @Transactional
    public void autoReview(long tenant, long task, long execution, LocalDateTime cutoff) {
        if (cutoff != null) apply(tenant, task, execution, null, null, cutoff, true);
    }

    static String reason(String text) {
        String value = text == null ? "" : text.strip();
        if (value.isEmpty() || value.length() > 500) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请填写 1 至 500 字的操作原因。");
        }
        return value;
    }

    private void apply(long tenant, long task, long executionId, Long actor, String note, LocalDateTime cutoff, boolean confirm) {
        var execution = executions.requireTaskForUpdate(executionId);
        if (!execution.tenantId.equals(tenant) || !"SCRIPT_ANALYSIS_TASK".equals(execution.businessType)
            || !ScriptAnalysisExecutionCoordinator.SCENE.equals(execution.scene) || !Long.valueOf(task).equals(execution.businessId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "执行记录与解析任务不匹配。");
        }
        if (jdbc.queryForList("""
            select id from script_analysis_task where tenant_id=? and id=? and execution_id=? for update
            """, Long.class, tenant, task, executionId).isEmpty()) {
            if (actor == null) return;
            throw new BusinessException(ErrorCode.AI_EXECUTION_STATUS_INVALID, "解析执行已变更，请刷新后复核。");
        }
        if (!TERMINAL.contains(execution.status)) {
            if (actor == null) return;
            throw new BusinessException(ErrorCode.AI_EXECUTION_STATUS_INVALID, "请等待执行结束后复核。");
        }
        var reservation = reservations.selectByExecutionId(executionId);
        if (reservation == null || !reservation.tenantId.equals(tenant) || !REVIEW.equals(reservation.status)
            || (cutoff != null && reservation.createdAt.isBefore(cutoff))) return;
        if (!confirm) {
            audit(tenant, reservation.id, actor, "DEFERRED", note);
            return;
        }
        Evidence evidence = evidence(tenant, executionId);
        if (!evidence.complete()) {
            if (actor != null) throw new BusinessException(ErrorCode.AI_EXECUTION_STATUS_INVALID, "用量证据不完整，无法确认结算。");
            return;
        }
        String explanation = actor == null ? "已核对所有已记录的供应商用量" : note;
        var settled = points.settleCumulative(reservation.id, AiTextUsage.totals(evidence.calls()), null,
            null, "script-settlement-review:" + reservation.id);
        executions.updateSettlementSummary(settled);
        if ("SETTLED".equals(settled.status)) audit(tenant, reservation.id, actor, "SETTLED", explanation);
        else if (actor != null) audit(tenant, reservation.id, actor, "DEFERRED", explanation);
    }

    private Evidence evidence(long tenant, long execution) {
        var recorded = AiTextUsage.distinctCalls(calls.modelCallsForExecution(execution, tenant));
        Set<Long> loggedAttempts = recorded.stream().map(WorkflowAgentModelCall::attemptId)
            .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        var expected = jdbc.queryForList("""
            select id from ai_execution_attempt where execution_id=?
            and (provider_contacted=true or status in ('TIMED_OUT', 'ABANDONED'))
            """, Long.class, execution);
        return new Evidence(recorded, (int) expected.stream().filter(id -> !loggedAttempts.contains(id)).count());
    }

    private void audit(long tenant, long reservation, Long actor, String outcome, String reason) {
        jdbc.update("""
            insert into script_settlement_review_action (tenant_id,reservation_id,actor_id,outcome,reason,created_at)
            values (?,?,?,?,?,now())
            """, tenant, reservation, actor, outcome, reason);
    }

    record Evidence(List<WorkflowAgentModelCall> calls, int missingAttempts) {
        boolean complete() {
            return missingAttempts == 0 && !calls.isEmpty() && calls.stream().allMatch(call ->
                call.callLogId() != null && call.attemptId() != null && AiTextUsage.complete(call));
        }
    }
}
