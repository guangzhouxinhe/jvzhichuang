package com.antshorttv.video;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.common.TenantRequestSupport;
import com.antshorttv.rbac.ProjectPermissionGuard;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/storyboards/{storyboardId}/video-continuation/clips")
public class VideoTailClipController {
    private final VideoTailClipRepository repository;
    private final VideoContinuationSourceService sources;
    private final ProjectPermissionGuard permissions;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private ContinuationTailAssets tailAssets;

    VideoTailClipController(VideoTailClipRepository repository, VideoContinuationSourceService sources,
        ProjectPermissionGuard permissions) {
        this.repository = repository;
        this.sources = sources;
        this.permissions = permissions;
    }

    @GetMapping("/{clipId}")
    public ApiResponse<VideoTailClipRepository.Status> status(@PathVariable Long projectId,
        @PathVariable Long storyboardId, @PathVariable Long clipId, HttpServletRequest request) {
        Long tenantId = TenantRequestSupport.tenantId(request);
        permissions.require(tenantId, projectId, "STORYBOARD:VIEW");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        var clip=require(tenantId, projectId, storyboardId, clipId);
        return ApiResponse.success(tailAssets==null?clip:tailAssets.display(tenantId,projectId,storyboardId,clip));
    }

    @GetMapping("/{clipId}/preview")
    public org.springframework.http.ResponseEntity<ApiResponse<Preview>> preview(@PathVariable Long projectId,
        @PathVariable Long storyboardId, @PathVariable Long clipId, HttpServletRequest request) {
        Long tenantId = TenantRequestSupport.tenantId(request);
        permissions.require(tenantId, projectId, "STORYBOARD:VIEW");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        require(tenantId, projectId, storyboardId, clipId);
        String path = repository.preview(tenantId, projectId, clipId);
        if (path == null) throw new BusinessException(ErrorCode.NOT_FOUND, "Tail clip is not ready.");
        return org.springframework.http.ResponseEntity.ok()
            .header("Cache-Control", "private, no-store")
            .body(ApiResponse.success(new Preview(path)));
    }

    public record Preview(String url) {}

    @PostMapping("/{clipId}/retry")
    public ApiResponse<VideoTailClipRepository.Status> retry(@PathVariable Long projectId,
        @PathVariable Long storyboardId, @PathVariable Long clipId, HttpServletRequest request) {
        Long tenantId = TenantRequestSupport.tenantId(request);
        permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        require(tenantId, projectId, storyboardId, clipId);
        repository.retry(tenantId, projectId, clipId, LocalDateTime.now(ZoneOffset.UTC));
        return ApiResponse.success(repository.status(tenantId, projectId, clipId));
    }

    private VideoTailClipRepository.Status require(Long tenantId, Long projectId, Long storyboardId, Long clipId) {
        var status = repository.status(tenantId, projectId, clipId);
        if (status == null) throw new BusinessException(ErrorCode.NOT_FOUND, "Tail clip is unavailable.");
        sources.require(tenantId, projectId, storyboardId, status.sourceResultId());
        return status;
    }
}
