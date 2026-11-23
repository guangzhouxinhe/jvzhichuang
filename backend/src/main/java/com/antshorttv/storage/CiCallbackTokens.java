package com.antshorttv.storage;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Keeps new CI jobs independent of CDN keys while preserving retry tokens for old jobs. */
final class CiCallbackTokens {
    private final ObjectStorageProperties properties;

    CiCallbackTokens(ObjectStorageProperties properties) {
        this.properties = properties;
    }

    String issue(String outputKey, String operation) {
        String secret = properties.getCiCallbackSecret();
        // Unchanged deployments may continue using the legacy CDN key until migration.
        if (blank(secret)) secret = properties.getCdnTypeDKey();
        if (blank(secret)) throw new IllegalStateException("object-storage.ci-callback-secret 未配置。");
        return sign(secret, outputKey, operation);
    }

    String forRetry(String outputKey, String operation, String expectedHash) {
        String current = issue(outputKey, operation);
        if (CloudInfiniteProcessingService.hash(current).equals(expectedHash)) return current;
        // Retries retain the stored token hash so callbacks from the original attempt remain valid.
        String legacy = properties.getCdnTypeDKey();
        if (!blank(legacy)) {
            String previous = sign(legacy, outputKey, operation);
            if (CloudInfiniteProcessingService.hash(previous).equals(expectedHash)) return previous;
        }
        throw new IllegalStateException("历史万象任务的回调密钥不可用，请恢复原密钥后重试。");
    }

    private static String sign(String secret, String outputKey, String operation) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(
                ("tencent-ci-callback\n" + operation + "\n" + outputKey).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("无法生成万象回调令牌。", exception);
        }
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
