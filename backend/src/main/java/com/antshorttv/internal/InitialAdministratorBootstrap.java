package com.antshorttv.internal;

import com.antshorttv.auth.RegisterRequest;
import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.operationlog.OperationResult;
import com.antshorttv.platform.PlatformBootstrapProperties;
import com.antshorttv.platform.PlatformRoleMapper;
import com.antshorttv.platform.PlatformUserRoleEntity;
import com.antshorttv.platform.PlatformUserRoleMapper;
import com.antshorttv.user.UserEntity;
import com.antshorttv.user.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.validation.Validator;
import java.time.LocalDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "app.internal-mode", havingValue = "true")
public class InitialAdministratorBootstrap implements ApplicationRunner {
    private final PlatformBootstrapProperties properties;
    private final UserMapper users;
    private final PlatformRoleMapper roles;
    private final PlatformUserRoleMapper assignments;
    private final PasswordEncoder encoder;
    private final Validator validator;
    private final OperationLogService logs;
    private final String initialPassword;

    public InitialAdministratorBootstrap(PlatformBootstrapProperties properties, UserMapper users,
        PlatformRoleMapper roles, PlatformUserRoleMapper assignments, PasswordEncoder encoder,
        Validator validator, OperationLogService logs,
        @Value("${PLATFORM_INITIAL_ADMIN_PASSWORD:}") String initialPassword) {
        this.properties = properties;
        this.users = users;
        this.roles = roles;
        this.assignments = assignments;
        this.encoder = encoder;
        this.validator = validator;
        this.logs = logs;
        this.initialPassword = initialPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // Run initialization on one instance only; existing assignments prevent later bootstrap grants.
        var role = roles.selectActiveByCode("PLATFORM_ADMIN");
        if (role == null) throw new IllegalStateException("Active PLATFORM_ADMIN role is required");
        if (assignments.selectCount(new LambdaQueryWrapper<PlatformUserRoleEntity>()
            .eq(PlatformUserRoleEntity::getRoleId, role.getId())) > 0) return;

        String mobile = properties.getInitialAdminMobile();
        if (mobile == null || mobile.isBlank()) return;
        mobile = mobile.trim();
        if (!validator.validateValue(RegisterRequest.class, "mobile", mobile).isEmpty()) {
            throw new IllegalStateException("Initial administrator mobile is invalid");
        }
        UserEntity user = users.selectByMobile(mobile);
        if (user == null) {
            // Reuse registration constraints without invoking SMS verification or issuing a session.
            if (!validator.validateValue(RegisterRequest.class, "password", initialPassword).isEmpty()) {
                throw new IllegalStateException("Initial administrator password must contain 8 to 64 characters");
            }
            user = new UserEntity();
            user.setMobile(mobile);
            user.setNickname("平台管理员");
            user.setPasswordHash(encoder.encode(initialPassword));
            user.setStatus("ACTIVE");
            user.setCreatedAt(LocalDateTime.now());
            user.setUpdatedAt(user.getCreatedAt());
            users.insert(user);
        } else if (!"ACTIVE".equals(user.getStatus())) {
            throw new IllegalStateException("Initial administrator account must be active");
        }
        // Never replace an existing user's password; account, role and audit commit together.
        var assignment = new PlatformUserRoleEntity();
        assignment.setUserId(user.getId());
        assignment.setRoleId(role.getId());
        assignment.setCreatedAt(LocalDateTime.now());
        assignments.insert(assignment);
        logs.record(user.getId(), null, "INITIAL_ADMIN_BOOTSTRAP", user.getId(),
            OperationResult.SUCCESS, null);
    }
}
