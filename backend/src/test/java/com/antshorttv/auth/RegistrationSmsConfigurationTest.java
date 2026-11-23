package com.antshorttv.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.antshorttv.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class RegistrationSmsConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(RegistrationSmsConfiguration.class);

    @Test
    void internalModeStartsWithoutSmsCredentialsAndRejectsSending() {
        runner.withPropertyValues("app.internal-mode=true").run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(SmsSender.class)
                .doesNotHaveBean(TencentSmsProperties.class).doesNotHaveBean(TencentCloudSmsSender.class);
            assertThatThrownBy(() -> context.getBean(SmsSender.class)
                .sendRegistrationVerificationCode("13800000001", "123456"))
                .isInstanceOf(BusinessException.class);
        });
    }

    @Test
    void publicModeStillRequiresCredentials() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    @Test
    void publicModeRetainsTencentSender() {
        runner.withPropertyValues("sms.tencent.secret-id=test", "sms.tencent.secret-key=test",
            "sms.tencent.sdk-app-id=test", "sms.tencent.sign-name=test",
            "sms.tencent.register-template-id=test", "sms.tencent.region=ap-guangzhou")
            .run(context -> assertThat(context).hasNotFailed().hasSingleBean(TencentCloudSmsSender.class));
    }
}
