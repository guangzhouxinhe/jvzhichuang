package com.antshorttv.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.antshorttv.user.UserEntity;
import com.antshorttv.user.UserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = "app.public-base-url=https://antv.aixmax.cn")
@AutoConfigureMockMvc
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @MockBean(name = "tencentCloudSmsSender")
    private SmsSender smsSender;

    @Test
    void sendsRegistrationVerificationCodeBeforeRegistration() throws Exception {
        mockMvc.perform(post("/api/auth/verification-code/register")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"mobile":"13800000001"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success", is(true)));
    }

    @Test
    void registersUserWithHashedPasswordAndRejectsDuplicateMobile() throws Exception {
        String verificationCode = sendVerificationCode("13800000002");
        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"mobile":"13800000002","verificationCode":"%s","nickname":"李四","password":"Password123"}
                    """.formatted(verificationCode)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success", is(true)))
            .andExpect(jsonPath("$.data.user.mobile", is("13800000002")))
            .andExpect(jsonPath("$.data.accessToken").doesNotExist())
            .andExpect(jsonPath("$.data.expiresAt").isNotEmpty())
            .andExpect(result -> assertThat(result.getResponse().getCookie("ANT_SHORT_SESSION"))
                .satisfies(cookie -> {
                    assertThat(cookie.isHttpOnly()).isTrue();
                    assertThat(cookie.getPath()).isEqualTo("/");
                }));

        UserEntity saved = userMapper.selectByMobile("13800000002");
        assertThat(saved.getPasswordHash()).isNotEqualTo("Password123");
        assertThat(saved.getPasswordHash()).startsWith("{bcrypt}");

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"mobile":"13800000002","verificationCode":"%s","nickname":"李四","password":"Password123"}
                    """.formatted(verificationCode)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.success", is(false)))
            .andExpect(jsonPath("$.errorCode", is("DUPLICATE_MOBILE")));
    }

    @Test
    void logsInByMobilePasswordAndReturnsHttpOnlySessionCookie() throws Exception {
        registerUser("13800000003", "Password123", "王五");

        mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"mobile":"13800000003","password":"Password123"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success", is(true)))
            .andExpect(jsonPath("$.data.accessToken").doesNotExist())
            .andExpect(jsonPath("$.data.user.mobile", is("13800000003")))
            .andExpect(result -> assertThat(result.getResponse().getCookie("ANT_SHORT_SESSION")).isNotNull());
    }

    @Test
    void loginReturnsJoinedTenantsAndNextAction() throws Exception {
        Cookie sessionCookie = registerUser("13800000005", "Password123", "钱七");
        mockMvc.perform(post("/api/tenants")
                .with(com.antshorttv.support.SessionTestSupport.authenticated(sessionCookie.getValue()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"登录后团队","type":"STUDIO","description":"登录后团队判断"}
                    """))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"mobile":"13800000005","password":"Password123"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.tenants[0].name", is("登录后团队")))
            .andExpect(jsonPath("$.data.nextAction", is("ENTER_WORKSPACE")));
    }

    @Test
    void bootstrapReturnsCurrentUserForValidSession() throws Exception {
        Cookie sessionCookie = registerUser("13800000004", "Password123", "赵六");

        mockMvc.perform(get("/api/auth/bootstrap")
                .cookie(sessionCookie))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success", is(true)))
            .andExpect(jsonPath("$.data.user.mobile", is("13800000004")))
            .andExpect(jsonPath("$.data.user.nickname", is("赵六")));
    }

    @Test
    void nicknameUsesOnlyTheSignedInAccountEvenWithoutATeam() throws Exception {
        Cookie me = registerUser("13800000041", "Password123", "原昵称");
        Cookie other = registerUser("13800000042", "Password123", "其他用户");
        Long otherId = userMapper.selectByMobile("13800000042").getId();
        mockMvc.perform(put("/api/auth/nickname").cookie(me).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"nickname":"  新昵称  ","userId":%d,"mobile":"13800000042"}
                    """.formatted(otherId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.nickname", is("新昵称")));
        mockMvc.perform(get("/api/auth/bootstrap").cookie(me))
            .andExpect(jsonPath("$.data.user.nickname", is("新昵称")))
            .andExpect(jsonPath("$.data.user.mobile", is("13800000041")));
        mockMvc.perform(get("/api/auth/bootstrap").cookie(other))
            .andExpect(jsonPath("$.data.user.nickname", is("其他用户")));
    }

    @Test
    void invalidOrUnauthenticatedNicknameChangesAreRejected() throws Exception {
        Cookie me = registerUser("13800000043", "Password123", "原昵称");
        mockMvc.perform(put("/api/auth/nickname").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"New\"}"))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/auth/nickname").cookie(me)
                .contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"New\"}"))
            .andExpect(status().isForbidden());
        for (String invalid : new String[]{"", "   ", "名".repeat(65)}) {
            mockMvc.perform(put("/api/auth/nickname").cookie(me).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"nickname\":\"%s\"}".formatted(invalid)))
                .andExpect(status().isBadRequest());
        }
        assertThat(userMapper.selectByMobile("13800000043").getNickname()).isEqualTo("原昵称");
    }

    private Cookie registerUser(String mobile, String password, String nickname) throws Exception {
        String verificationCode = sendVerificationCode(mobile);
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"mobile":"%s","verificationCode":"%s","nickname":"%s","password":"%s"}
                    """.formatted(mobile, verificationCode, nickname, password)))
            .andExpect(status().isOk())
            .andReturn();

        return result.getResponse().getCookie("ANT_SHORT_SESSION");
    }

    private String sendVerificationCode(String mobile) throws Exception {
        mockMvc.perform(post("/api/auth/verification-code/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"mobile":"%s"}
                    """.formatted(mobile)))
            .andExpect(status().isOk());
        org.mockito.ArgumentCaptor<String> code = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(smsSender).sendRegistrationVerificationCode(eq(mobile), code.capture());
        return code.getValue();
    }

    @Test
    void loginAcceptsConfiguredPublicOrigin() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                .header("Origin", "https://antv.aixmax.cn")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"mobile":"13000000000","password":"invalid-test-only"}
                    """))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode", is("INVALID_CREDENTIALS")));
    }
}
