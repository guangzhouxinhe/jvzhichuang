package com.antshorttv.script;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import com.antshorttv.ai.*;
import com.antshorttv.common.*;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.security.TenantContext;
import org.junit.jupiter.api.Test;

class AssetPromptPolishServiceTest {
    final ProjectPermissionGuard permissions = mock(ProjectPermissionGuard.class);
    final ProjectAiConfigService models = mock(ProjectAiConfigService.class);
    final AiInvocationService invocation = mock(AiInvocationService.class);
    final AssetPromptPolishService service = new AssetPromptPolishService(permissions, models, invocation);

    @Test @SuppressWarnings("unchecked") void usesScriptAnalysisModelAndReturnsDraftOnly() {
        when(permissions.require(1L, 2L, "ELEMENT:EDIT")).thenReturn(new TenantContext(3L, 1L, 4L, "OWNER"));
        when(models.resolveModelId(1L, 2L, "TEXT")).thenReturn(6L);
        AiInvocationResult<AiTextResponse> result = mock(AiInvocationResult.class);
        when(result.content()).thenReturn(" 蓝色外套 ");
        when(result.response()).thenReturn(new AiTextResponse("蓝色外套", "req", 10, 20, 30, 1L, java.util.Map.of(), "stop", false));
        when(invocation.invokeText(any())).thenReturn(result);
        assertThat(service.polish(1L, 2L, "原提示词", "蓝色外套")).isEqualTo("蓝色外套");
        verify(invocation).invokeText(argThat(r -> r.modelId().equals(6L) && r.userId().equals(3L)
            && r.tenantId().equals(1L) && r.projectId().equals(2L)
            && r.textRequest().userPrompt().contains("原提示词") && r.textRequest().userPrompt().contains("蓝色外套")));
        when(result.response()).thenReturn(new AiTextResponse("半截", "req", 10, 20, 30, 1L, java.util.Map.of(), "length", true));
        assertThatThrownBy(() -> service.polish(1L, 2L, "原提示词", "蓝色外套")).isInstanceOf(BusinessException.class);
    }

    @Test void deniesUnauthorizedUsersBeforeCallingModel() {
        when(permissions.require(1L, 2L, "ELEMENT:EDIT")).thenThrow(new BusinessException(ErrorCode.FORBIDDEN, "无权访问"));
        assertThatThrownBy(() -> service.polish(1L, 2L, "原提示词", "修改")).isInstanceOf(BusinessException.class);
        verifyNoInteractions(models, invocation);
    }

    @Test void rejectsEmptyOrOversizedInput() {
        assertThatThrownBy(() -> service.polish(1L, 2L, "", "修改")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.polish(1L, 2L, "原提示词", "字".repeat(2001))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(invocation);
    }
}
