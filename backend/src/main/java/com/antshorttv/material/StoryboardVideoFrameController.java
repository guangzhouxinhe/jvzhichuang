package com.antshorttv.material;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.TenantRequestSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{projectId}/storyboard-video-frames")
public class StoryboardVideoFrameController {
    private final ProjectAssetLibraryService service;

    public StoryboardVideoFrameController(ProjectAssetLibraryService service) { this.service = service; }

    @GetMapping
    public ApiResponse<ProjectAssetLibraryService.LibraryResponse> list(
        @PathVariable Long projectId, @RequestParam(required=false) Integer episodeNo,
        @RequestParam(required=false) Integer shotNo, @RequestParam(required=false) Long sourceVideoResultId,
        @RequestParam(required=false) String keyword, @RequestParam(required=false) Integer current,
        @RequestParam(required=false) Integer pageSize, HttpServletRequest request
    ) {
        return ApiResponse.success(service.list(TenantRequestSupport.tenantId(request), projectId,
            "IMAGE", "VIDEO_FRAME", episodeNo, keyword, current, pageSize, shotNo, sourceVideoResultId));
    }
}
