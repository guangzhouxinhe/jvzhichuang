package com.antshorttv.video;

import com.antshorttv.common.*;
import com.antshorttv.rbac.RequireProjectPermission;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{projectId}")
class VideoEnhanceController {
    private final VideoEnhanceTaskService service;
    VideoEnhanceController(VideoEnhanceTaskService service) { this.service=service; }

    @GetMapping("/ai-video-results/{resultId}/enhancement-preview")
    @RequireProjectPermission({"AI_VIDEO_TASK:VIEW","AI_VIDEO_TASK:CREATE","AI_SERVICE:USE"})
    public ApiResponse<VideoEnhanceTaskService.Preview> preview(@PathVariable long projectId,@PathVariable long resultId,
        HttpServletRequest request) {
        return ApiResponse.success(service.preview(TenantRequestSupport.tenantId(request),projectId,resultId));
    }

    @PostMapping("/ai-video-results/{resultId}/enhancement")
    @RequireProjectPermission({"AI_VIDEO_TASK:VIEW","AI_VIDEO_TASK:CREATE","AI_SERVICE:USE"})
    public ApiResponse<VideoEnhanceTaskService.Response> create(@PathVariable long projectId,@PathVariable long resultId,
        HttpServletRequest request) {
        return ApiResponse.success(service.create(TenantRequestSupport.tenantId(request),projectId,resultId,
            request.getHeader("Idempotency-Key")));
    }

    @GetMapping("/video-enhance-tasks")
    @RequireProjectPermission("AI_VIDEO_TASK:VIEW")
    public ApiResponse<List<VideoEnhanceTaskService.Response>> list(@PathVariable long projectId,
        @RequestParam List<Long> storyboardIds,HttpServletRequest request) {
        return ApiResponse.success(service.list(TenantRequestSupport.tenantId(request),projectId,storyboardIds));
    }

    @PostMapping("/video-enhance-tasks/{id}/retry")
    @RequireProjectPermission({"AI_VIDEO_TASK:VIEW","AI_VIDEO_TASK:CREATE","AI_SERVICE:USE"})
    public ApiResponse<VideoEnhanceTaskService.Response> retry(@PathVariable long projectId,@PathVariable long id,
        HttpServletRequest request) {
        return ApiResponse.success(service.retry(TenantRequestSupport.tenantId(request),projectId,id,
            request.getHeader("Idempotency-Key")));
    }
}
