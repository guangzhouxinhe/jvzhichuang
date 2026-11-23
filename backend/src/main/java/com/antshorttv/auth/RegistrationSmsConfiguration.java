package com.antshorttv.auth;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class RegistrationSmsConfiguration {
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "app.internal-mode", havingValue = "false", matchIfMissing = true)
    @EnableConfigurationProperties(TencentSmsProperties.class)
    static class PublicRegistration {
        @Bean
        TencentCloudSmsSender tencentCloudSmsSender(TencentSmsProperties properties) {
            // Keep the original bean name for existing mocks and strict credential validation.
            return new TencentCloudSmsSender(properties);
        }
    }

    @Bean
    @ConditionalOnProperty(name = "app.internal-mode", havingValue = "true")
    SmsSender disabledRegistrationSmsSender() {
        // Internal callers must also fail explicitly; never issue a fake verification success.
        return new SmsSender() {
            @Override
            public void sendRegistrationVerificationCode(String mobile, String verificationCode) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "内部模式不发送注册短信验证码。");
            }
        };
    }
}
