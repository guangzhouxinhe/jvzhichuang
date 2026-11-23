package com.antshorttv.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.antshorttv.user.UserEntity;
import com.antshorttv.user.UserMapper;
import jakarta.servlet.http.Cookie;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"app.internal-mode=true", "auth.platform.initial-admin-mobile="})
@AutoConfigureMockMvc
class AccountPasswordResetTest {
    private static final AtomicInteger sequence = new AtomicInteger(300);
    @Autowired MockMvc mvc;
    @Autowired UserMapper users;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;
    @org.springframework.boot.test.mock.mockito.SpyBean
    com.antshorttv.operationlog.OperationLogService logs;

    @Test
    void resetRevokesTargetSessionsAndPreservesOperatorAcrossRepeatedRequests() throws Exception {
        var admin = account(true);
        var target = account(false);
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/api/platform/accounts/" + target.user().getId() + "/password-reset")
                .cookie(admin.session(), admin.csrf()).header("X-XSRF-TOKEN", admin.csrf().getValue())
                .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"NewPassword123\"}"))
                .andExpect(status().isOk());
        }
        mvc.perform(get("/api/tenants/my").cookie(target.session())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/tenants/my").cookie(admin.session())).andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(credentials(target.user().getMobile(), "Password123"))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(credentials(target.user().getMobile(), "NewPassword123"))).andExpect(status().isOk());
        assertThat(encoder.matches("NewPassword123", users.selectById(target.user().getId()).getPasswordHash())).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from operation_log where operation='ADMIN_PASSWORD_RESET' and user_id=? and target_id=?",
            Long.class, admin.user().getId(), target.user().getId())).isEqualTo(2);
    }

    @Test
    void rejectsOrdinaryUsersMissingCsrfAndWeakPasswords() throws Exception {
        var ordinary = account(false);
        var admin = account(true);
        String path = "/api/platform/accounts/" + ordinary.user().getId() + "/password-reset";
        mvc.perform(post(path).cookie(ordinary.session(), ordinary.csrf()).header("X-XSRF-TOKEN", ordinary.csrf().getValue())
            .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"NewPassword123\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(post(path).cookie(admin.session()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"password\":\"NewPassword123\"}")).andExpect(status().isForbidden());
        mvc.perform(post(path).cookie(admin.session(), admin.csrf()).header("X-XSRF-TOKEN", admin.csrf().getValue())
            .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"short\"}"))
            .andExpect(status().isBadRequest());
        assertThat(encoder.matches("Password123", users.selectById(ordinary.user().getId()).getPasswordHash())).isTrue();
        mvc.perform(get("/api/tenants/my").cookie(ordinary.session())).andExpect(status().isOk());
    }

    @Test
    void auditFailureRollsBackPasswordAndSessionRevocation() throws Exception {
        var admin = account(true);
        var target = account(false);
        String previousHash = users.selectById(target.user().getId()).getPasswordHash();
        org.mockito.Mockito.doThrow(new IllegalStateException("audit unavailable")).when(logs)
            .record(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq("ADMIN_PASSWORD_RESET"), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            mvc.perform(post("/api/platform/accounts/" + target.user().getId() + "/password-reset")
                .cookie(admin.session(), admin.csrf()).header("X-XSRF-TOKEN", admin.csrf().getValue())
                .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"NewPassword123\"}")))
            .hasRootCauseMessage("audit unavailable");
        assertThat(users.selectById(target.user().getId()).getPasswordHash()).isEqualTo(previousHash);
        mvc.perform(get("/api/tenants/my").cookie(target.session())).andExpect(status().isOk());
    }

    private Account account(boolean admin) throws Exception {
        var user = new UserEntity();
        user.setMobile("13900000" + sequence.incrementAndGet());
        user.setNickname("Password reset test");
        user.setPasswordHash(encoder.encode("Password123"));
        user.setStatus("ACTIVE");
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(user.getCreatedAt());
        users.insert(user);
        if (admin) jdbc.update("insert into platform_user_role(user_id,role_id,created_at) select ?,id,now() from platform_role where code='PLATFORM_ADMIN'", user.getId());
        var login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(credentials(user.getMobile(), "Password123"))).andExpect(status().isOk()).andReturn();
        Cookie session = login.getResponse().getCookie("ANT_SHORT_SESSION");
        Cookie csrf = mvc.perform(get("/api/tenants/my").cookie(session)).andReturn().getResponse().getCookie("XSRF-TOKEN");
        return new Account(user, session, csrf);
    }

    private String credentials(String mobile, String password) {
        return "{\"mobile\":\"" + mobile + "\",\"password\":\"" + password + "\"}";
    }
    private record Account(UserEntity user, Cookie session, Cookie csrf) {}
}
