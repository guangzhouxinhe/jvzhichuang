package com.antshorttv.internal;

import com.antshorttv.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/platform/accounts")
public class AccountProvisioningController {
    private final AccountProvisioningService service;

    public AccountProvisioningController(AccountProvisioningService service) {
        this.service = service;
    }

    // Existing session/CSRF filters protect this route; service enforces platform administrator access.
    @PostMapping
    public ApiResponse<AccountProvisioningService.Result> create(
        @Valid @RequestBody AccountProvisioningService.Request request, HttpServletRequest servletRequest) {
        return ApiResponse.success(service.create(request, servletRequest));
    }

    @GetMapping
    public ApiResponse<AccountProvisioningService.Account> find(@RequestParam String mobile) {
        return ApiResponse.success(service.findByMobile(mobile));
    }
}
