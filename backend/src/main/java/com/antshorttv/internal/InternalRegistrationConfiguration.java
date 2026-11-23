package com.antshorttv.internal;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.internal-mode", havingValue = "true")
public class InternalRegistrationConfiguration implements WebMvcConfigurer {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Gate before controller execution, including direct requests to legacy registration endpoints.
        registry.addInterceptor(new org.springframework.web.servlet.HandlerInterceptor() {
            @Override
            public boolean preHandle(jakarta.servlet.http.HttpServletRequest request,
                jakarta.servlet.http.HttpServletResponse response, Object handler) {
                throw new BusinessException(ErrorCode.FORBIDDEN,
                    "当前由管理员统一开户，暂不开放注册或短信验证码。");
            }
        }).addPathPatterns("/api/auth/register", "/api/auth/register/", "/api/auth/verification-code/**");
    }
}
