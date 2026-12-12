package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.ProjectPermissionGuard;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class VideoTailClipControllerTest {
    @Test
    void previewRequiresReadyMaterialAndUsesPrivateDeliveryPath() {
        var repository = mock(VideoTailClipRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        when(repository.status(1L, 2L, 7L)).thenReturn(new VideoTailClipRepository.Status(7L, 8L, false, "READY", 9L, null));
        var request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        var controller = new VideoTailClipController(repository, sources, permissions);
        assertThatThrownBy(() -> controller.preview(2L, 3L, 7L, request)).isInstanceOf(BusinessException.class);
        when(repository.preview(1L, 2L, 7L)).thenReturn("/materials/1/2/video-clips/202611/7/v1/original.mp4");
        var response = controller.preview(2L, 3L, 7L, request);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().data().url())
            .isEqualTo("/materials/1/2/video-clips/202611/7/v1/original.mp4");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("private, no-store");
        verify(permissions, times(2)).require(1L, 2L, "AI_VIDEO_TASK:VIEW");
        verify(sources, times(2)).require(1L, 2L, 3L, 8L);
    }

    @Test
    void deniedStatusDoesNotReadClipRecords() {
        var repository = mock(VideoTailClipRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        when(permissions.require(1L, 2L, "AI_VIDEO_TASK:VIEW"))
            .thenThrow(new BusinessException(ErrorCode.NOT_FOUND, "denied"));
        var request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        assertThatThrownBy(() -> new VideoTailClipController(repository, sources, permissions)
            .status(2L, 3L, 7L, request)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(repository, sources);
    }

    @Test
    void missingClipCannotExposeAnotherProjectsSource() {
        var repository = mock(VideoTailClipRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        var request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        assertThatThrownBy(() -> new VideoTailClipController(repository, sources, permissions)
            .status(2L, 3L, 7L, request)).isInstanceOf(BusinessException.class);
        verify(repository).status(1L, 2L, 7L);
        verifyNoInteractions(sources);
    }

    @Test
    void retryRejectsUnrelatedSourceBeforeChangingState() {
        var repository = mock(VideoTailClipRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        when(repository.status(1L, 2L, 7L)).thenReturn(new VideoTailClipRepository.Status(7L, 8L, false, "FAILED", null, "failure"));
        when(sources.require(1L, 2L, 3L, 8L)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND, "unrelated"));
        var controller = new VideoTailClipController(repository, sources, permissions);
        var request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        assertThatThrownBy(() -> controller.retry(2L, 3L, 7L, request)).isInstanceOf(BusinessException.class);
        verify(repository, never()).retry(anyLong(), anyLong(), anyLong(), any());
    }

    @Test
    void retryChecksPermissionsAndReturnsPersistedStatus() {
        var repository = mock(VideoTailClipRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        var before = new VideoTailClipRepository.Status(7L, 8L, true, "FAILED", null, "failure");
        var after = new VideoTailClipRepository.Status(7L, 8L, true, "UPLOADED", null, null);
        when(repository.status(1L, 2L, 7L)).thenReturn(before, after);
        when(repository.retry(eq(1L), eq(2L), eq(7L), any())).thenReturn(true);
        var request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        var response = new VideoTailClipController(repository, sources, permissions).retry(2L, 3L, 7L, request);
        assertThat(response.data()).isEqualTo(after);
        var order = inOrder(permissions, repository, sources);
        order.verify(permissions).require(1L, 2L, "STORYBOARD:EDIT");
        order.verify(permissions).require(1L, 2L, "AI_VIDEO_TASK:VIEW");
        order.verify(repository).status(1L, 2L, 7L);
        order.verify(sources).require(1L, 2L, 3L, 8L);
        order.verify(repository).retry(eq(1L), eq(2L), eq(7L), any());
    }
}
