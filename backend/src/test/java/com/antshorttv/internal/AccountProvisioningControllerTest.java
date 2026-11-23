package com.antshorttv.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {"app.internal-mode=true", "auth.platform.initial-admin-mobile="})
@AutoConfigureMockMvc
class AccountProvisioningControllerTest {
    private static final AtomicInteger sequence = new AtomicInteger(100);
    @Autowired MockMvc mvc;
    @Autowired UserMapper users;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;

    @Test
    void accountOnlyPreservesOperatorSessionAndSupportsLookupAndLogin() throws Exception {
        var admin = operator(true);
        String mobile = nextMobile();
        long teams = count("tenant");
        long sessions = count("auth_session");
        var result = provision(admin, mobile, "").andExpect(status().isOk())
            .andExpect(jsonPath("$.data.account.mobile").value(mobile))
            .andExpect(jsonPath("$.data.account.passwordHash").doesNotExist()).andReturn();
        assertThat(result.getResponse().getCookie("ANT_SHORT_SESSION")).isNull();
        assertThat(count("tenant")).isEqualTo(teams);
        assertThat(count("auth_session")).isEqualTo(sessions);
        mvc.perform(get("/api/platform/accounts").param("mobile", mobile).cookie(admin.session()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.mobile").value(mobile));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mobile\":\"" + mobile + "\",\"password\":\"Password123\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.nextAction").value("CREATE_OR_JOIN_TEAM"));
    }

    @Test
    void optionalTeamBelongsToNewAccountWithoutCredits() throws Exception {
        var admin = operator(true);
        String mobile = nextMobile();
        long ledger = count("point_ledger");
        provision(admin, mobile, ",\"tenant\":{\"name\":\"New studio\",\"type\":\"STUDIO\"}")
            .andExpect(status().isOk());
        var user = users.selectByMobile(mobile);
        assertThat(jdbc.queryForObject("select count(*) from tenant t join tenant_member m on t.owner_member_id=m.id where m.user_id=? and m.member_type='OWNER'",
            Long.class, user.getId())).isEqualTo(1);
        assertThat(count("point_ledger")).isEqualTo(ledger);
    }

    @Test
    void invalidTeamRollsBackInsertedAccount() throws Exception {
        var admin = operator(true);
        String mobile = nextMobile();
        long teams = count("tenant");
        provision(admin, mobile, ",\"tenant\":{\"name\":\"New studio\",\"type\":\"INVALID\"}")
            .andExpect(status().isBadRequest());
        assertThat(users.selectByMobile(mobile)).isNull();
        assertThat(count("tenant")).isEqualTo(teams);
    }

    @Test
    void duplicatesAreRejectedWithoutAdditionalAccount() throws Exception {
        var admin = operator(true);
        String mobile = nextMobile();
        provision(admin, mobile, "").andExpect(status().isOk());
        long total = count("app_user");
        provision(admin, mobile, "").andExpect(jsonPath("$.errorCode").value("DUPLICATE_MOBILE"));
        assertThat(count("app_user")).isEqualTo(total);
    }

    @Test
    void nonAdministratorAndMissingCsrfCannotProvision() throws Exception {
        var ordinary = operator(false);
        String mobile = nextMobile();
        provision(ordinary, mobile, "").andExpect(status().isForbidden());
        mvc.perform(get("/api/platform/accounts").param("mobile", mobile).cookie(ordinary.session()))
            .andExpect(status().isForbidden());
        var admin = operator(true);
        mvc.perform(post("/api/platform/accounts").cookie(admin.session())
            .contentType(MediaType.APPLICATION_JSON).content(payload(mobile, "")))
            .andExpect(status().isForbidden());
        assertThat(users.selectByMobile(mobile)).isNull();
    }

    @Test
    void historicalInvitationAcceptsProvisionedAccountWithoutSmsOrExtraTeam() throws Exception {
        var owner = operator(true);
        var team = mvc.perform(post("/api/tenants").cookie(owner.session(), owner.csrf())
            .header("X-XSRF-TOKEN", owner.csrf().getValue()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Invitation team\",\"type\":\"STUDIO\"}"))
            .andExpect(status().isOk()).andReturn();
        Number teamId = com.jayway.jsonpath.JsonPath.read(team.getResponse().getContentAsString(), "$.data.id");
        String mobile = nextMobile();
        var invitation = mvc.perform(post("/api/tenants/" + teamId + "/invitations")
            .cookie(owner.session(), owner.csrf()).header("X-XSRF-TOKEN", owner.csrf().getValue())
            .contentType(MediaType.APPLICATION_JSON).content("{\"mobile\":\"" + mobile + "\"}"))
            .andExpect(status().isOk()).andReturn();
        String token = com.jayway.jsonpath.JsonPath.read(invitation.getResponse().getContentAsString(), "$.data.token");
        long teams = count("tenant");
        long ledger = count("point_ledger");
        provision(owner, mobile, "").andExpect(status().isOk());
        // The link cannot substitute for the invited account's authenticated phone number.
        mvc.perform(post("/api/invitations/" + token + "/accept").cookie(owner.session(), owner.csrf())
            .header("X-XSRF-TOKEN", owner.csrf().getValue())).andExpect(status().isForbidden());
        var login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"mobile\":\"" + mobile + "\",\"password\":\"Password123\"}"))
            .andExpect(status().isOk()).andReturn();
        Cookie session = login.getResponse().getCookie("ANT_SHORT_SESSION");
        Cookie csrf = mvc.perform(get("/api/tenants/my").cookie(session)).andReturn()
            .getResponse().getCookie("XSRF-TOKEN");
        mvc.perform(post("/api/invitations/" + token + "/accept").cookie(session, csrf)
            .header("X-XSRF-TOKEN", csrf.getValue())).andExpect(status().isOk());
        mvc.perform(post("/api/invitations/" + token + "/accept").cookie(session, csrf)
            .header("X-XSRF-TOKEN", csrf.getValue())).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        assertThat(jdbc.queryForObject("select member_type from tenant_member where tenant_id=? and user_id=?",
            String.class, teamId.longValue(), users.selectByMobile(mobile).getId())).isEqualTo("MEMBER");
        assertThat(count("tenant")).isEqualTo(teams);
        assertThat(count("point_ledger")).isEqualTo(ledger);
    }

    @Test
    void concurrentProvisioningCreatesOneAccountAndOneOwnedTeam() throws Exception {
        var admin = operator(true);
        String mobile = nextMobile();
        long teams = count("tenant");
        long ledger = count("point_ledger");
        var ready = new java.util.concurrent.CountDownLatch(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<String> create = () -> {
                ready.countDown();
                if (!start.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
                return provision(admin, mobile, ",\"tenant\":{\"name\":\"Concurrent studio\",\"type\":\"STUDIO\"}")
                    .andReturn().getResponse().getContentAsString();
            };
            var first = executor.submit(create);
            var second = executor.submit(create);
            assertThat(ready.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var bodies = java.util.List.of(first.get(30, java.util.concurrent.TimeUnit.SECONDS),
                second.get(30, java.util.concurrent.TimeUnit.SECONDS));
            assertThat(bodies.stream().filter(body -> body.contains("DUPLICATE_MOBILE")).count()).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from app_user where mobile=?", Long.class, mobile)).isEqualTo(1);
            var target = users.selectByMobile(mobile);
            assertThat(jdbc.queryForObject("select count(*) from tenant t join tenant_member m on t.owner_member_id=m.id where m.user_id=? and m.member_type='OWNER'",
                Long.class, target.getId())).isEqualTo(1);
            assertThat(count("tenant")).isEqualTo(teams + 1);
            assertThat(count("point_ledger")).isEqualTo(ledger);
            mvc.perform(get("/api/platform/accounts").param("mobile", mobile).cookie(admin.session()))
                .andExpect(status().isOk());
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void provisionedTeamOwnerCannotReadAnotherTeamsMembers() throws Exception {
        var admin = operator(true);
        String first = nextMobile(), second = nextMobile();
        String team = ",\"tenant\":{\"name\":\"Isolated studio\",\"type\":\"STUDIO\"}";
        provision(admin, first, team).andExpect(status().isOk());
        provision(admin, second, team).andExpect(status().isOk());
        Long firstTeam = jdbc.queryForObject("select tenant_id from tenant_member where user_id=?",
            Long.class, users.selectByMobile(first).getId());
        Long otherTeam = jdbc.queryForObject("select tenant_id from tenant_member where user_id=?",
            Long.class, users.selectByMobile(second).getId());
        var login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"mobile\":\"" + first + "\",\"password\":\"Password123\"}"))
            .andExpect(status().isOk()).andReturn();
        Cookie session = login.getResponse().getCookie("ANT_SHORT_SESSION");
        // Newly provisioned ownership grants access only to that account's own team.
        mvc.perform(get("/api/tenants/" + firstTeam + "/members").cookie(session)).andExpect(status().isOk());
        mvc.perform(get("/api/tenants/" + otherTeam + "/members").cookie(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/platform/accounts").param("mobile", second).cookie(session)).andExpect(status().isForbidden());
    }

    private org.springframework.test.web.servlet.ResultActions provision(Operator operator, String mobile,
        String extra) throws Exception {
        return mvc.perform(post("/api/platform/accounts").cookie(operator.session(), operator.csrf())
            .header("X-XSRF-TOKEN", operator.csrf().getValue()).contentType(MediaType.APPLICATION_JSON)
            .content(payload(mobile, extra)));
    }

    private String payload(String mobile, String extra) {
        return "{\"mobile\":\"" + mobile + "\",\"nickname\":\"Invited user\",\"password\":\"Password123\"" + extra + "}";
    }

    private Operator operator(boolean administrator) throws Exception {
        // Seed only the operator; target accounts must pass through the actual secured HTTP API.
        var user = new UserEntity();
        user.setMobile(nextMobile());
        user.setNickname("Operator");
        user.setPasswordHash(encoder.encode("Password123"));
        user.setStatus("ACTIVE");
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(user.getCreatedAt());
        users.insert(user);
        if (administrator) jdbc.update("insert into platform_user_role(user_id,role_id,created_at) select ?,id,now() from platform_role where code='PLATFORM_ADMIN'", user.getId());
        MvcResult login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mobile\":\"" + user.getMobile() + "\",\"password\":\"Password123\"}"))
            .andExpect(status().isOk()).andReturn();
        Cookie session = login.getResponse().getCookie("ANT_SHORT_SESSION");
        Cookie csrf = mvc.perform(get("/api/tenants/my").cookie(session)).andExpect(status().isOk())
            .andReturn().getResponse().getCookie("XSRF-TOKEN");
        return new Operator(session, csrf);
    }

    private String nextMobile() { return "13900000" + sequence.incrementAndGet(); }
    private long count(String table) { return jdbc.queryForObject("select count(*) from " + table, Long.class); }
    private record Operator(Cookie session, Cookie csrf) {}
}
