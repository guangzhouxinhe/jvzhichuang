package com.antshorttv.script;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.TenantRequestSupport;
import com.antshorttv.rbac.RequireProjectPermission;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;

@RestController
public class AssetPromptPolishController {
    private final AssetPromptPolishService service;
    public AssetPromptPolishController(AssetPromptPolishService service) { this.service = service; }

    public record PolishRequest(@NotBlank @Size(max = 20000) String prompt,
        @NotBlank @Size(max = 2000) String instruction) {}
    public record PolishResponse(String prompt) {}

    @PostMapping("/api/projects/{projectId}/visual-prompts/polish")
    @RequireProjectPermission("ELEMENT:EDIT")
    public ApiResponse<PolishResponse> polish(@PathVariable Long projectId,
        @Valid @RequestBody PolishRequest body, HttpServletRequest request) {
        return ApiResponse.success(new PolishResponse(service.polish(
            TenantRequestSupport.tenantId(request), projectId, body.prompt(), body.instruction())));
    }
}
