package com.antshorttv.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.platform.PlatformAdminBootstrap;
import com.antshorttv.platform.PlatformBootstrapProperties;
import com.antshorttv.platform.PlatformRoleMapper;
import com.antshorttv.platform.PlatformUserRoleMapper;
import com.antshorttv.user.UserEntity;
import com.antshorttv.user.UserMapper;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {"app.internal-mode=true", "auth.platform.initial-admin-mobile=",
    "PLATFORM_INITIAL_ADMIN_PASSWORD=initial-password-123"})
class InitialAdministratorBootstrapTest {
    @Autowired InitialAdministratorBootstrap bootstrap;
    @Autowired PlatformAdminBootstrap legacy;
    @Autowired PlatformBootstrapProperties properties;
    @Autowired UserMapper users;
    @Autowired PlatformRoleMapper roles;
    @Autowired PlatformUserRoleMapper assignments;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager transactionManager;
    @MockBean OperationLogService logs;

    @BeforeEach
    void prepare() {
        // Isolate committed startup transactions so rollback assertions exercise the real proxy.
        reset(logs);
        assignments.delete(null);
        users.delete(null);
        properties.setInitialAdminMobile("13800000111");
    }

    @Test
    void createsAccountAndRoleOnceWithoutChangingPasswordOnRestart() {
        bootstrap.run(null);
        var user = users.selectByMobile("13800000111");
        assertThat(encoder.matches("initial-password-123", user.getPasswordHash())).isTrue();
        bootstrap.run(null);
        assertThat(users.selectCount(null)).isEqualTo(1);
        assertThat(assignments.countByUserId(user.getId())).isEqualTo(1);
        assertThat(users.selectById(user.getId()).getPasswordHash()).isEqualTo(user.getPasswordHash());
    }

    @Test
    void grantsExistingUserWithoutReplacingPassword() {
        var user = existingUser();
        bootstrap.run(null);
        assertThat(users.selectById(user.getId()).getPasswordHash()).isEqualTo("unchanged-hash");
        assertThat(assignments.countByUserId(user.getId())).isEqualTo(1);
    }

    @Test
    void existingAdministratorBlocksAnotherConfiguredMobileAndLegacyGrant() {
        bootstrap.run(null);
        properties.setInitialAdminMobile("13800000222");
        bootstrap.run(null);
        assertThat(users.selectByMobile("13800000222")).isNull();
        var other = existingUser();
        legacy.assignConfiguredAdministrator();
        legacy.assignIfConfigured(other);
        assertThat(assignments.countByUserId(other.getId())).isZero();
    }

    @Test
    void legacyGrantCannotInitializeInternalAdministrator() {
        var user = existingUser();
        legacy.assignConfiguredAdministrator();
        legacy.assignIfConfigured(user);
        assertThat(assignments.countByUserId(user.getId())).isZero();
    }

    @Test
    void auditFailureRollsBackAccountAndRole() {
        doThrow(new IllegalStateException("audit unavailable")).when(logs)
            .record(any(), any(), any(), any(), any(), any());
        assertThatThrownBy(() -> bootstrap.run(null)).hasMessage("audit unavailable");
        assertThat(users.selectCount(null)).isZero();
        assertThat(assignments.selectCount(null)).isZero();
    }

    @Test
    void invalidMobileAndInactiveAccountAreRejected() {
        properties.setInitialAdminMobile("invalid");
        assertThatThrownBy(() -> bootstrap.run(null)).hasMessageContaining("mobile is invalid");
        properties.setInitialAdminMobile("13800000111");
        var user = existingUser();
        user.setStatus("DISABLED");
        users.updateById(user);
        assertThatThrownBy(() -> bootstrap.run(null)).hasMessageContaining("must be active");
        assertThat(assignments.selectCount(null)).isZero();
    }

    @Test
    void missingPasswordRejectsNewAccountButAllowsExistingAccount() {
        var withoutPassword = new InitialAdministratorBootstrap(properties, users, roles, assignments,
            encoder, jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator(), logs, "");
        var transaction = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> withoutPassword.run(null)))
            .hasMessageContaining("password must contain");
        assertThat(users.selectCount(null)).isZero();
        var user = existingUser();
        transaction.executeWithoutResult(status -> withoutPassword.run(null));
        assertThat(assignments.countByUserId(user.getId())).isEqualTo(1);
    }

    private UserEntity existingUser() {
        var user = new UserEntity();
        user.setMobile(properties.getInitialAdminMobile());
        user.setNickname("Existing account");
        user.setPasswordHash("unchanged-hash");
        user.setStatus("ACTIVE");
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(user.getCreatedAt());
        users.insert(user);
        return user;
    }
}
