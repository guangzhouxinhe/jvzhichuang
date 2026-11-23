package com.antshorttv.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.qcloud.cos.auth.BasicSessionCredentials;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class CosMediaDeliveryTest {
    @Test
    void singleAndBatchClampExpiryWithoutRepeatedRenewalWrites() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        var properties = new ObjectStorageProperties();
        properties.setDeliveryMode("cos");
        properties.setCdnDomain(null);
        properties.setCdnTypeDKey(null);
        properties.validate();
        var credentials = new CvmCosCredentialsProvider(() -> new CvmCosCredentialsProvider.Snapshot(
            new BasicSessionCredentials("id", "key", "token"), now.plusSeconds(600)), clock);
        var signer = new MediaUrlSigner(properties, credentials, new ObjectStorageKeyFactory(), clock);
        var store = mock(MediaDeliveryGrantStore.class);
        var request = new DeliveryGrantRequest(11L, 22L, 33L, "AI_VIDEO_RESULT", 44L, "v1", "VIDEO",
            "materials/11/22/videos/202609/44/v1/original.mp4", true);
        var row = MediaDeliveryGrantEntity.create(request,
            MediaDeliveryGrantService.objectKeyHash(request.objectKey()), now.plusSeconds(3600), 1, now);
        when(store.find(anyLong(), anyString())).thenReturn(row);
        when(store.findAll(anyLong(), any())).thenReturn(List.of(row));
        var service = new MediaDeliveryGrantService(store, properties, clock, signer);
        var single = service.issue(request);
        var batch = service.issueAll(List.of(request)).get(request.objectKey());
        assertThat(single.expiresAt()).isEqualTo(now.plusSeconds(570));
        assertThat(batch.expiresAt()).isEqualTo(single.expiresAt());
        assertThat(single.url()).contains(".cos.ap-guangzhou.myqcloud.com/");
        service.issue(request);
        verify(store, never()).update(any());
    }

    @Test
    void cosRequiresIndependentCiSecretWhenCallbacksEnabledAndCdnStillValidates() {
        var properties = new ObjectStorageProperties();
        properties.setDeliveryMode("cos");
        properties.setCiCallbackUrl("https://app.example/callback");
        assertThatThrownBy(properties::validate).hasMessageContaining("ci-callback-secret");
        properties.setCiCallbackSecret("ci-test-secret");
        properties.validate();
        properties.setDeliveryMode("cdn");
        assertThatThrownBy(properties::validate).hasMessageContaining("cdn-type-d-key");
        properties.setDeliveryMode("invalid");
        assertThatThrownBy(properties::validate).hasMessageContaining("delivery-mode");
    }

    @Test
    void refreshedCredentialsExtendLinksAndNearExpiryVideoRenewsOnlyOnce() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        var properties = new ObjectStorageProperties();
        properties.setDeliveryMode("cos");
        var generation = new java.util.concurrent.atomic.AtomicInteger();
        var credentials = new CvmCosCredentialsProvider(() -> {
            int n = generation.incrementAndGet();
            return new CvmCosCredentialsProvider.Snapshot(
                new BasicSessionCredentials("id", "key", "token-" + n), now.plusSeconds(n == 1 ? 600 : 7200));
        }, clock);
        var signer = new MediaUrlSigner(properties, credentials, new ObjectStorageKeyFactory(), clock);
        var store = mock(MediaDeliveryGrantStore.class);
        var request = new DeliveryGrantRequest(11L, 22L, 33L, "AI_VIDEO_RESULT", 44L, "v1", "VIDEO",
            "materials/11/22/videos/202609/44/v1/original.mp4", true);
        var row = MediaDeliveryGrantEntity.create(request,
            MediaDeliveryGrantService.objectKeyHash(request.objectKey()), now.plusSeconds(3600), 1, now);
        when(store.find(anyLong(), anyString())).thenReturn(row);
        var service = new MediaDeliveryGrantService(store, properties, clock, signer);
        var before = service.issue(request);
        credentials.refresh();
        var after = service.issue(request);
        assertThat(before.expiresAt()).isEqualTo(now.plusSeconds(570));
        assertThat(after.expiresAt()).isEqualTo(now.plusSeconds(3600));
        assertThat(after.url()).contains("token-2");
        verify(store, never()).update(any());
        row.renew(now.plusSeconds(30), now.minusSeconds(3570));
        assertThat(service.issue(request).expiresAt()).isEqualTo(now.plusSeconds(3600));
        service.issue(request);
        verify(store, times(1)).update(row);
    }

    @Test
    void objectStorageRoutesPublicModelAndDownloadThroughCosWithoutCdnKey() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var properties = new ObjectStorageProperties();
        properties.setDeliveryMode("cos");
        var credentials = new CvmCosCredentialsProvider(() -> new CvmCosCredentialsProvider.Snapshot(
            new BasicSessionCredentials("id", "key", "token"), now.plusSeconds(900)),
            Clock.fixed(now, ZoneOffset.UTC));
        var keys = new ObjectStorageKeyFactory();
        var storage = new ObjectStorageService(properties, mock(com.qcloud.cos.COS.class), keys,
            mock(CosStorageMetrics.class));
        storage.setDeliverySigner(new MediaUrlSigner(properties, credentials, keys, Clock.fixed(now, ZoneOffset.UTC)));
        storage.initialize();
        assertThat(storage.publicUrl("image.png")).contains(".cos.ap-guangzhou.myqcloud.com/");
        assertThat(storage.modelAccessUrl("image.png", java.time.Duration.ofHours(24)))
            .contains(Long.toString(now.plusSeconds(870).getEpochSecond()));
        String download = java.net.URLDecoder.decode(storage.downloadUrl("image.png", "结果.png",
            now.plusSeconds(3600)), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(download).contains("response-content-disposition=attachment", "response-cache-control=private, no-store");
    }
}
