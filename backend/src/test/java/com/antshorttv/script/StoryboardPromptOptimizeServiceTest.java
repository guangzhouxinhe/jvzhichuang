package com.antshorttv.script;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.antshorttv.ai.*;
import com.antshorttv.common.*;
import com.antshorttv.execution.*;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.workflowagent.skill.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class StoryboardPromptOptimizeServiceTest {
    final ProjectPermissionGuard permissions=mock(ProjectPermissionGuard.class);
    final StoryboardMapper boards=mock(StoryboardMapper.class);
    final AiInvocationService invocation=mock(AiInvocationService.class);
    final ProjectAiConfigService models=mock(ProjectAiConfigService.class);
    final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    final StoryboardPromptOptimizeService service=new StoryboardPromptOptimizeService(permissions,boards,models,
        mock(WorkflowSkillService.class),mock(StoryboardAssetReferenceRepository.class),mock(ScriptAiOperationService.class),
        mock(PromptHistory.class),invocation,jdbc,new ObjectMapper());

    @Test void rejectsCrossProjectBoardsBeforeReadingModels() {
        assertThatThrownBy(()->service.options(1L,2L,3L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(models,invocation);
    }
    @Test void deniesUnauthorizedSubmissionBeforeModelAccess() {
        when(permissions.require(1L,2L,"PROMPT:AI_GENERATE")).thenThrow(new BusinessException(ErrorCode.FORBIDDEN,"denied"));
        assertThatThrownBy(()->service.submit(1L,2L,3L,
            new StoryboardPromptOptimizeController.Input(4L,null,null,"instruction",null,null),"key"))
            .isInstanceOf(BusinessException.class);
        verifyNoInteractions(boards,models,invocation);
    }
    @Test void retainsDuplicateMarkersForValidation() {
        assertThat(StoryboardPromptOptimizeService.markers("[[REF:0]] [[REF:0]]"))
            .containsExactly("[[REF:0]]","[[REF:0]]");
    }
    @Test void normalizesHarmlessMarkerWhitespace() {
        assertThat(StoryboardPromptOptimizeService.markers("[[ REF : 0 ]] [[REF:1]]"))
            .containsExactly("[[REF:0]]", "[[REF:1]]");
    }
    @Test @SuppressWarnings("unchecked") void executesWithFrozenModelAndSkillWithoutUpdatingStoryboard() throws Exception {
        var json=new ObjectMapper();
        var operation=new ScriptAiOperationEntity(); operation.id=8L; operation.tenantId=1L; operation.projectId=2L;
        operation.redactedInputJson=json.writeValueAsString(new StoryboardPromptOptimizeInput(3L,7L,"原稿[[REF:0]]","慢推镜头",
            "原文",true,"skill","规则","revision-1","不新增人物",null));
        when(boards.selectActive(1L,2L,3L)).thenReturn(new StoryboardEntity());
        var task=new AiExecutionTaskEntity(); task.id=9L; task.tenantId=1L; task.userId=4L; task.projectId=2L;
        task.requestedModelId=7L; task.executionVersion=1;
        var context=new AiExecutionContext(task,new AiExecutionClaim(9L,10L,"claim",1,"SUBMIT"));
        AiInvocationResult<AiTextResponse> call=mock(AiInvocationResult.class);
        when(call.content()).thenReturn("慢推[[ REF : 0 ]]");
        when(call.response()).thenReturn(new AiTextResponse("慢推[[REF:0]]","req",10,20,30,1L,java.util.Map.of(),"stop",false));
        when(invocation.invokeText(any())).thenReturn(call);
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        assertThat(service.execute(operation,context).resultId()).isEqualTo(9L);
        verify(invocation).invokeText(argThat(r -> r.modelId().equals(7L) && r.executionId().equals(9L)
            && r.textRequest().userPrompt().contains("不新增人物") && r.textRequest().userPrompt().contains("原文")));
        verify(boards,never()).updateById(any(StoryboardEntity.class));
        ArgumentCaptor<Object[]> args=ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(anyString(),args.capture());
        assertThat(args.getValue()[0]).isEqualTo("慢推[[REF:0]]");
        when(call.content()).thenReturn("丢失引用");
        assertThatThrownBy(()->service.execute(operation,context)).isInstanceOf(StoryboardPromptOptimizeService.InvalidResult.class);
    }

    @Test @SuppressWarnings("unchecked") void onlyOneCorrectionIsAllowedAndBillableUsageIsFirstCall() throws Exception {
        var json=new ObjectMapper();
        var op=new ScriptAiOperationEntity(); op.id=8L; op.tenantId=1L; op.projectId=2L;
        var doc=json.readTree("{\"version\":3,\"nodes\":[{\"type\":\"text\",\"text\":\"抬头\"}]}");
        var snapshot=new PromptRevision.Context(doc,doc,null,null,java.util.List.of(),json.createObjectNode(),java.util.List.of());
        op.redactedInputJson=json.writeValueAsString(new StoryboardPromptOptimizeInput(3L,7L,"抬头","慢一点",
            "原文",true,"system","系统优化","rev","只改选区",snapshot));
        when(boards.selectActive(1L,2L,3L)).thenReturn(new StoryboardEntity());
        var task=new AiExecutionTaskEntity(); task.id=9L; task.tenantId=1L; task.userId=4L; task.projectId=2L;
        task.requestedModelId=7L; task.executionVersion=1;
        var context=new AiExecutionContext(task,new AiExecutionClaim(9L,10L,"claim",1,"SUBMIT"));
        AiInvocationResult<AiTextResponse> first=mock(AiInvocationResult.class),second=mock(AiInvocationResult.class);
        for(var call:java.util.List.of(first,second)) when(call.response()).thenReturn(
            new AiTextResponse("text","req",10,20,30,1L,java.util.Map.of(),"stop",false));
        when(first.content()).thenReturn("{\"edits\":[{\"index\":0,\"text\":\"抬头看向远处\"}]}");
        when(second.content()).thenReturn("{\"edits\":[{\"index\":0,\"text\":\"慢抬头\"}]}");
        when(invocation.invokeText(any())).thenReturn(first,second,first,first);
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        var result=service.execute(op,context);
        assertThat(result.invocations()).containsExactly(first,second);
        assertThat(StoryboardPromptOptimizeService.billable(result.invocations())).containsExactly(first);
        assertThatThrownBy(()->service.execute(op,context)).isInstanceOf(StoryboardPromptOptimizeService.InvalidResult.class)
            .hasMessageContaining("150%");
        verify(invocation,times(4)).invokeText(any());
    }
}
