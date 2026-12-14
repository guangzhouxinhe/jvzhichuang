package com.antshorttv.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import com.antshorttv.ai.ProjectAiConfigService;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.execution.AiExecutionResponse;
import com.antshorttv.execution.AiExecutionResponseMapper;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.execution.AiExecutionTaskEntity;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class ScriptAnalysisExecutionCoordinatorTest {
    @Test
    void doesNotQueueAnAnalysisRetryWhileSettlementNeedsReview() {
        AiExecutionService executionService = mock(AiExecutionService.class);
        ScriptAnalysisExecutionCoordinator coordinator = new ScriptAnalysisExecutionCoordinator(
            mock(ScriptAnalysisTaskMapper.class), mock(ScriptVersionMapper.class),
            mock(ProjectAiConfigService.class), executionService, mock(AiExecutionResponseMapper.class));
        ScriptAnalysisTaskEntity task = new ScriptAnalysisTaskEntity();
        task.setExecutionId(51L);
        AiExecutionTaskEntity failed = new AiExecutionTaskEntity();
        failed.id = 51L;
        failed.status = "FAILED";
        failed.pointSettlementStatus = "SETTLEMENT_REVIEW_REQUIRED";
        when(executionService.requireTaskForUpdate(51L)).thenReturn(failed);

        assertThatThrownBy(() -> coordinator.retry(task))
            .isInstanceOfSatisfying(BusinessException.class, error -> {
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.AI_EXECUTION_STATUS_INVALID);
                assertThat(error).hasMessageContaining("积分结算待核对");
            });
        verify(executionService, never()).retry(51L);
    }

    @Test
    void reservesWithTheTaskSnapshotWhenRetryingACanceledAnalysis() {
        ScriptAnalysisTaskMapper taskMapper = mock(ScriptAnalysisTaskMapper.class);
        ScriptVersionMapper versionMapper = mock(ScriptVersionMapper.class);
        ProjectAiConfigService projectAiConfig = mock(ProjectAiConfigService.class);
        AiExecutionService executionService = mock(AiExecutionService.class);
        AiExecutionResponseMapper responseMapper = mock(AiExecutionResponseMapper.class);
        ScriptAnalysisExecutionCoordinator coordinator = new ScriptAnalysisExecutionCoordinator(
            taskMapper, versionMapper, projectAiConfig, executionService, responseMapper);
        var modelLookup = mock(com.antshorttv.workflowagent.agent.WorkflowAgentModelLookup.class);
        ReflectionTestUtils.setField(coordinator, "workflowAgentModelLookup", modelLookup);
        var configSnapshot = mock(ScriptAnalysisConfigSnapshotService.class);
        ReflectionTestUtils.setField(coordinator, "configSnapshotService", configSnapshot);

        ScriptAnalysisTaskEntity task = new ScriptAnalysisTaskEntity();
        task.setId(22L);
        task.setTenantId(4L);
        task.setProjectId(27L);
        task.setScriptVersionId(18L);
        task.setExecutionId(79014L);
        task.setIdempotencyKey("script-analysis-task-22");
        AiExecutionTaskEntity canceled = new AiExecutionTaskEntity();
        canceled.id = 79014L;
        canceled.status = "CANCELED";
        AiExecutionTaskEntity restarted = new AiExecutionTaskEntity();
        restarted.id = 79015L;
        ScriptVersionEntity version = new ScriptVersionEntity();
        version.setContent("script");
        AiExecutionResponse response = mock(AiExecutionResponse.class);

        when(executionService.requireTaskForUpdate(79014L)).thenReturn(canceled);
        when(versionMapper.selectById(18L)).thenReturn(version);
        when(configSnapshot.modelIdFor(22L)).thenReturn(7L);
        when(executionService.restartCanceledWithReservation(
            eq(79014L), eq(22L), eq(7L), contains("79014"), contains("79014"), anyMap(), anyMap()
        )).thenReturn(restarted);
        when(responseMapper.toResponse(restarted)).thenReturn(response);

        assertThat(coordinator.retry(task)).isSameAs(response);
        verify(modelLookup).requireEnabledTextModel(7L);
        ArgumentCaptor<ScriptAnalysisTaskEntity> saved = ArgumentCaptor.forClass(ScriptAnalysisTaskEntity.class);
        verify(taskMapper).updateById(saved.capture());
        assertThat(saved.getValue().getExecutionId()).isEqualTo(79015L);
    }

    @Test
    void reservesOneAdditionalCallForTheTwoRoundGlobalAgent() {
        ScriptAnalysisExecutionCoordinator coordinator = new ScriptAnalysisExecutionCoordinator(
            mock(ScriptAnalysisTaskMapper.class), mock(ScriptVersionMapper.class),
            mock(ProjectAiConfigService.class), mock(AiExecutionService.class),
            mock(AiExecutionResponseMapper.class));

        assertThat(coordinator.maximumCallCount("script")).isEqualTo(5);
    }
}
