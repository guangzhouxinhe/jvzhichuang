package com.antshorttv.internal;

import com.antshorttv.auth.RegisterRequest;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.operationlog.OperationResult;
import com.antshorttv.platform.PlatformPermissionGuard;
import com.antshorttv.security.CurrentPrincipal;
import com.antshorttv.tenant.CreateTenantRequest;
import com.antshorttv.tenant.TenantService;
import com.antshorttv.tenant.TenantSummaryResponse;
import com.antshorttv.user.UserEntity;
import com.antshorttv.user.UserMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import java.time.LocalDateTime;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountProvisioningService {
    public record Request(String mobile, String nickname, String password, @Valid CreateTenantRequest tenant) {}
    public record Account(Long id, String mobile, String nickname, String status) {
        static Account from(UserEntity user) {
            return new Account(user.getId(), user.getMobile(), user.getNickname(), user.getStatus());
        }
    }
    public record Result(Account account, TenantSummaryResponse tenant) {}

    private final PlatformPermissionGuard guard;
    private final CurrentPrincipal principal;
    private final UserMapper users;
    private final PasswordEncoder encoder;
    private final Validator validator;
    private final TenantService tenants;
    private final OperationLogService logs;

    public AccountProvisioningService(PlatformPermissionGuard guard, CurrentPrincipal principal,
        UserMapper users, PasswordEncoder encoder, Validator validator, TenantService tenants,
        OperationLogService logs) {
        this.guard = guard;
        this.principal = principal;
        this.users = users;
        this.encoder = encoder;
        this.validator = validator;
        this.tenants = tenants;
        this.logs = logs;
    }

    @Transactional
    public Result create(Request request, HttpServletRequest servletRequest) {
        guard.requireAdministrator();
        // Share registration constraints without invoking SMS or replacing the operator's session.
        validate("mobile", request.mobile());
        validate("nickname", request.nickname());
        validate("password", request.password());
        if (request.tenant() != null && !validator.validate(request.tenant()).isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请检查团队名称、类型和描述。");
        }
        if (users.selectByMobile(request.mobile()) != null) throw duplicateMobile();
        var user = new UserEntity();
        user.setMobile(request.mobile());
        user.setNickname(request.nickname().trim());
        user.setPasswordHash(encoder.encode(request.password()));
        user.setStatus("ACTIVE");
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(user.getCreatedAt());
        try {
            users.insert(user);
        } catch (DuplicateKeyException exception) {
            // The database unique key also handles concurrent requests for the same phone number.
            throw duplicateMobile();
        }
        // Account-only is the default; the optional team belongs to the new user in this transaction.
        TenantSummaryResponse tenant = request.tenant() == null ? null
            : tenants.createForProvisionedOwner(request.tenant(), user.getId(), servletRequest);
        logs.record(principal.require().userId(), null, "PROVISION_ACCOUNT", user.getId(),
            OperationResult.SUCCESS, servletRequest);
        return new Result(Account.from(user), tenant);
    }

    public Account findByMobile(String mobile) {
        // Exact lookup also reaches accounts without a team; never return password hashes.
        guard.requireAdministrator();
        validate("mobile", mobile);
        var user = users.selectByMobile(mobile);
        if (user == null) throw new BusinessException(ErrorCode.NOT_FOUND, "该手机号尚未开户。");
        return Account.from(user);
    }

    private void validate(String field, String value) {
        if (!validator.validateValue(RegisterRequest.class, field, value).isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "账号信息不符合要求：" + field);
        }
    }

    private BusinessException duplicateMobile() {
        return new BusinessException(ErrorCode.DUPLICATE_MOBILE, "该手机号已注册。");
    }
}
