package com.antshorttv.internal;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.platformtenant.PlatformTenantController;
import com.antshorttv.commercial.CommercialOrderController;
import com.antshorttv.commercial.PlatformCommercialOrderController;
import com.antshorttv.commercial.WechatPaymentNotificationController;
import com.antshorttv.drama.MiniappPlaybackController;
import com.antshorttv.drama.TeamMiniappController;
import com.antshorttv.drama.WechatAuthorizationController;
import com.antshorttv.drama.WechatCodeController;
import com.antshorttv.drama.WechatComponentCallbackController;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.internal-mode", havingValue = "true")
public class InternalExternalOperationsConfiguration implements WebMvcConfigurer {
    private static final Set<Class<?>> DISABLED = Set.of(WechatPaymentNotificationController.class,
        MiniappPlaybackController.class, TeamMiniappController.class, WechatAuthorizationController.class,
        WechatCodeController.class, WechatComponentCallbackController.class);

    public InternalExternalOperationsConfiguration(@Value("${commercial.wechat.enabled:false}") boolean paymentEnabled) {
        // Payment callbacks and polling must finish before switching an existing deployment to internal mode.
        if (paymentEnabled) throw new IllegalStateException("Internal mode requires WECHAT_PAY_ENABLED=false after pending payments are reconciled");
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (!(handler instanceof HandlerMethod method)) return true;
                Class<?> type = method.getBeanType();
                boolean orderMutation = "POST".equals(request.getMethod())
                    && (CommercialOrderController.class.isAssignableFrom(type)
                        || PlatformCommercialOrderController.class.isAssignableFrom(type));
                // MVC covers both browser-session and miniapp security chains without bypassing either.
                // Internal credits must use the existing authenticator-protected package grant flow.
                boolean trialGrant = PlatformTenantController.class.isAssignableFrom(type)
                    && "assignTrial".equals(method.getMethod().getName());
                if (trialGrant || orderMutation || DISABLED.stream().anyMatch(controller -> controller.isAssignableFrom(type))) {
                    throw new BusinessException(ErrorCode.FORBIDDEN, "内部运营模式暂不开放在线支付、微信或小程序功能。");
                }
                return true;
            }
        }).addPathPatterns("/api/**");
    }
}
