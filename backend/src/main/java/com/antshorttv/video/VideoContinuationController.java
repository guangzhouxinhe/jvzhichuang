package com.antshorttv.video;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.TenantRequestSupport;
import com.antshorttv.rbac.ProjectPermissionGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;

@RestController
@RequestMapping("/api/projects/{projectId}/storyboards/{storyboardId}/video-continuation")
public class VideoContinuationController {
    private final VideoContinuationSourceService sources;
    private final ProjectPermissionGuard permissions;
    private final VideoContinuationSettingsService settings;

    VideoContinuationController(VideoContinuationSourceService sources, ProjectPermissionGuard permissions,
        VideoContinuationSettingsService settings) {
        this.sources = sources;
        this.permissions = permissions;
        this.settings = settings;
    }

    @GetMapping
    public ApiResponse<Configuration> get(@PathVariable Long projectId,
        @PathVariable Long storyboardId, HttpServletRequest request) {
        var saved = settings.get(TenantRequestSupport.tenantId(request), projectId, storyboardId);
        return ApiResponse.success(new Configuration(saved.enabled(), saved.sourceResultId(), saved.keepAudio(), settings.available()));
    }

    public record Configuration(boolean enabled, Long sourceResultId, boolean keepAudio, boolean available) {}

    @PutMapping
    public ApiResponse<VideoContinuationSettingsService.Settings> save(@PathVariable Long projectId,
        @PathVariable Long storyboardId, @Valid @RequestBody VideoContinuationSettingsService.Settings body,
        HttpServletRequest request) {
        return ApiResponse.success(settings.save(TenantRequestSupport.tenantId(request), projectId, storyboardId, body));
    }

    @GetMapping("/sources")
    public ApiResponse<List<SourceOption>> options(@PathVariable Long projectId,
        @PathVariable Long storyboardId, HttpServletRequest request) {
        Long tenantId = TenantRequestSupport.tenantId(request);
        permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        return ApiResponse.success(sources.options(tenantId, projectId, storyboardId).stream()
            .map(source -> new SourceOption(source.resultId(), source.storyboardId(), source.shotNo(),
                source.durationSeconds(), source.selected())).toList());
    }

    public record SourceOption(Long resultId, Long storyboardId, int shotNo,
        BigDecimal durationSeconds, boolean selected) {}

    @GetMapping("/sources/{resultId}/preview")
    public org.springframework.http.ResponseEntity<ApiResponse<SourcePreview>> preview(@PathVariable Long projectId,
        @PathVariable Long storyboardId, @PathVariable Long resultId, HttpServletRequest request) {
        Long tenantId = TenantRequestSupport.tenantId(request);
        permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        var source = sources.require(tenantId, projectId, storyboardId, resultId);
        return org.springframework.http.ResponseEntity.ok().header("Cache-Control", "private, no-store")
            .body(ApiResponse.success(new SourcePreview("/" + source.storageKey())));
    }

    public record SourcePreview(String url) {}
}
