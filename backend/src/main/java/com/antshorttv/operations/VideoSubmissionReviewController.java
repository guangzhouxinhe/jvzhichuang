package com.antshorttv.operations;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.ai.VideoQueryRecoveryService;
import com.antshorttv.platform.PlatformPermissionGuard;
import com.antshorttv.security.CurrentPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/platform/operations/executions")
public class VideoSubmissionReviewController {
    static final String REVIEW_PERMISSION="PLATFORM_OPERATIONS_VIDEO_SUBMISSION_REVIEW";
    private final CurrentPrincipal principal;
    private final PlatformPermissionGuard permissions;
    private final VideoSubmissionReviewService reviews;
    private final VideoQueryRecoveryService queryRecovery;

    public VideoSubmissionReviewController(CurrentPrincipal principal, PlatformPermissionGuard permissions,
        VideoSubmissionReviewService reviews, VideoQueryRecoveryService queryRecovery) {
        this.principal=principal;
        this.permissions=permissions;
        this.reviews=reviews;
        this.queryRecovery=queryRecovery;
    }

    public record Confirmation(@NotNull @Positive Integer executionVersion, @NotNull @Positive Long submitAttemptId,
        @NotNull @Pattern(regexp="[A-Za-z0-9][A-Za-z0-9_-]{2,63}") String providerTicket) {}

    @PostMapping("/{executionId}/confirm-video-not-accepted")
    public ApiResponse<Void> confirm(@PathVariable long executionId,@Valid @RequestBody Confirmation confirmation,
        HttpServletRequest request) {
        var operator=principal.require();
        if(operator.impersonation()!=null)throw new BusinessException(ErrorCode.FORBIDDEN,"代登录会话不能核实视频提交。");
        permissions.require("PLATFORM_OPERATIONS_VIEW");
        permissions.require(REVIEW_PERMISSION);
        reviews.confirm(executionId,confirmation,operator.userId(),request);
        return ApiResponse.success(null);
    }

    public record TerminalCheck(@NotNull @Positive Integer executionVersion) {}

    @PostMapping("/{executionId}/check-canceled-video-terminal")
    public ApiResponse<String> checkCanceledTerminal(@PathVariable long executionId,@Valid @RequestBody TerminalCheck check,
        HttpServletRequest request) {
        var operator=principal.require();
        if(operator.impersonation()!=null)throw new BusinessException(ErrorCode.FORBIDDEN,"代登录会话不能核实视频提交。");
        permissions.require("PLATFORM_OPERATIONS_VIEW");
        permissions.require(REVIEW_PERMISSION);
        return ApiResponse.success(queryRecovery.checkCanceledTerminal(executionId,check.executionVersion(),operator.userId(),request));
    }
}
