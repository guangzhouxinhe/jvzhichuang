package com.antshorttv.internal;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.antshorttv.commercial.CommercialOrderService;
import com.antshorttv.commercial.CommercialPaymentLifecycleService;
import com.antshorttv.commercial.WechatPaymentNotificationService;
import com.antshorttv.drama.MiniappSessionService;
import com.antshorttv.drama.WechatComponentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"app.internal-mode=true", "auth.platform.initial-admin-mobile=",
    "commercial.wechat.enabled=false"})
@AutoConfigureMockMvc
class InternalExternalOperationsTest {
    @Autowired MockMvc mvc;
    @MockBean com.antshorttv.commercial.AdminTenantGrantService grants;
    @MockBean CommercialOrderService orders;
    @MockBean CommercialPaymentLifecycleService lifecycle;
    @MockBean WechatPaymentNotificationService notifications;
    @MockBean MiniappSessionService miniappSessions;
    @MockBean WechatComponentService component;

    @Test
    void rejectsAnonymousCallbacksAndIndependentMiniappChainWithoutSideEffects() throws Exception {
        mvc.perform(post("/api/commercial/payments/wechat/notify").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
        mvc.perform(get("/api/wechat/component/callback")).andExpect(status().isForbidden());
        mvc.perform(post("/api/wechat/component/events").contentType(MediaType.TEXT_XML).content("<xml/>"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/miniapp/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
        mvc.perform(get("/api/miniapp/dramas")).andExpect(status().isForbidden());
        verifyNoInteractions(notifications, miniappSessions, component);
    }

    @Test
    void rejectsAuthenticatedPaymentAndWechatOperationsBeforeBusinessCalls() throws Exception {
        for (String path : new String[] {"/api/tenants/1/commercial/orders",
            "/api/tenants/1/commercial/orders/2/refresh", "/api/platform/commercial/orders/2/reconcile",
            "/api/platform/tenants/1/trial-package",
            "/api/team-miniapps/authorization/requests", "/api/team-miniapps/1/code/commit"}) {
            mvc.perform(post(path).with(user("operator")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorMessage")
                    .value("内部运营模式暂不开放在线支付、微信或小程序功能。"));
        }
        verifyNoInteractions(orders, lifecycle, component);
    }

    @Test
    void retainsAdministratorGrantOptionsInInternalMode() throws Exception {
        org.mockito.Mockito.when(grants.options()).thenReturn(java.util.List.of());
        mvc.perform(get("/api/platform/tenants/grant-options").with(user("operator")))
            .andExpect(status().isOk());
        org.mockito.Mockito.verify(grants).options();
    }

    @Test
    void advertisesDisabledCapabilitiesAndRejectsConflictingPaymentConfiguration() throws Exception {
        mvc.perform(get("/api/public/capabilities")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.onlinePaymentsEnabled").value(false))
            .andExpect(jsonPath("$.data.wechatEnabled").value(false));
        assertThatThrownBy(() -> new InternalExternalOperationsConfiguration(true))
            .hasMessageContaining("WECHAT_PAY_ENABLED=false");
    }
}
