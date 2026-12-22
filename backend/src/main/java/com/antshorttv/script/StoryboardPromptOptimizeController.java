package com.antshorttv.script;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.TenantRequestSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{projectId}/storyboards/{storyboardId}/prompt-optimization")
public class StoryboardPromptOptimizeController {
    private final StoryboardPromptOptimizeService service;
    public StoryboardPromptOptimizeController(StoryboardPromptOptimizeService service) { this.service = service; }

    public record Input(@NotNull @Positive Long modelId, @Positive Long videoModelId,
        @NotNull com.fasterxml.jackson.databind.JsonNode document,@NotBlank @Size(max=2000) String instruction,
        @Positive Long parentId, PromptRevision.Range selection) {}

    @GetMapping("/history")
    public ApiResponse<?> history(@PathVariable Long projectId,@PathVariable Long storyboardId,HttpServletRequest request) {
        return ApiResponse.success(service.history(TenantRequestSupport.tenantId(request),projectId,storyboardId));
    }

    @PostMapping("/history")
    public ApiResponse<?> record(@PathVariable Long projectId,@PathVariable Long storyboardId,
        @Valid @RequestBody PromptHistory.Action action,HttpServletRequest request) {
        return ApiResponse.success(service.record(TenantRequestSupport.tenantId(request),projectId,storyboardId,action));
    }

    @GetMapping("/options")
    public ApiResponse<?> options(@PathVariable Long projectId, @PathVariable Long storyboardId, HttpServletRequest request) {
        return ApiResponse.success(service.options(TenantRequestSupport.tenantId(request), projectId, storyboardId));
    }

    @PostMapping
    @ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
    public ApiResponse<?> submit(@PathVariable Long projectId, @PathVariable Long storyboardId,
        @RequestHeader("Idempotency-Key") @Size(min=1,max=128) String key,
        @Valid @RequestBody Input body, HttpServletRequest request) {
        return ApiResponse.success(service.submit(TenantRequestSupport.tenantId(request), projectId, storyboardId, body, key));
    }

    @GetMapping("/{executionId}")
    public ApiResponse<?> result(@PathVariable Long projectId, @PathVariable Long storyboardId,
        @PathVariable Long executionId, HttpServletRequest request) {
        return ApiResponse.success(service.result(TenantRequestSupport.tenantId(request), projectId, storyboardId, executionId));
    }
}
