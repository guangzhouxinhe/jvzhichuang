package com.antshorttv.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcloud.cos.auth.BasicSessionCredentials;
import com.qcloud.cos.exception.CosClientException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CvmCosCredentialsProviderTest {
    private final Instant now = Instant.parse("2026-11-23T00:00:00Z");

    @Test
    void readsTokenAndAuthoritativeExpiryFromSameResponse() throws Exception {
        var json = new ObjectMapper().readTree("""
            {"Code":"Success","TmpSecretId":"test-id","TmpSecretKey":"test-key",
             "Token":"test-token","ExpiredTime":1800000000}
            """);
        var snapshot = CvmCosCredentialsProvider.parse(json);
        assertThat(snapshot.expiresAt()).isEqualTo(Instant.ofEpochSecond(1800000000));
        assertThat(((BasicSessionCredentials) snapshot.credentials()).getSessionToken()).isEqualTo("test-token");
        assertThat(snapshot.toString()).doesNotContain("test-key", "test-token");
        ((com.fasterxml.jackson.databind.node.ObjectNode) json).remove("ExpiredTime");
        assertThatThrownBy(() -> CvmCosCredentialsProvider.parse(json)).isInstanceOf(CosClientException.class);
    }

    @Test
    void cachesValidSnapshotAndRefreshesWholeSnapshotNearExpiry() {
        AtomicInteger calls = new AtomicInteger();
        var provider = new CvmCosCredentialsProvider(() -> {
            int number = calls.incrementAndGet();
            return snapshot("token-" + number, number == 1 ? 120 : 3600);
        }, Clock.fixed(now, ZoneOffset.UTC));
        var first = provider.snapshot();
        var second = provider.snapshot();
        assertThat(first.expiresAt()).isEqualTo(now.plusSeconds(120));
        assertThat(second.expiresAt()).isEqualTo(now.plusSeconds(3600));
        assertThat(((BasicSessionCredentials) second.credentials()).getSessionToken()).isEqualTo("token-2");
        assertThat(provider.snapshot()).isSameAs(second);
        assertThat(calls).hasValue(2);
        provider.refresh();
        assertThat(calls).hasValue(3);
    }

    @Test
    void rejectsExpiredOrNearlyExpiredCredentials() {
        var provider = new CvmCosCredentialsProvider(() -> snapshot("token", 30),
            Clock.fixed(now, ZoneOffset.UTC));
        assertThatThrownBy(provider::snapshot).isInstanceOf(CosClientException.class);
    }

    private CvmCosCredentialsProvider.Snapshot snapshot(String token, long lifetime) {
        return new CvmCosCredentialsProvider.Snapshot(new BasicSessionCredentials("id", "key", token),
            now.plusSeconds(lifetime));
    }
}
