package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.security.TenantContextResolver;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class VideoContinuationStartPermissionTest {
    @Test
    void refusesPreviewAndStartBeforePlanningEvenWhenNoShotsNeedGeneration() {
        var sequence = mock(VideoContinuationSequenceService.class);
        var runs = mock(VideoContinuationRunRepository.class);
        var tasks = mock(AiVideoTaskService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        var service = new VideoContinuationRunService(sequence, runs, tasks,
            mock(TenantContextResolver.class), true);
        ReflectionTestUtils.setField(service, "permissions", permissions);
        var denied = new BusinessException(ErrorCode.FORBIDDEN, "Revoked");
        doThrow(denied).when(permissions).require(1L, 2L, "AI_VIDEO_TASK:CREATE");

        assertThatThrownBy(() -> service.preview(1L, 2L, 1, List.of(), List.of())).isSameAs(denied);
        assertThatThrownBy(() -> service.start(1L, 2L, 1, BigDecimal.TEN, List.of(), List.of())).isSameAs(denied);
        verifyNoInteractions(sequence, runs, tasks);
    }
}
