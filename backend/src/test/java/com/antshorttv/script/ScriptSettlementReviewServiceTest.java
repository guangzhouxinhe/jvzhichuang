package com.antshorttv.script;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.antshorttv.accounting.AiUsageMetric;
import com.antshorttv.authsession.AuthenticatedUser;
import com.antshorttv.common.BusinessException;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.execution.AiExecutionTaskEntity;
import com.antshorttv.platform.PlatformAuthorizationService;
import com.antshorttv.points.AiPointReservationEntity;
import com.antshorttv.points.AiPointReservationMapper;
import com.antshorttv.points.AiPointSettlementService;
import com.antshorttv.security.CurrentPrincipal;
import com.antshorttv.workflowagent.run.WorkflowAgentModelCall;
import com.antshorttv.workflowagent.run.WorkflowAgentRunRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class ScriptSettlementReviewServiceTest {
    private static final LocalDateTime CUTOFF = LocalDateTime.of(2026, 12, 14, 0, 0);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final WorkflowAgentRunRepository calls = mock(WorkflowAgentRunRepository.class);
    private final AiPointReservationMapper reservations = mock(AiPointReservationMapper.class);
    private final AiPointSettlementService points = mock(AiPointSettlementService.class);
    private final AiExecutionService executions = mock(AiExecutionService.class);
    private final PlatformAuthorizationService authorization = mock(PlatformAuthorizationService.class);
    private final CurrentPrincipal principal = mock(CurrentPrincipal.class);
    private final ScriptSettlementReviewService service =
        new ScriptSettlementReviewService(jdbc, calls, reservations, points, executions, authorization, principal);
    private final AiPointReservationEntity reservation = new AiPointReservationEntity();

    @BeforeEach
    void setUp() {
        var execution = new AiExecutionTaskEntity();
        execution.tenantId = 7L;
        execution.businessId = 20L;
        execution.businessType = "SCRIPT_ANALYSIS_TASK";
        execution.scene = "script_analysis";
        execution.status = "FAILED";
        when(executions.requireTaskForUpdate(30L)).thenReturn(execution);
        reservation.id = 40L;
        reservation.businessId = 20L;
        reservation.businessType = execution.businessType;
        reservation.executionVersion = execution.executionVersion = 1;
        reservation.tenantId = 7L;
        reservation.createdAt = CUTOFF;
        when(jdbc.queryForObject(any(String.class),eq(Long.class))).thenReturn(40L);
        when(jdbc.queryForList(org.mockito.ArgumentMatchers.contains("select a.id"),eq(Long.class),eq(7L),eq(30L))).thenReturn(List.of(50L));
        when(jdbc.queryForObject(any(String.class),eq(Integer.class),eq(7L),eq(40L))).thenReturn(0);
        reservation.status = "SETTLEMENT_REVIEW_REQUIRED";
        when(reservations.selectByExecutionId(30L)).thenReturn(reservation);
        when(jdbc.queryForList(any(String.class), eq(Long.class), eq(7L), eq(20L), eq(30L))).thenReturn(List.of(20L));
        when(jdbc.queryForList(any(String.class), eq(Long.class), eq(30L))).thenReturn(List.of(50L));
    }

    @Test
    void neverSettlesPartialUsageOrAProviderContactWithoutACallLog() {
        when(calls.modelCallsForExecution(30L, 7L)).thenReturn(List.of(call(50, null)), List.of(call(51, 10)));
        service.autoReview(7, 20, 30);
        service.autoReview(7, 20, 30);
        verifyNoInteractions(points);
    }

    @Test
    void settlesOnlyMatchedEvidenceAndDoesNotReapplyAfterSettlement() {
        when(calls.modelCallsForExecution(30L, 7L)).thenReturn(List.of(call(50, 10)));
        var usage = Map.of(AiUsageMetric.CALL, BigDecimal.ONE, AiUsageMetric.INPUT_TOKEN, BigDecimal.TEN,
            AiUsageMetric.OUTPUT_TOKEN, BigDecimal.valueOf(3), AiUsageMetric.CACHED_INPUT_TOKEN, BigDecimal.ZERO,
            AiUsageMetric.CACHE_WRITE_TOKEN, BigDecimal.ZERO);
        when(points.settleCumulative(40L, usage, null, null, "script-settlement-review:40:50"))
            .thenAnswer(invocation -> { reservation.status = "SETTLED"; return reservation; });
        service.autoReview(7, 20, 30);
        service.autoReview(7, 20, 30);
        verify(points).settleCumulative(40L, usage, null, null, "script-settlement-review:40:50");
        verify(executions).updateSettlementSummary(reservation);
    }

    @Test
    void respectsManualHoldEvenWithCompleteUsage() {
        when(jdbc.queryForObject(any(String.class),eq(Integer.class),eq(7L),eq(40L))).thenReturn(1);
        service.autoReview(7,20,30);
        verifyNoInteractions(calls,points);
    }

    @Test
    void leavesHistoricalReservationsForManualReview() {
        when(jdbc.queryForObject(any(String.class),eq(Long.class))).thenReturn(41L);
        service.autoReview(7, 20, 30);
        verifyNoInteractions(calls, points);
    }

    @Test
    void manualNoteCannotChargeAndOrdinaryMembersCannotReview() {
        assertThatThrownBy(() -> service.review(7, 20, 30, 50, "补查", "SETTLE")).isInstanceOf(BusinessException.class);
        verify(executions, never()).requireTaskForUpdate(30L);
        var administrator = new AuthenticatedUser(8L, "", "", CUTOFF);
        when(principal.get()).thenReturn(Optional.of(administrator));
        when(principal.require()).thenReturn(administrator);
        when(authorization.roleCodes(8L)).thenReturn(List.of("PLATFORM_ADMIN"));
        when(authorization.hasPermission(8L, "PLATFORM_SCRIPT_SETTLEMENT_REVIEW")).thenReturn(true);
        service.review(7, 20, 30, 50, "补查", "DEFER");
        verifyNoInteractions(points);
        verify(jdbc).update(any(String.class),eq(7L),eq(40L),eq(8L),eq("DEFERRED"),eq("补查"));
    }

    @Test
    void confirmedRejectionReleasesWithoutSettlingAndPriorSettlementRemains() {
        when(calls.modelCallsForExecution(30L,7L)).thenReturn(List.of(call(50,null)));
        when(jdbc.queryForList(org.mockito.ArgumentMatchers.contains("select id from ai_call_log"),eq(Long.class),eq(7L),eq(30L))).thenReturn(List.of(60L));
        when(points.release(40L,"script-settlement-review:40:50:release")).thenAnswer(invocation->{ reservation.status="RELEASED"; return reservation; });
        service.autoReview(7,20,30);
        verify(points).release(40L,"script-settlement-review:40:50:release");
        verify(executions).updateSettlementSummary(reservation);
    }

    private WorkflowAgentModelCall call(long attempt, Integer input) {
        return new WorkflowAgentModelCall(60L, 2L, 3L, "provider-request", "SUCCEEDED", "FAILED",
            attempt, input, 3, 0, 0);
    }
}
