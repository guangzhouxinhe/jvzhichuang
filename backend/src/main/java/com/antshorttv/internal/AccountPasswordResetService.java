package com.antshorttv.internal;

import com.antshorttv.auth.RegisterRequest;
import com.antshorttv.authsession.AuthSessionService;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.operationlog.OperationResult;
import com.antshorttv.platform.PlatformPermissionGuard;
import com.antshorttv.security.CurrentPrincipal;
import com.antshorttv.user.UserMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountPasswordResetService {
    private final PlatformPermissionGuard guard;
    private final CurrentPrincipal principal;
    private final UserMapper users;
    private final PasswordEncoder encoder;
    private final Validator validator;
    private final AuthSessionService sessions;
    private final OperationLogService logs;

    public AccountPasswordResetService(PlatformPermissionGuard guard, CurrentPrincipal principal,
        UserMapper users, PasswordEncoder encoder, Validator validator, AuthSessionService sessions,
        OperationLogService logs) {
        this.guard = guard;
        this.principal = principal;
        this.users = users;
        this.encoder = encoder;
        this.validator = validator;
        this.sessions = sessions;
        this.logs = logs;
    }

    @Transactional
    public void reset(Long userId, String password, HttpServletRequest request) {
        guard.requireAdministrator();
        if (!validator.validateValue(RegisterRequest.class, "password", password).isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "密码需为 8–64 字符且不能为空白。");
        }
        var user = users.selectById(userId);
        if (user == null || user.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "账号不存在。");
        }
        // Never echo credentials or sign in as the target; password, revocation and audit are atomic.
        user.setPasswordHash(encoder.encode(password));
        users.updateById(user);
        sessions.invalidateAll(userId, "ADMIN_PASSWORD_RESET");
        logs.record(principal.require().userId(), null, "ADMIN_PASSWORD_RESET", userId,
            OperationResult.SUCCESS, request);
    }
}
