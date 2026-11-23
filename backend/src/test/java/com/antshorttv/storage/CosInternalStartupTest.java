package com.antshorttv.storage;

import static org.assertj.core.api.Assertions.assertThat;
import com.qcloud.cos.auth.COSCredentialsProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
    "app.internal-mode=true", "auth.platform.initial-admin-mobile=",
    "sms.tencent.secret-id=", "sms.tencent.secret-key=", "sms.tencent.sdk-app-id=",
    "sms.tencent.sign-name=", "sms.tencent.register-template-id=", "sms.tencent.region=",
    "commercial.wechat.enabled=false", "object-storage.delivery-mode=cos",
    "object-storage.cdn-domain=", "object-storage.cdn-type-d-key=",
    "object-storage.ci-callback-url=https://app.example/api/media-processing/callbacks/tencent-ci",
    "object-storage.ci-callback-secret=startup-test-secret"
})
class CosInternalStartupTest {
    @Autowired ObjectStorageService storage;
    @Autowired MediaDeliveryGrantService grants;
    @Autowired MediaUrlSigner signer;
    @Autowired ObjectStorageProperties properties;
    @Autowired COSCredentialsProvider credentials;

    @Test
    void startsRealStorageGraphWithoutCdnOrSmsCredentials() {
        // Startup must remain lazy about cloud credentials; actual signing is a separate cloud acceptance gate.
        assertThat(storage).isNotNull();
        assertThat(grants).isNotNull();
        assertThat(signer).isNotNull();
        assertThat(properties.isCosDelivery()).isTrue();
        assertThat(properties.getCdnTypeDKey()).isEmpty();
        assertThat(credentials).isInstanceOf(CvmCosCredentialsProvider.class);
    }
}
