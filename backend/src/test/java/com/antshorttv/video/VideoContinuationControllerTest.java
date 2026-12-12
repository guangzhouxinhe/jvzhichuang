package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.ProjectPermissionGuard;
import java.util.List;
import org.junit.jupiter.api.Test;

class VideoContinuationControllerTest {
    @Test
    void previewChecksScopeAndPermissionsBeforeReturningPrivateDeliveryUrl() {
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        var controller = new VideoContinuationController(sources, permissions, mock(VideoContinuationSettingsService.class));
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        when(sources.require(1L, 2L, 3L, 8L)).thenReturn(new VideoContinuationSourceService.Source(
            8L, 7L, 2, "materials/1/2/private.mp4", java.math.BigDecimal.TEN, true));
        var result = controller.preview(2L, 3L, 8L, request);
        assertThat(result.getBody().data().url()).isEqualTo("/materials/1/2/private.mp4");
        assertThat(result.getHeaders().getCacheControl()).isEqualTo("private, no-store");
        var order = inOrder(permissions, sources);
        order.verify(permissions).require(1L, 2L, "STORYBOARD:EDIT");
        order.verify(permissions).require(1L, 2L, "AI_VIDEO_TASK:VIEW");
        order.verify(sources).require(1L, 2L, 3L, 8L);
        when(sources.require(1L, 2L, 3L, 9L)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND, "Unavailable"));
        assertThatThrownBy(() -> controller.preview(2L, 3L, 9L, request)).isInstanceOf(BusinessException.class);
    }

    @Test
    void configurationIncludesServerAvailabilityWithoutChangingStoredChoice() {
        var settings = mock(VideoContinuationSettingsService.class);
        when(settings.get(1L, 2L, 3L)).thenReturn(new VideoContinuationSettingsService.Settings(true, 8L, false));
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        var controller = new VideoContinuationController(mock(VideoContinuationSourceService.class),
            mock(ProjectPermissionGuard.class), settings);
        assertThat(controller.get(2L, 3L, request).data().available()).isFalse();
        assertThat(controller.get(2L, 3L, request).data().sourceResultId()).isEqualTo(8L);
        when(settings.available()).thenReturn(true);
        assertThat(controller.get(2L, 3L, request).data().available()).isTrue();
    }

    @Test
    void requiresBothPermissionsBeforeReadingSourceOptions() {
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        var controller = new VideoContinuationController(sources, permissions, mock(VideoContinuationSettingsService.class));
        when(permissions.require(1L, 2L, "AI_VIDEO_TASK:VIEW"))
            .thenThrow(new BusinessException(ErrorCode.NOT_FOUND, "denied"));

        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        assertThatThrownBy(() -> controller.options(2L, 3L, request)).isInstanceOf(BusinessException.class);
        verify(permissions).require(1L, 2L, "STORYBOARD:EDIT");
        verifyNoInteractions(sources);
    }

    @Test
    void returnsPublicSourceMetadataWithoutObjectKey() throws Exception {
        var sources = mock(VideoContinuationSourceService.class);
        var permissions = mock(ProjectPermissionGuard.class);
        when(sources.options(1L, 2L, 3L)).thenReturn(List.of(
            new VideoContinuationSourceService.Source(8L, 7L, 2, "materials/1/2/private.mp4",
                new java.math.BigDecimal("5.00"), true)));
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "1");
        var result = new VideoContinuationController(sources, permissions, mock(VideoContinuationSettingsService.class))
            .options(2L, 3L, request);
        String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(result);
        assertThat(json).contains("\"resultId\":8", "\"storyboardId\":7", "\"selected\":true")
            .doesNotContain("materials/", "storageKey");
        var order = inOrder(permissions, sources);
        order.verify(permissions).require(1L, 2L, "STORYBOARD:EDIT");
        order.verify(permissions).require(1L, 2L, "AI_VIDEO_TASK:VIEW");
        order.verify(sources).options(1L, 2L, 3L);
    }
}
