package com.antshorttv.storage;

public record StoredObject(
    String key,
    long size,
    String contentType,
    String eTag,
    String storageClass,
    Location location
) {
    public StoredObject(String key, long size, String contentType, String eTag, String storageClass) {
        this(key, size, contentType, eTag, storageClass, null);
    }

    public record Location(String bucket, String region) {
        public String profileIdentity() {
            return ObjectStorageProperties.profileIdentity(bucket, region);
        }
    }

    public void requireConfiguration(ObjectStorageProperties properties) {
        if (location != null && (!java.util.Objects.equals(location.bucket(), properties.getBucket())
            || !java.util.Objects.equals(location.region(), properties.getRegion())
            || !java.util.Objects.equals(storageClass, properties.getStorageClass()))) {
            throw new IllegalStateException("Copied object storage configuration changed.");
        }
    }
}
