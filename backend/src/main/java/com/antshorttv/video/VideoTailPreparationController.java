package com.antshorttv.video;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.common.TenantRequestSupport;
import com.antshorttv.rbac.ProjectPermissionGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name = "ai.video-continuation.enabled", havingValue = "true")
@RequestMapping("/api/projects/{projectId}/storyboards/{storyboardId}/video-continuation/preparations")
public class VideoTailPreparationController {
    private final VideoTailPreparationRepository repository;
    private final VideoContinuationSourceService sources;
    private final ProjectPermissionGuard permissions;

    VideoTailPreparationController(VideoTailPreparationRepository repository, VideoContinuationSourceService sources,
        ProjectPermissionGuard permissions) {
        this.repository = repository;
        this.sources = sources;
        this.permissions = permissions;
    }

    @GetMapping
    public ApiResponse<VideoTailPreparationRepository.Status> find(@PathVariable Long projectId,
        @PathVariable Long storyboardId, @RequestParam Long sourceResultId, @RequestParam boolean keepAudio,
        HttpServletRequest request) {
        Long tenantId = TenantRequestSupport.tenantId(request);
        permissions.require(tenantId, projectId, "STORYBOARD:VIEW");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        sources.require(tenantId, projectId, storyboardId, sourceResultId);
        return ApiResponse.success(repository.find(tenantId, projectId, storyboardId, sourceResultId, keepAudio));
    }

    @PostMapping
    public ApiResponse<VideoTailPreparationRepository.Status> prepare(@PathVariable Long projectId,
        @PathVariable Long storyboardId, @Valid @RequestBody PrepareRequest body, HttpServletRequest request) {
        Long tenantId = TenantRequestSupport.tenantId(request);
        var context = permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        sources.require(tenantId, projectId, storyboardId, body.sourceResultId());
        long id = repository.enqueue(tenantId, projectId, storyboardId, body.sourceResultId(), body.keepAudio(),
            context.userId(), LocalDateTime.now(ZoneOffset.UTC));
        return ApiResponse.success(repository.status(tenantId, projectId, storyboardId, id));
    }

    @GetMapping("/{preparationId}")
    public ApiResponse<VideoTailPreparationRepository.Status> status(@PathVariable Long projectId,
        @PathVariable Long storyboardId, @PathVariable Long preparationId, HttpServletRequest request) {
        Long tenantId = TenantRequestSupport.tenantId(request);
        permissions.require(tenantId, projectId, "STORYBOARD:VIEW");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        var status = repository.status(tenantId, projectId, storyboardId, preparationId);
        if (status == null) throw new BusinessException(ErrorCode.NOT_FOUND, "Preparation is unavailable.");
        sources.require(tenantId, projectId, storyboardId, status.sourceResultId());
        return ApiResponse.success(status);
    }

    @PostMapping("/{preparationId}/retry")
    public ApiResponse<VideoTailPreparationRepository.Status> retry(@PathVariable Long projectId,
        @PathVariable Long storyboardId, @PathVariable Long preparationId, HttpServletRequest request) {
        Long tenantId = TenantRequestSupport.tenantId(request);
        permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        var status = repository.status(tenantId, projectId, storyboardId, preparationId);
        if (status == null) throw new BusinessException(ErrorCode.NOT_FOUND, "Preparation is unavailable.");
        sources.require(tenantId, projectId, storyboardId, status.sourceResultId());
        repository.retry(tenantId, projectId, storyboardId, preparationId, LocalDateTime.now(ZoneOffset.UTC));
        return ApiResponse.success(repository.status(tenantId, projectId, storyboardId, preparationId));
    }

    public record PrepareRequest(@NotNull @Positive Long sourceResultId, @NotNull Boolean keepAudio) {}
}
