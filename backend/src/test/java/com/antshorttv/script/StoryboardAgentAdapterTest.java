package com.antshorttv.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.antshorttv.execution.AiExecutionClaim;
import com.antshorttv.execution.AiExecutionContext;
import com.antshorttv.execution.AiExecutionAttemptEntity;
import com.antshorttv.execution.AiExecutionAttemptMapper;
import com.antshorttv.execution.AiExecutionTaskEntity;
import com.antshorttv.workflowagent.run.WorkflowAgentModelCall;
import com.antshorttv.workflowagent.run.WorkflowAgentRunInput;
import com.antshorttv.workflowagent.run.WorkflowAgentRunResult;
import com.antshorttv.workflowagent.run.WorkflowAgentRunner;
import com.antshorttv.workflowagent.tool.StoryboardToolDataService;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.ai.AiGatewayException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class StoryboardAgentAdapterTest {
    private final WorkflowAgentRunner runner = mock(WorkflowAgentRunner.class);
    private final StoryboardToolDataService storyboards = mock(StoryboardToolDataService.class);
    private final AiExecutionAttemptMapper attempts = mock(AiExecutionAttemptMapper.class);

    @Test
    void explicitOverwritePassesVideoProtectionRanges() {
        var protectedRanges = List.of(java.util.Map.of("sourceFrom", "S0002", "sourceTo", "S0004"));
        when(storyboards.protectedSourceRanges(11L, 22L, 44L, true)).thenReturn(protectedRanges);
        when(runner.runFormal(any())).thenReturn(new WorkflowAgentRunResult(601L, "{\"saved\":true}", List.of()));
        when(storyboards.hasCompleteRunSet(11L, 22L, 44L, 601L)).thenReturn(true);
        new StoryboardAgentAdapter(runner, storyboards, attempts).execute(operation(), 44L, execution(), false, true);
        ArgumentCaptor<WorkflowAgentRunInput> input = ArgumentCaptor.forClass(WorkflowAgentRunInput.class);
        verify(runner).runFormal(input.capture());
        assertThat(input.getValue().trustedToolState()).containsEntry("overwritePrompts", true)
            .containsEntry("materialOverwrite", false).containsEntry("protectedSourceRanges", protectedRanges);
    }

    @Test
    void rejectsProtectedEditsBeforePreparingContextOrCallingTheModel() {
        EpisodePromptContextService contexts = mock(EpisodePromptContextService.class);
        org.mockito.Mockito.doThrow(new BusinessException(ErrorCode.WORKFLOW_AGENT_TOOL_INVALID, "人工编辑"))
            .when(storyboards).protectedSourceRanges(11L, 22L, 44L);
        var adapter = new StoryboardAgentAdapter(runner, storyboards, attempts, contexts);
        assertThatThrownBy(() -> adapter.execute(operation(), 44L, execution(), true))
            .isInstanceOf(NonRetryableStoryboardException.class).hasMessageContaining("人工编辑");
        org.mockito.Mockito.verifyNoInteractions(contexts, runner, attempts);
    }

    @Test
    void attachesTheExistingEpisodeContextWithoutAGeneratedSummaryOrDynamicAssets() {
        EpisodePromptContextService contexts = mock(EpisodePromptContextService.class);
        when(contexts.prepareStoryboard(any(), any(), any())).thenReturn(
            new EpisodePromptContextService.Prepared(501L, "COMMON_PREFIX", "CACHE_KEY", "HASH"));
        StoryboardAgentAdapter adapter = new StoryboardAgentAdapter(
            runner, storyboards, attempts, contexts);
        when(runner.runFormal(any())).thenReturn(
            new WorkflowAgentRunResult(601L, "{\"saved\":true}", List.of()));
        when(storyboards.hasCompleteRunSet(11L, 22L, 44L, 601L)).thenReturn(true);
        when(attempts.selectById(77L)).thenReturn(new AiExecutionAttemptEntity());

        adapter.execute(operation(), 44L, execution());

        ArgumentCaptor<WorkflowAgentRunInput> input = ArgumentCaptor.forClass(WorkflowAgentRunInput.class);
        verify(runner).runFormal(input.capture());
        assertThat(input.getValue().stableContext()).isEqualTo("COMMON_PREFIX")
            .doesNotContain("summary", "assets");
        assertThat(input.getValue().promptCacheKey()).isEqualTo("CACHE_KEY");
    }

    @Test
    void preservesInfrastructureFailureDuringPreflight() {
        var failure = new org.springframework.dao.TransientDataAccessResourceException("database unavailable");
        org.mockito.Mockito.doThrow(failure).when(storyboards).protectedSourceRanges(11L, 22L, 44L);
        var adapter = new StoryboardAgentAdapter(runner, storyboards, attempts);
        assertThatThrownBy(() -> adapter.execute(operation(), 44L, execution())).isSameAs(failure);
        org.mockito.Mockito.verifyNoInteractions(runner, attempts);
    }

    @Test
    void runsOneEpisodeWithTrustedExecutionScopeAndFrozenTextModel() {
        StoryboardAgentAdapter adapter = new StoryboardAgentAdapter(runner, storyboards, attempts);
        ScriptAiOperationEntity operation = operation();
        AiExecutionContext execution = execution();
        WorkflowAgentModelCall call = new WorkflowAgentModelCall(
            901L, 801L, 701L, "provider-request", "SUCCEEDED", "SUCCEEDED");
        when(runner.runFormal(any())).thenReturn(
            new WorkflowAgentRunResult(601L, "{\"saved\":true}", List.of(call)));
        when(storyboards.hasCompleteRunSet(11L, 22L, 44L, 601L)).thenReturn(true);
        AiExecutionAttemptEntity attempt = new AiExecutionAttemptEntity();
        attempt.retryCount = 2;
        when(attempts.selectById(77L)).thenReturn(attempt);
        var protectedRanges = List.of(java.util.Map.of("sourceFrom", "S0002", "sourceTo", "S0004"));
        when(storyboards.protectedSourceRanges(11L, 22L, 44L)).thenReturn(protectedRanges);

        StoryboardAgentAdapter.Execution result = adapter.execute(operation, 44L, execution, true);

        ArgumentCaptor<WorkflowAgentRunInput> input = ArgumentCaptor.forClass(WorkflowAgentRunInput.class);
        verify(runner).runFormal(input.capture());
        assertThat(input.getValue().tenantId()).isEqualTo(11L);
        assertThat(input.getValue().projectId()).isEqualTo(22L);
        assertThat(input.getValue().scriptId()).isEqualTo(33L);
        assertThat(input.getValue().episodeId()).isEqualTo(44L);
        assertThat(input.getValue().taskId()).isEqualTo(55L);
        assertThat(input.getValue().executionId()).isEqualTo(66L);
        assertThat(input.getValue().attemptId()).isEqualTo(77L);
        assertThat(input.getValue().executionVersion()).isEqualTo(3);
        assertThat(input.getValue().modelIdOverride()).isEqualTo(88L);
        assertThat(input.getValue().trustedToolState()).containsEntry("materialOverwrite", true);
        assertThat(input.getValue().trustedToolState()).containsEntry("protectedSourceRanges", protectedRanges);
        assertThat(input.getValue().input())
            .contains("服务端准备", "schemaVersion 3", "save_episode_storyboards")
            .doesNotContain("读取可信上下文");
        assertThat(result.agentRunId()).isEqualTo(601L);
        assertThat(result.modelCalls()).containsExactly(call);
        verify(storyboards).annotateRunDiagnostics(11L, 22L, 44L, 601L, 1, 2);
    }

    @Test
    void rejectsACompletedRunWithoutItsCompleteCommittedStoryboardSet() {
        StoryboardAgentAdapter adapter = new StoryboardAgentAdapter(runner, storyboards, attempts);
        when(runner.runFormal(any())).thenReturn(
            new WorkflowAgentRunResult(601L, "model text only", List.of()));
        when(storyboards.hasCompleteRunSet(11L, 22L, 44L, 601L)).thenReturn(false);

        assertThatThrownBy(() -> adapter.execute(operation(), 44L, execution()))
            .isInstanceOf(NonRetryableStoryboardException.class)
            .hasMessageContaining("完整正式分镜");
    }

    @Test
    void marksDeterministicRunnerFailureAsNonRetryableButPreservesGatewayFailures() {
        StoryboardAgentAdapter adapter = new StoryboardAgentAdapter(runner, storyboards, attempts);
        when(runner.runFormal(any())).thenThrow(
            new BusinessException(ErrorCode.WORKFLOW_AGENT_TOOL_INVALID, "invalid segment"));
        assertThatThrownBy(() -> adapter.execute(operation(), 44L, execution()))
            .isInstanceOf(NonRetryableStoryboardException.class)
            .hasMessageContaining("invalid segment");

        org.mockito.Mockito.reset(runner);
        when(runner.runFormal(any())).thenThrow(
            new AiGatewayException(ErrorCode.AI_PROVIDER_TIMEOUT, "timeout"));
        assertThatThrownBy(() -> adapter.execute(operation(), 44L, execution()))
            .isInstanceOf(AiGatewayException.class);
    }

    private ScriptAiOperationEntity operation() {
        ScriptAiOperationEntity operation = new ScriptAiOperationEntity();
        operation.id = 55L;
        operation.tenantId = 11L;
        operation.projectId = 22L;
        operation.scriptId = 33L;
        operation.createdBy = 99L;
        return operation;
    }

    private AiExecutionContext execution() {
        AiExecutionTaskEntity task = new AiExecutionTaskEntity();
        task.id = 66L;
        task.requestedModelId = 87L;
        task.resolvedModelId = 88L;
        task.executionVersion = 3;
        return new AiExecutionContext(task, new AiExecutionClaim(66L, 77L, "claim", 3, "SUBMIT"));
    }
}
