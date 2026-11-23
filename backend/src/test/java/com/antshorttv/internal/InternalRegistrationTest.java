package com.antshorttv.internal;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.antshorttv.auth.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"app.internal-mode=true", "auth.platform.initial-admin-mobile=", "sms.tencent.secret-id=",
    "sms.tencent.secret-key=", "sms.tencent.sdk-app-id=", "sms.tencent.sign-name=",
    "sms.tencent.register-template-id=", "sms.tencent.region="})
@AutoConfigureMockMvc
class InternalRegistrationTest {
    @Autowired MockMvc mvc;
    @MockBean AuthService authService;

    @Test
    void rejectsDirectRegistrationAndCodeRequestsBeforeBusinessLogic() throws Exception {
        mvc.perform(post("/api/auth/register")).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/verification-code/register")).andExpect(status().isForbidden());
        verifyNoInteractions(authService);
    }

    @Test
    void returnsOnlyPublicRegistrationAvailability() throws Exception {
        mvc.perform(get("/api/public/capabilities"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.registrationEnabled").value(false));
    }
}
