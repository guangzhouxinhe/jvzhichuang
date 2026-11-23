package com.antshorttv.internal;

import com.antshorttv.common.ApiResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RegistrationCapabilitiesController {
    private final boolean internalMode;

    public RegistrationCapabilitiesController(@Value("${app.internal-mode:false}") boolean internalMode) {
        this.internalMode = internalMode;
    }

    @GetMapping("/api/public/capabilities")
    public ApiResponse<Capabilities> capabilities() {
        // Public login screens need only availability, never deployment credentials.
        return ApiResponse.success(new Capabilities(!internalMode, !internalMode, !internalMode));
    }

    public record Capabilities(boolean registrationEnabled, boolean onlinePaymentsEnabled, boolean wechatEnabled) {}
}
