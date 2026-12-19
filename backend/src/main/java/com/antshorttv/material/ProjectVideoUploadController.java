package com.antshorttv.material;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.TenantRequestSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{projectId}/video-materials")
public class ProjectVideoUploadController {
    private final ProjectVideoUploadService service;

    public ProjectVideoUploadController(ProjectVideoUploadService service) {
        this.service = service;
    }

    @PostMapping
    public ApiResponse<ProjectVideoUploadService.Video> upload(@PathVariable Long projectId,
        @Valid @RequestBody Upload body, HttpServletRequest request) {
        return ApiResponse.success(service.upload(TenantRequestSupport.tenantId(request), projectId,
            body.sessionToken(), body.name().strip()));
    }

    public record Upload(@NotBlank @Size(max=64) String sessionToken, @NotBlank @Size(max=200) String name) {}
}
