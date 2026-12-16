package com.antshorttv.storage;

import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.model.GeneratePresignedUrlRequest;
import com.qcloud.cos.model.ResponseHeaderOverrides;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

/** One public-host signature path for browser, download and model delivery. */
final class CosDeliverySigner {
    private final ObjectStorageProperties properties;
    private final CvmCosCredentialsProvider credentials;
    private final Clock clock;
    private final ObjectStorageKeyFactory keys;

    CosDeliverySigner(ObjectStorageProperties properties,
        CvmCosCredentialsProvider credentials, ObjectStorageKeyFactory keys, Clock clock) {
        this.properties = properties;
        this.credentials = credentials;
        this.keys = keys;
        this.clock = clock;
    }

    DeliveryGrant sign(String objectKey, Instant requestedExpiry, ResponseHeaderOverrides headers) {
        return sign(objectKey, requestedExpiry, headers, new StoredObject.Location(properties.getBucket(), properties.getRegion()));
    }

    DeliveryGrant sign(String objectKey, Instant requestedExpiry, ResponseHeaderOverrides headers, StoredObject.Location location) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        if (requestedExpiry == null || !requestedExpiry.isAfter(now)) {
            throw new IllegalArgumentException("对象访问链接已过期。");
        }
        var snapshot = credentials.snapshot();
        // Leave a small clock margin and use exactly this snapshot for both expiry and signature.
        Instant limit = snapshot.expiresAt().minusSeconds(30);
        Instant expiry = (requestedExpiry.isBefore(limit) ? requestedExpiry : limit)
            .truncatedTo(ChronoUnit.SECONDS);
        if (!expiry.isAfter(now)) throw new IllegalStateException("对象访问凭据有效期不足。");
        GeneratePresignedUrlRequest request = new GeneratePresignedUrlRequest(
            location.bucket(), keys.objectKey(objectKey), HttpMethodName.GET);
        request.setCosCredentials(snapshot.credentials());
        request.setExpiration(Date.from(expiry));
        request.setSignPrefixMode(false);
        if (headers != null) request.setResponseHeaders(headers);
        String host = "%s.cos.%s.myqcloud.com".formatted(location.bucket(), location.region());
        // Host must be chosen before signing; internal SDK transport remains unchanged.
        request.putCustomRequestHeader("Host", host);
        // SDK 5.6 ignores request credentials during presigning; a fixed client prevents refresh races.
        com.qcloud.cos.COSClient signingClient = new com.qcloud.cos.COSClient(
            snapshot.credentials(), TencentCosConfiguration.clientConfig(location.region()));
        try {
            URI signed = signingClient.generatePresignedUrl(request, true).toURI();
            return new DeliveryGrant("https://" + host + signed.getRawPath() + "?" + signed.getRawQuery(), expiry);
        } catch (Exception exception) {
            throw new IllegalStateException("对象访问链接生成失败。", exception);
        } finally {
            signingClient.shutdown();
        }
    }
}
