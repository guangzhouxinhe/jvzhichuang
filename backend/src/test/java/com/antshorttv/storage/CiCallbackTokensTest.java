package com.antshorttv.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CiCallbackTokensTest {
    @Test
    void independentSecretWorksWithoutCdnAndSeparatesOperations() {
        ObjectStorageProperties properties = new ObjectStorageProperties();
        properties.setCiCallbackSecret("independent-test-secret");
        CiCallbackTokens tokens = new CiCallbackTokens(properties);
        assertThat(tokens.issue("image.png", "DISPLAY_IMAGE_SLIM"))
            .isNotBlank().isNotEqualTo(tokens.issue("image.png", "LIST_THUMBNAIL"))
            .isNotEqualTo(tokens.issue("other.png", "DISPLAY_IMAGE_SLIM"));
    }

    @Test
    void legacyRetryKeepsOriginalTokenAfterIndependentSecretIsConfigured() {
        ObjectStorageProperties properties = new ObjectStorageProperties();
        properties.setCdnTypeDKey("legacy-test-secret");
        CiCallbackTokens tokens = new CiCallbackTokens(properties);
        String old = tokens.issue("image.png", "DISPLAY_IMAGE_SLIM");
        properties.setCiCallbackSecret("independent-test-secret");
        String current = tokens.issue("image.png", "DISPLAY_IMAGE_SLIM");
        assertThat(current).isNotEqualTo(old);
        assertThat(tokens.forRetry("image.png", "DISPLAY_IMAGE_SLIM",
            CloudInfiniteProcessingService.hash(old))).isEqualTo(old);
        assertThat(tokens.forRetry("image.png", "DISPLAY_IMAGE_SLIM",
            CloudInfiniteProcessingService.hash(current))).isEqualTo(current);
        properties.setCdnTypeDKey(null);
        assertThatThrownBy(() -> tokens.forRetry("image.png", "DISPLAY_IMAGE_SLIM",
            CloudInfiniteProcessingService.hash(old))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingSecretFailsExplicitly() {
        assertThatThrownBy(() -> new CiCallbackTokens(new ObjectStorageProperties())
            .issue("image.png", "DISPLAY_IMAGE_SLIM"))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("ci-callback-secret");
    }
}
