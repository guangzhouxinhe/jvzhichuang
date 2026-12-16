package com.antshorttv.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "object-storage")
public class ObjectStorageProperties {
    private String deliveryMode = "cdn";
    private long cosAuthorizationSeconds = 3600;
    private long cosVideoRenewalThresholdSeconds = 60;
    private String bucket = "antv-1418200553";
    private String region = "ap-guangzhou";
    private String storageClass = "INTELLIGENT_TIERING";
    private String cdnDomain = "https://antvcdn.aixmax.cn";
    private String cdnTypeDKey;
    private long cdnTypeDExpirySeconds = 604800;
    private long cdnAuthorizationSeconds = 604800;
    private long videoRenewalThresholdSeconds = 7200;
    private long uploadSignatureSeconds = 300;
    private String ciCallbackUrl;
    private String ciCallbackSecret;

    public String profileIdentity() {
        return profileIdentity(bucket, region);
    }

    static String profileIdentity(String bucket, String region) {
        require(bucket, "object-storage.bucket");
        require(region, "object-storage.region");
        try {
            byte[] value=(bucket+"\n"+region).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value));
        } catch(java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cannot identify object storage configuration",e);
        }
    }

    public void validate() {
        require(bucket, "object-storage.bucket");
        require(region, "object-storage.region");
        require(storageClass, "object-storage.storage-class");
        if (!"cdn".equals(deliveryMode) && !"cos".equals(deliveryMode)) {
            throw new IllegalStateException("object-storage.delivery-mode 必须为 cos 或 cdn。");
        }
        // Private COS delivery must not depend on CDN configuration; CI uses its own key.
        if (isCosDelivery()) {
            if (cosAuthorizationSeconds < 60 || cosVideoRenewalThresholdSeconds < 0
                || cosVideoRenewalThresholdSeconds >= cosAuthorizationSeconds) {
                throw new IllegalStateException("COS 授权有效期配置不合法。");
            }
            if (ciCallbackUrl != null && !ciCallbackUrl.isBlank()) {
                require(ciCallbackSecret, "object-storage.ci-callback-secret");
            }
        } else {
            require(cdnDomain, "object-storage.cdn-domain");
            require(cdnTypeDKey, "object-storage.cdn-type-d-key");
        }
        if ((!isCosDelivery() && (cdnTypeDExpirySeconds < 1 || cdnTypeDExpirySeconds > 630720000
            || cdnAuthorizationSeconds < 1 || videoRenewalThresholdSeconds < 0
            || videoRenewalThresholdSeconds >= cdnAuthorizationSeconds))
            || uploadSignatureSeconds < 60 || uploadSignatureSeconds > 900) {
            throw new IllegalStateException("对象存储授权有效期配置不合法。");
        }
    }

    public String getDeliveryMode() { return deliveryMode; }
    public void setDeliveryMode(String value) { deliveryMode = value; }
    public boolean isCosDelivery() { return "cos".equals(deliveryMode); }
    public long getCosAuthorizationSeconds() { return cosAuthorizationSeconds; }
    public void setCosAuthorizationSeconds(long value) { cosAuthorizationSeconds = value; }
    public long getCosVideoRenewalThresholdSeconds() { return cosVideoRenewalThresholdSeconds; }
    public void setCosVideoRenewalThresholdSeconds(long value) { cosVideoRenewalThresholdSeconds = value; }

    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
    }

    public String getStorageClass() { return storageClass; }
    public void setStorageClass(String storageClass) { this.storageClass = storageClass; }
    public String getCdnDomain() { return cdnDomain; }
    public void setCdnDomain(String cdnDomain) { this.cdnDomain = cdnDomain; }
    public String getCdnTypeDKey() { return cdnTypeDKey; }
    public void setCdnTypeDKey(String cdnTypeDKey) { this.cdnTypeDKey = cdnTypeDKey; }
    public long getCdnTypeDExpirySeconds() { return cdnTypeDExpirySeconds; }
    public void setCdnTypeDExpirySeconds(long value) { this.cdnTypeDExpirySeconds = value; }
    public long getCdnAuthorizationSeconds() { return cdnAuthorizationSeconds; }
    public void setCdnAuthorizationSeconds(long value) { this.cdnAuthorizationSeconds = value; }
    public long getVideoRenewalThresholdSeconds() { return videoRenewalThresholdSeconds; }
    public void setVideoRenewalThresholdSeconds(long value) { this.videoRenewalThresholdSeconds = value; }
    public long getUploadSignatureSeconds() { return uploadSignatureSeconds; }
    public void setUploadSignatureSeconds(long value) { this.uploadSignatureSeconds = value; }
    public String getCiCallbackUrl() { return ciCallbackUrl; }
    public void setCiCallbackUrl(String value) { this.ciCallbackUrl = value; }

    // Independent callback signing allows CI processing without a CDN signing key.
    public String getCiCallbackSecret() { return ciCallbackSecret; }
    public void setCiCallbackSecret(String value) { this.ciCallbackSecret = value; }

    private static void require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " 未配置。");
        }
    }
}
