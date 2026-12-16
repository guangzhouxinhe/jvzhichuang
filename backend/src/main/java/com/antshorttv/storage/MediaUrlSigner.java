package com.antshorttv.storage;

import com.qcloud.cos.auth.COSCredentialsProvider;
import com.qcloud.cos.model.ResponseHeaderOverrides;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Shared mode selection keeps stored keys and authorization callers unchanged. */
@Service
public class MediaUrlSigner {
    private final CdnTypeDSigner cdn;
    private final CosDeliverySigner cos;

    @Autowired
    public MediaUrlSigner(ObjectStorageProperties properties, COSCredentialsProvider credentials,
        ObjectStorageKeyFactory keys) {
        this(properties, credentials, keys, Clock.systemUTC());
    }

    MediaUrlSigner(ObjectStorageProperties properties, COSCredentialsProvider credentials,
        ObjectStorageKeyFactory keys, Clock clock) {
        if (properties.isCosDelivery()) {
            if (!(credentials instanceof CvmCosCredentialsProvider expiring)) {
                throw new IllegalStateException("COS 直连需要带真实到期时间的实例角色凭据。");
            }
            cos = new CosDeliverySigner(properties, expiring, keys, clock);
            cdn = null;
        } else {
            cos = null;
            cdn = new CdnTypeDSigner(properties.getCdnDomain(), properties.getCdnTypeDKey(),
                properties.getCdnTypeDExpirySeconds());
        }
    }

    public DeliveryGrant sign(String key, Instant expiry) {
        return cos == null ? new DeliveryGrant(cdn.sign(key, expiry), expiry) : cos.sign(key, expiry, null);
    }

    public DeliveryGrant signCos(String key, Instant expiry, ResponseHeaderOverrides headers) {
        if (cos == null) throw new IllegalStateException("COS 直连签名未启用。");
        return cos.sign(key, expiry, headers);
    }

    DeliveryGrant signCos(String key, Instant expiry, ResponseHeaderOverrides headers, StoredObject.Location location) {
        if (cos == null) throw new IllegalStateException("COS 直连签名未启用。");
        return cos.sign(key, expiry, headers, location);
    }
}
