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
        reservation.tenantId = 7L;
        reservation.createdAt = CUTOFF;
        reservation.status = "SETTLEMENT_REVIEW_REQUIRED";
        when(reservations.selectByExecutionId(30L)).thenReturn(reservation);
        when(jdbc.queryForList(any(String.class), eq(Long.class), eq(7L), eq(20L), eq(30L))).thenReturn(List.of(20L));
        when(jdbc.queryForList(any(String.class), eq(Long.class), eq(30L))).thenReturn(List.of(50L));
    }

    @Test
    void neverSettlesPartialUsageOrAProviderContactWithoutACallLog() {
        when(calls.modelCallsForExecution(30L, 7L)).thenReturn(List.of(call(50, null)), List.of(call(51, 10)));
        service.autoReview(7, 20, 30, CUTOFF);
        service.autoReview(7, 20, 30, CUTOFF);
        verifyNoInteractions(points);
    }

    @Test
    void settlesOnlyMatchedEvidenceAndDoesNotReapplyAfterSettlement() {
        when(calls.modelCallsForExecution(30L, 7L)).thenReturn(List.of(call(50, 10)));
        var usage = Map.of(AiUsageMetric.CALL, BigDecimal.ONE, AiUsageMetric.INPUT_TOKEN, BigDecimal.TEN,
            AiUsageMetric.OUTPUT_TOKEN, BigDecimal.valueOf(3), AiUsageMetric.CACHED_INPUT_TOKEN, BigDecimal.ZERO,
            AiUsageMetric.CACHE_WRITE_TOKEN, BigDecimal.ZERO);
        when(points.settleCumulative(40L, usage, null, null, "script-settlement-review:40"))
            .thenAnswer(invocation -> { reservation.status = "SETTLED"; return reservation; });
        service.autoReview(7, 20, 30, CUTOFF);
        service.autoReview(7, 20, 30, CUTOFF);
        verify(points).settleCumulative(40L, usage, null, null, "script-settlement-review:40");
        verify(executions).updateSettlementSummary(reservation);
    }

    @Test
    void leavesHistoricalReservationsForManualReview() {
        reservation.createdAt = CUTOFF.minusDays(1);
        service.autoReview(7, 20, 30, CUTOFF);
        verifyNoInteractions(calls, points);
    }

    @Test
    void manualNoteCannotChargeAndOrdinaryMembersCannotReview() {
        assertThatThrownBy(() -> service.review(7, 20, 30, "补查", true)).isInstanceOf(BusinessException.class);
        verify(executions, never()).requireTaskForUpdate(30L);
        var administrator = new AuthenticatedUser(8L, "", "", CUTOFF);
        when(principal.get()).thenReturn(Optional.of(administrator));
        when(principal.require()).thenReturn(administrator);
        when(authorization.roleCodes(8L)).thenReturn(List.of("PLATFORM_ADMIN"));
        when(authorization.hasPermission(8L, "PLATFORM_SCRIPT_SETTLEMENT_REVIEW")).thenReturn(true);
        service.review(7, 20, 30, "补查", false);
        verifyNoInteractions(calls, points);
    }

    private WorkflowAgentModelCall call(long attempt, Integer input) {
        return new WorkflowAgentModelCall(60L, 2L, 3L, "provider-request", "SUCCEEDED", "FAILED",
            attempt, input, 3, 0, 0);
    }
}
