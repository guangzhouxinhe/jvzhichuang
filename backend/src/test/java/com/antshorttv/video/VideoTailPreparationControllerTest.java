package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class VideoTailPreparationControllerTest {
    @Test
    void lookupValidatesPermissionsAndSourceWithoutEnqueuing() {
        var repository = mock(VideoTailPreparationRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        var request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        var controller = new VideoTailPreparationController(repository, sources, permissions);
        var status = new VideoTailPreparationRepository.Status(7L, 4L, false, "FAILED", null, "failure");
        when(repository.find(1L, 2L, 3L, 4L, false)).thenReturn(status);
        assertThat(controller.find(2L, 3L, 4L, false, request).data()).isEqualTo(status);
        var order = inOrder(permissions, sources, repository);
        order.verify(permissions).require(1L, 2L, "STORYBOARD:VIEW");
        order.verify(permissions).require(1L, 2L, "AI_VIDEO_TASK:VIEW");
        order.verify(sources).require(1L, 2L, 3L, 4L);
        order.verify(repository).find(1L, 2L, 3L, 4L, false);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void enqueuesOnlyAfterPermissionsAndSourceValidation() {
        var repository = mock(VideoTailPreparationRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        when(permissions.require(1L, 2L, "STORYBOARD:EDIT")).thenReturn(new TenantContext(9L, 1L, 10L, "MEMBER"));
        when(repository.enqueue(eq(1L), eq(2L), eq(3L), eq(4L), eq(false), eq(9L), any())).thenReturn(7L);
        var status = new VideoTailPreparationRepository.Status(7L, 4L, false, "PENDING", null, null);
        when(repository.status(1L, 2L, 3L, 7L)).thenReturn(status);
        var request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        var controller = new VideoTailPreparationController(repository, sources, permissions);
        assertThat(controller.prepare(2L, 3L, new VideoTailPreparationController.PrepareRequest(4L, false), request).data())
            .isEqualTo(status);
        var order = inOrder(permissions, sources, repository);
        order.verify(permissions).require(1L, 2L, "STORYBOARD:EDIT");
        order.verify(permissions).require(1L, 2L, "AI_VIDEO_TASK:VIEW");
        order.verify(sources).require(1L, 2L, 3L, 4L);
        order.verify(repository).enqueue(eq(1L), eq(2L), eq(3L), eq(4L), eq(false), eq(9L), any());
    }

    @Test
    void invalidSourceCannotCreatePreparation() {
        var repository = mock(VideoTailPreparationRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        when(sources.require(1L, 2L, 3L, 4L)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND, "unrelated"));
        var request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        assertThatThrownBy(() -> new VideoTailPreparationController(repository, sources, permissions)
            .prepare(2L, 3L, new VideoTailPreparationController.PrepareRequest(4L, false), request))
            .isInstanceOf(BusinessException.class);
        verifyNoInteractions(repository);
    }
}
