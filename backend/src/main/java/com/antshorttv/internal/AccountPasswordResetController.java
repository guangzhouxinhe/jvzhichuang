package com.antshorttv.internal;

import com.antshorttv.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AccountPasswordResetController {
    public record Request(String password) {}
    private final AccountPasswordResetService service;

    public AccountPasswordResetController(AccountPasswordResetService service) {
        this.service = service;
    }

    // Existing authenticated session and CSRF filters apply; service checks administrator authority.
    @PostMapping("/api/platform/accounts/{userId}/password-reset")
    public ApiResponse<Void> reset(@PathVariable Long userId, @RequestBody Request request,
        HttpServletRequest servletRequest) {
        service.reset(userId, request.password(), servletRequest);
        return ApiResponse.ok();
    }
}
