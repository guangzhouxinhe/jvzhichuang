package com.antshorttv.storage;

import static org.assertj.core.api.Assertions.assertThat;
import com.qcloud.cos.auth.BasicSessionCredentials;
import com.qcloud.cos.model.ResponseHeaderOverrides;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class CosDeliverySignerTest {
    @Test
    void actualSdkBindsSnapshotExpiryPublicHostAndDownloadHeaders() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var provider = new CvmCosCredentialsProvider(() -> new CvmCosCredentialsProvider.Snapshot(
            new BasicSessionCredentials("snapshot-id", "snapshot-key", "snapshot-token"), now.plusSeconds(900)),
            Clock.fixed(now, ZoneOffset.UTC));
        var signer = new CosDeliverySigner(new ObjectStorageProperties(), provider,
            new ObjectStorageKeyFactory(), Clock.fixed(now, ZoneOffset.UTC));
        ResponseHeaderOverrides headers = new ResponseHeaderOverrides();
        headers.setContentDisposition("attachment; filename=test.png");
        var grant = signer.sign("media/a b.png", now.plusSeconds(1800), headers);
        String decoded = URLDecoder.decode(grant.url(), StandardCharsets.UTF_8);
        assertThat(decoded).contains("q-ak=snapshot-id", "x-cos-security-token=snapshot-token",
            "response-content-disposition=attachment; filename=test.png", "q-header-list=host")
            .doesNotContain("cos-internal.");
        assertThat(grant.url()).startsWith("https://antv-1418200553.cos.ap-guangzhou.myqcloud.com/media/a%20b.png?");
        assertThat(decoded).contains(";" + grant.expiresAt().getEpochSecond());
        assertThat(grant.expiresAt()).isEqualTo(now.plusSeconds(870));
        assertThat(signer.sign("image.png", now.plusSeconds(60).plusMillis(999), null).expiresAt())
            .isEqualTo(now.plusSeconds(60));
    }
}
