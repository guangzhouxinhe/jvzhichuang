package com.antshorttv.video;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.TenantRequestSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/video-continuation/runs")
public class VideoContinuationRunController {
    private final VideoContinuationRunService service;

    VideoContinuationRunController(VideoContinuationRunService service) {
        this.service = service;
    }

    public record Start(int episodeNo, BigDecimal budget,
        List<VideoContinuationSequenceService.Choice> choices, List<CreateAiVideoTaskRequest> requests) {}
    public record Control(@NotNull VideoContinuationRunService.Action action) {}
    public record Conflict(Long confirmedSelection, @NotNull Boolean acceptCandidate) {}
    public record Availability(boolean available, boolean canStart) {}
    public record Retry(@NotNull Long confirmedTaskId) {}

    @PostMapping("/{runId}/steps/{storyboardId}/retry-preparation")
    public ApiResponse<VideoContinuationRunService.Status> retryPreparation(@PathVariable Long projectId,
        @PathVariable long runId, @PathVariable long storyboardId, HttpServletRequest request) {
        return ApiResponse.success(service.retryPreparation(TenantRequestSupport.tenantId(request), projectId,
            runId, storyboardId));
    }

    @PostMapping("/{runId}/steps/{storyboardId}/retry")
    public ApiResponse<VideoContinuationRunService.Status> retry(@PathVariable Long projectId,
        @PathVariable long runId, @PathVariable long storyboardId, @Valid @RequestBody Retry body,
        HttpServletRequest request) {
        return ApiResponse.success(service.retry(TenantRequestSupport.tenantId(request), projectId,
            runId, storyboardId, body.confirmedTaskId()));
    }
    public record ResultPreview(String url) {}

    @GetMapping("/{runId}/conflicts/{storyboardId}/results/{resultId}/preview")
    public org.springframework.http.ResponseEntity<ApiResponse<ResultPreview>> conflictPreview(
        @PathVariable Long projectId, @PathVariable long runId, @PathVariable long storyboardId,
        @PathVariable Long resultId, HttpServletRequest request) {
        String url = service.conflictPreview(TenantRequestSupport.tenantId(request), projectId,
            runId, storyboardId, resultId);
        return org.springframework.http.ResponseEntity.ok().header("Cache-Control", "private, no-store")
            .body(ApiResponse.success(new ResultPreview(url)));
    }

    @GetMapping("/availability")
    public ApiResponse<Availability> availability(@PathVariable Long projectId, HttpServletRequest request) {
        Long tenantId = TenantRequestSupport.tenantId(request);
        return ApiResponse.success(new Availability(service.available(tenantId, projectId), service.canStart(tenantId, projectId)));
    }

    @PostMapping("/preview")
    public ApiResponse<VideoContinuationRunService.Preview> preview(@PathVariable Long projectId,
        @RequestBody Start body, HttpServletRequest request) {
        return ApiResponse.success(service.preview(TenantRequestSupport.tenantId(request), projectId,
            body.episodeNo(), body.choices(), body.requests()));
    }

    @GetMapping("/latest")
    public ApiResponse<VideoContinuationRunService.Status> latest(@PathVariable Long projectId,
        @RequestParam int episodeNo, HttpServletRequest request) {
        return ApiResponse.success(service.latest(TenantRequestSupport.tenantId(request), projectId, episodeNo));
    }

    @PostMapping("/{runId}/conflicts/{storyboardId}")
    public ApiResponse<VideoContinuationRunService.Status> resolveConflict(@PathVariable Long projectId,
        @PathVariable long runId, @PathVariable long storyboardId, @Valid @RequestBody Conflict body,
        HttpServletRequest request) {
        return ApiResponse.success(service.resolveConflict(TenantRequestSupport.tenantId(request), projectId,
            runId, storyboardId, body.confirmedSelection(), body.acceptCandidate()));
    }

    @PostMapping
    public ApiResponse<VideoContinuationRunService.Status> start(@PathVariable Long projectId,
        @RequestBody Start body, HttpServletRequest request) {
        Long tenant = TenantRequestSupport.tenantId(request);
        long id = service.start(tenant, projectId, body.episodeNo(), body.budget(), body.choices(), body.requests());
        return ApiResponse.success(service.status(tenant, projectId, id));
    }

    @GetMapping("/{runId}")
    public ApiResponse<VideoContinuationRunService.Status> status(@PathVariable Long projectId,
        @PathVariable long runId, HttpServletRequest request) {
        return ApiResponse.success(service.status(TenantRequestSupport.tenantId(request), projectId, runId));
    }

    @PostMapping("/{runId}/control")
    public ApiResponse<VideoContinuationRunService.Status> control(@PathVariable Long projectId,
        @PathVariable long runId, @Valid @RequestBody Control body, HttpServletRequest request) {
        return ApiResponse.success(service.control(TenantRequestSupport.tenantId(request), projectId, runId, body.action()));
    }
}
