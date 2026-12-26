package com.antshorttv.storage;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.qcloud.cos.COS;
import com.qcloud.cos.exception.CosServiceException;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.model.COSObject;
import com.qcloud.cos.model.CopyObjectRequest;
import com.qcloud.cos.model.GeneratePresignedUrlRequest;
import com.qcloud.cos.model.GetObjectRequest;
import com.qcloud.cos.model.ObjectMetadata;
import com.qcloud.cos.model.PutObjectRequest;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.StorageClass;
import com.qcloud.cos.transfer.TransferManager;
import jakarta.annotation.PostConstruct;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ObjectStorageService {
    private final ObjectStorageProperties properties;
    private final COS cos;
    private final TransferManager transfers;
    private final ObjectStorageKeyFactory keys;
    private final CosStorageMetrics metrics;
    private CdnTypeDSigner cdnSigner;

    public ObjectStorageService(
        ObjectStorageProperties properties,
        COS cos,
        ObjectStorageKeyFactory keys,
        CosStorageMetrics metrics
    ) {
        this(properties, cos, null, keys, metrics);
    }

    @Autowired
    public ObjectStorageService(
        ObjectStorageProperties properties,
        COS cos,
        TransferManager transfers,
        ObjectStorageKeyFactory keys,
        CosStorageMetrics metrics
    ) {
        this.properties = properties;
        this.cos = cos;
        this.transfers = transfers;
        this.keys = keys;
        this.metrics = metrics;
    }

    private MediaUrlSigner deliverySigner;
    @Autowired private VideoOrigin videoOrigin;

    public StoredObject pullGeneratedVideo(String url, String target) throws InterruptedException {
        return pullGeneratedVideo(url, target, Duration.ofMinutes(3));
    }

    public StoredObject pullGeneratedVideo(String url, String target, Duration pollTimeout) throws InterruptedException {
        try {
            StoredObject existing = metadata(target);
            if (existing.size() > 0 && "video/mp4".equals(existing.contentType())) return existing;
        } catch (BusinessException missing) {
            // First transfer for this immutable original.
        }
        return videoOrigin.pull(url, target, this, pollTimeout);
    }

    StoredObject promoteOriginVideo(StoredObject source, String target) {
        if (!source.key().startsWith("uploads/gptproto-origin/") || !target.startsWith("materials/")
            || !target.endsWith("/original.mp4") || source.eTag() == null || source.eTag().isBlank()) {
            throw new IllegalArgumentException("Invalid generated video transfer");
        }
        return copyVerifiedObject(new StoredObject(source.key(), source.size(), "video/mp4", source.eTag(),
            source.storageClass()), keys.objectKey(target), "generated_video");
    }

    @Autowired
    void setDeliverySigner(MediaUrlSigner signer) {
        this.deliverySigner = signer;
    }

    public DeliveryGrant deliveryUrl(String storagePath, Instant expiresAt) {
        // Return the signature's effective expiry, including the temporary credential limit.
        return deliverySigner.sign(keys.objectKey(storagePath), expiresAt);
    }

    @PostConstruct
    public void initialize() {
        properties.validate();
        // COS deployments must start without constructing or validating a CDN signer.
        if (!properties.isCosDelivery()) {
            cdnSigner = new CdnTypeDSigner(properties.getCdnDomain(), properties.getCdnTypeDKey(), properties.getCdnTypeDExpirySeconds());
        }
    }

    public void upload(String storagePath, byte[] bytes, String contentType) {
        try (ByteArrayInputStream input = new ByteArrayInputStream(bytes)) {
            upload(storagePath, input, bytes.length, contentType);
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw storageFailure("对象存储上传失败", exception);
        }
    }

    public StoredObject uploadOriginal(String storagePath, byte[] bytes, String contentType) {
        try (ByteArrayInputStream input = new ByteArrayInputStream(bytes)) {
            return uploadOriginal(storagePath, input, bytes.length, contentType);
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw storageFailure("原始对象上传失败", exception);
        }
    }

    public StoredObject uploadOriginal(
        String storagePath,
        InputStream input,
        long size,
        String contentType
    ) {
        uploadObject(storagePath, input, size, contentType);
        return verifyOriginal(storagePath, size, contentType);
    }

    public StoredObject uploadOriginal(String storagePath, Path file, String contentType) {
        return uploadOriginal(storagePath, file, contentType, null);
    }

    public StoredObject uploadOriginal(String storagePath, Path file, String contentType, Duration timeout) {
        // shortcut: bounds managed-transfer waiting only, not initialization, abort, replay or HEAD verification.
        if (timeout != null && (timeout.isNegative() || timeout.isZero()))
            throw new IllegalArgumentException("Upload timeout must be positive");
        try {
            long size = Files.size(file);
            String type = contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType;
            uploadFile(storagePath, file, type, timeout);
            return verifyOriginal(storagePath, size, type);
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw storageFailure("原始对象上传失败", exception);
        }
    }

    public StoredObject upload(String storagePath, InputStream input, long size, String contentType) {
        return uploadObject(storagePath, input, size, contentType);
    }

    private StoredObject uploadObject(
        String storagePath,
        InputStream input,
        long size,
        String contentType
    ) {
        try {
            String key = keys.objectKey(storagePath);
            ObjectMetadata metadata = new ObjectMetadata();
            metadata.setContentLength(size);
            metadata.setContentType(contentType == null || contentType.isBlank()
                ? "application/octet-stream" : contentType);
            PutObjectRequest request = new PutObjectRequest(properties.getBucket(), key, input, metadata);
            request.setStorageClass(StorageClass.fromValue(properties.getStorageClass()));
            if (isImmutableOriginalKey(key)) {
                request.putCustomRequestHeader("x-cos-forbid-overwrite", "true");
            }
            PutObjectResult result = metrics.record(
                "PUT_OBJECT", "upload", size, () -> cos.putObject(request)
            );
            return new StoredObject(key, size, metadata.getContentType(), result.getETag(), properties.getStorageClass());
        } catch (Exception exception) {
            throw storageFailure("对象存储上传失败", exception);
        }
    }

    public void uploadFile(String storagePath, Path file, String contentType) {
        uploadFile(storagePath, file, contentType, null);
    }

    private void uploadFile(String storagePath, Path file, String contentType, Duration timeout) {
        try {
            uploadFileOnce(storagePath, file, contentType, timeout, copyProfile());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw storageFailure("对象存储上传被中断", exception);
        } catch (Exception exception) {
            // A previous attempt may have stored the original before publication failed.
            // Never overwrite it: accept a replay only after comparing every byte.
            if (isCopyConflict(exception)
                && verifiedFileReplay(storagePath, file, contentType)) return;
            throw storageFailure("对象存储上传失败", exception);
        }
    }

    public void uploadDownloadFile(String storagePath, Path file, String contentType, String profileIdentity) {
        var profile = requireDownloadProfile(profileIdentity);
        try {
            uploadFileOnce(storagePath, file, contentType, null, profile);
        } catch (Exception exception) {
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
            throw storageFailure("对象存储上传失败", exception);
        }
    }

    private boolean verifiedFileReplay(String storagePath, Path file, String contentType) {
        String key = keys.objectKey(storagePath);
        if (!isImmutableOriginalKey(key)) return false;
        try (COSObject object = cos.getObject(properties.getBucket(), key);
             InputStream local = Files.newInputStream(file)) {
            InputStream remote = object.getObjectContent();
            ObjectMetadata metadata = object.getObjectMetadata();
            String expectedType = contentType == null || contentType.isBlank()
                ? "application/octet-stream" : contentType;
            if (metadata.getContentLength() != Files.size(file)
                || !same(expectedType, metadata.getContentType())) return false;
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = local.read(buffer)) != -1) {
                if (!java.util.Arrays.equals(java.util.Arrays.copyOf(buffer, count), remote.readNBytes(count))) {
                    return false;
                }
            }
            return remote.read() == -1;
        } catch (Exception unavailable) {
            return false;
        }
    }

    private void uploadFileOnce(String storagePath, Path file, String contentType, Duration timeout, CopyProfile profile) throws Exception {
        String key = keys.objectKey(storagePath);
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(Files.size(file));
        metadata.setContentType(contentType == null || contentType.isBlank()
            ? "application/octet-stream" : contentType);
        PutObjectRequest request = new PutObjectRequest(profile.location().bucket(), key, file.toFile());
        request.setMetadata(metadata);
        request.setStorageClass(StorageClass.fromValue(profile.storageClass()));
        if (isImmutableOriginalKey(key)) request.putCustomRequestHeader("x-cos-forbid-overwrite", "true");
        metrics.record("MULTIPART_UPLOAD", "upload", Files.size(file), () -> {
            if (transfers == null) cos.putObject(request);
            else {
                var upload = transfers.upload(request);
                try {
                    if (timeout != null) {
                        long started = System.nanoTime();
                        while (!upload.isDone()) {
                            if (System.nanoTime() - started >= timeout.toNanos()) {
                                var expired = new java.io.IOException("Upload wait timed out");
                                try { upload.abort(); }
                                catch (RuntimeException abortFailure) { expired.addSuppressed(abortFailure); }
                                throw expired;
                            }
                            Thread.sleep(Math.min(100, Math.max(1, timeout.toMillis())));
                        }
                    }
                    upload.waitForUploadResult();
                } catch (InterruptedException interrupted) {
                    try { upload.abort(); }
                    catch (RuntimeException abortFailure) { interrupted.addSuppressed(abortFailure); }
                    throw interrupted;
                }
            }
            return null;
        });
    }

    public boolean isObjectMissing(String storagePath) {
        String key = keys.objectKey(storagePath);
        try {
            metrics.record("HEAD_OBJECT", "recovery", 0L,
                () -> cos.getObjectMetadata(properties.getBucket(), key));
            return false;
        } catch (CosServiceException exception) {
            if (exception.getStatusCode() == 404) return true;
            throw storageFailure("检查对象失败", exception);
        } catch (Exception exception) {
            throw storageFailure("检查对象失败", exception);
        }
    }

    public StoredObject metadata(String storagePath) {
        return metadata(storagePath, properties.getBucket());
    }

    StoredObject uploadMetadata(String storagePath, StoredObject.Location location) {
        if (!location.equals(copyProfile().location())) {
            throw new IllegalArgumentException("上传会话的存储位置已变更，请重新上传。");
        }
        var object = metadata(storagePath, location.bucket());
        return new StoredObject(object.key(), object.size(), object.contentType(), object.eTag(), object.storageClass(), location);
    }

    public StoredObject downloadMetadata(String storagePath, String profileIdentity) {
        return metadata(storagePath, requireDownloadProfile(profileIdentity).location().bucket());
    }

    private StoredObject metadata(String storagePath, String bucket) {
        try {
            String key = keys.objectKey(storagePath);
            ObjectMetadata metadata = metrics.record(
                "HEAD_OBJECT", null, 0L,
                () -> cos.getObjectMetadata(bucket, key)
            );
            return new StoredObject(
                key,
                metadata.getContentLength(),
                metadata.getContentType(),
                metadata.getETag(),
                storageClass(metadata)
            );
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "对象文件不存在。");
        }
    }

    public Resource resource(String storagePath) {
        return resource(storagePath, properties.getBucket());
    }

    public Resource downloadResource(String storagePath, String profileIdentity) {
        return resource(storagePath, requireDownloadProfile(profileIdentity).location().bucket());
    }

    public Resource verifiedResource(StoredObject object) {
        if (object.location() == null) throw new IllegalArgumentException("Verified object location is required.");
        object.requireConfiguration(properties);
        Resource resource = resource(object.key(), object.location().bucket());
        try {
            object.requireConfiguration(properties);
            return resource;
        } catch (RuntimeException failure) {
            try (var stream = resource.getInputStream()) { }
            catch (java.io.IOException closeFailure) { failure.addSuppressed(closeFailure); }
            throw failure;
        }
    }

    private Resource resource(String storagePath, String bucket) {
        try {
            COSObject object = metrics.record(
                "GET_OBJECT", "download", 0L,
                () -> cos.getObject(bucket, keys.objectKey(storagePath))
            );
            return new InputStreamResource(object.getObjectContent());
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "对象文件不存在。");
        }
    }

    public Resource originalImageResource(String storagePath) {
        GetObjectRequest request = new GetObjectRequest(properties.getBucket(), keys.objectKey(storagePath));
        request.putCustomQueryParameter("ci-process", "originImage");
        try {
            COSObject object = metrics.record("GET_OBJECT", "download_original_image", 0L, () -> cos.getObject(request));
            return new InputStreamResource(object.getObjectContent());
        } catch (Exception e) {
            throw new IllegalStateException("无法读取上传原图", e);
        }
    }

    public Resource rangeResource(String storagePath, long start, long end) {
        if (start < 0 || end < start) throw new IllegalArgumentException("对象字节范围不合法。");
        try {
            GetObjectRequest request = new GetObjectRequest(properties.getBucket(), keys.objectKey(storagePath));
            request.setRange(start, end);
            COSObject object = metrics.record("GET_OBJECT", "download_range", end - start + 1,
                () -> cos.getObject(request));
            return new InputStreamResource(object.getObjectContent());
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "对象文件不存在。");
        }
    }
    public void delete(String storagePath) {
        deleteFromBucket(storagePath, properties.getBucket());
    }

    public void deleteDownload(String storagePath, String profileIdentity) {
        deleteFromBucket(storagePath, requireDownloadProfile(profileIdentity).location().bucket());
    }

    private void deleteFromBucket(String storagePath, String bucket) {
        if (storagePath == null || storagePath.isBlank()) {
            return;
        }
        try {
            metrics.record("DELETE_OBJECT", null, 0L, () -> {
                try {
                    cos.deleteObject(bucket, keys.objectKey(storagePath));
                } catch (CosServiceException exception) {
                    if (exception.getStatusCode() != 404) throw exception;
                }
                return null;
            });
        } catch (CosServiceException exception) {
            throw storageFailure("对象存储删除失败", exception);
        } catch (Exception exception) {
            throw storageFailure("对象存储删除失败", exception);
        }
    }

    public String publicUrl(String storagePath) {
        if (properties.isCosDelivery()) return deliveryUrl(storagePath,
            Instant.now().plusSeconds(properties.getCosAuthorizationSeconds())).url();
        return cdnSigner().sign(keys.objectKey(storagePath),
            Instant.now().plusSeconds(properties.getCdnAuthorizationSeconds()));
    }

    public String cdnUrl(String storagePath, Instant expiresAt) {
        if (properties.isCosDelivery()) return deliveryUrl(storagePath, expiresAt).url();
        return cdnSigner().sign(keys.objectKey(storagePath), expiresAt);
    }

    /** COS performs the copy internally; original bytes never traverse the application host. */
    public StoredObject copyForDownload(String sourcePath,String targetPath) {
        return copyForDownload(sourcePath,targetPath,storageProfileIdentity());
    }

    public StoredObject copyForDownload(String sourcePath,String targetPath,String profileIdentity) {
        String target=keys.objectKey(targetPath);
        if(!target.matches("download-archives/[0-9]+/[0-9]+/[0-9a-f-]{36}[.]file"))throw new IllegalArgumentException("下载快照路径不合法");
        CopyProfile profile = requireDownloadProfile(profileIdentity);
        return copyVerifiedObject(metadata(sourcePath, profile.location().bucket()), target, "download_snapshot", profile);
    }

    public String downloadUrl(String storagePath,String fileName,Instant expiresAt) {
        return downloadUrl(storagePath,fileName,expiresAt,storageProfileIdentity());
    }

    public String downloadUrl(String storagePath,String fileName,Instant expiresAt,String profileIdentity) {
        var location = requireDownloadProfile(profileIdentity).location();
        if(expiresAt==null || !expiresAt.isAfter(Instant.now()))throw new IllegalArgumentException("下载地址已过期");
        if (properties.isCosDelivery()) {
            var headers = new com.qcloud.cos.model.ResponseHeaderOverrides();
            headers.setContentDisposition(org.springframework.http.ContentDisposition.attachment()
                .filename(fileName, java.nio.charset.StandardCharsets.UTF_8).build().toString());
            headers.setCacheControl("private, no-store");
            return deliverySigner.signCos(keys.objectKey(storagePath), expiresAt, headers, location).url();
        }
        try {
            GeneratePresignedUrlRequest request=new GeneratePresignedUrlRequest(location.bucket(),keys.objectKey(storagePath),HttpMethodName.GET);
            request.setExpiration(Date.from(expiresAt));request.setSignPrefixMode(false);
            var overrides=new com.qcloud.cos.model.ResponseHeaderOverrides();
            overrides.setContentDisposition(org.springframework.http.ContentDisposition.attachment().filename(fileName,java.nio.charset.StandardCharsets.UTF_8).build().toString());
            overrides.setCacheControl("private, no-store");request.setResponseHeaders(overrides);
            String host="%s.cos.%s.myqcloud.com".formatted(location.bucket(),location.region());
            request.putCustomRequestHeader("Host",host);
            java.net.URI signed=cos.generatePresignedUrl(request,true).toURI();
            return "https://"+host+signed.getRawPath()+"?"+signed.getRawQuery();
        }catch(Exception ex){throw storageFailure("下载地址生成失败",ex);}
    }

    public String downloadSourceUrl(String storagePath, String profileIdentity) {
        var location = requireDownloadProfile(profileIdentity).location();
        if (properties.isCosDelivery()) return deliverySigner.signCos(keys.objectKey(storagePath),
            Instant.now().plusSeconds(properties.getCosAuthorizationSeconds()), null, location).url();
        return publicUrl(storagePath);
    }

    public String storageProfileIdentity() {
        return properties.profileIdentity();
    }

    private CopyProfile requireDownloadProfile(String expected) {
        var profile = copyProfile();
        if (!profile.location().profileIdentity().equals(expected)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "下载任务的存储位置无法确认或已变更，请新建下载任务。");
        }
        return profile;
    }

    public String modelAccessUrl(String storagePath, Duration validFor) {
        if (validFor == null || validFor.isZero() || validFor.isNegative()) {
            throw new IllegalArgumentException("模型访问链接有效期必须大于 0。");
        }
        if (properties.isCosDelivery()) {
            // Model callers retain their requested queue/read window, bounded by actual credentials.
            return deliverySigner.signCos(keys.objectKey(storagePath), Instant.now().plus(validFor), null).url();
        }
        try {
            GeneratePresignedUrlRequest request = new GeneratePresignedUrlRequest(
                properties.getBucket(), keys.objectKey(storagePath), HttpMethodName.GET);
            request.setExpiration(Date.from(Instant.now().plus(validFor)));
            request.setSignPrefixMode(false);
            // External model providers cannot reach the storage client's internal endpoint.
            // Choose the public host before signing so the signed Host header also matches.
            String publicHost = "%s.cos.%s.myqcloud.com".formatted(
                properties.getBucket(), properties.getRegion());
            request.putCustomRequestHeader("Host", publicHost);
            return metrics.record("PRESIGN_GET", null, 0L, () -> {
                // COS SDK 5.x builds the URL host from clientConfig even with a request endpoint override.
                java.net.URI signed = cos.generatePresignedUrl(request, true).toURI();
                return "https://" + publicHost + signed.getRawPath() + "?" + signed.getRawQuery();
            });
        } catch (Exception exception) {
            throw storageFailure("对象访问链接生成失败", exception);
        }
    }

    private CdnTypeDSigner cdnSigner() {
        if (cdnSigner == null) {
            properties.validate();
            cdnSigner = new CdnTypeDSigner(properties.getCdnDomain(), properties.getCdnTypeDKey(), properties.getCdnTypeDExpirySeconds());
        }
        return cdnSigner;
    }

    public StoredObject promoteVerifiedUpload(StoredObject source, String targetPath) {
        if (source == null || source.key() == null || source.eTag() == null
            || source.eTag().isBlank()) {
            throw new IllegalArgumentException("待固化上传对象信息不完整。");
        }
        String sourceKey = keys.objectKey(source.key());
        String targetKey = keys.objectKey(targetPath);
        if (sourceKey.equals(targetKey) || !sourceKey.startsWith("uploads/")
            || !targetKey.startsWith("materials/")) {
            throw new IllegalArgumentException("上传对象固化路径不合法。");
        }
        return copyVerifiedObject(source, targetKey, "promote_upload");
    }

    public StoredObject copyProductView(Long tenant, Long product, Long sku, String view, VerifiedMediaUpload upload) {
        String sourceKey = keys.objectKey(upload.objectKey());
        if (!sourceKey.startsWith("materials/" + tenant + "/uploads/")
            || !sourceKey.matches("materials/[0-9]+/uploads/[0-9]{6}/[^/]+/v1/original\\.[^/]+")
            || !java.util.Set.of("FRONT", "SIDE", "BACK").contains(view)) {
            throw new IllegalArgumentException("产品图片上传范围不正确。");
        }
        StoredObject source = metadata(sourceKey);
        if (source.size() != upload.size() || source.size() <= 0 || source.eTag() == null
            || !source.eTag().equals(upload.eTag()) || source.contentType() == null || !source.contentType().equals(upload.contentType())) {
            throw new IllegalArgumentException("上传图片已变更，请重新上传。");
        }
        String extension = switch (source.contentType()) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            default -> throw new IllegalArgumentException("产品图片仅支持 JPG、PNG 和 WebP。");
        };
        String key = keys.productViewOriginal(tenant, product, sku, view,
            java.util.UUID.randomUUID().toString().replace("-", ""), extension);
        return copyVerifiedObject(source, key, "copy_product_view");
    }

    public StoredObject copyCompletedUploadOriginal(StoredObject source, String targetPath) {
        if (source == null || source.key() == null || source.eTag() == null
            || source.eTag().isBlank()) {
            throw new IllegalArgumentException("Completed upload object metadata is incomplete.");
        }
        String sourceKey = keys.objectKey(source.key());
        String targetKey = keys.objectKey(targetPath);
        if (!sourceKey.matches("materials/[0-9]+(?:/[0-9]+)?/uploads/[0-9]{6}/[^/]+/v1/original\\.[^/]+")
            || !targetKey.startsWith("materials/") || !targetKey.matches(".*/original\\.[^/]+")
            || sourceKey.equals(targetKey)) {
            throw new IllegalArgumentException("Completed upload copy paths are invalid.");
        }
        return copyVerifiedObject(source, targetKey, "copy_completed_upload");
    }

    private StoredObject copyVerifiedObject(StoredObject source, String targetKey, String operation) {
        return copyVerifiedObject(source, targetKey, operation, copyProfile());
    }

    private CopyProfile copyProfile() {
        return new CopyProfile(new StoredObject.Location(properties.getBucket(), properties.getRegion()),
            properties.getStorageClass());
    }

    private record CopyProfile(StoredObject.Location location, String storageClass) { }

    private void requireCopyProfile(CopyProfile profile) {
        if (!profile.equals(copyProfile())) {
            throw storageFailure("复制期间对象存储配置已变更", new IllegalStateException("Storage profile changed."));
        }
    }

    private StoredObject copyVerifiedObject(StoredObject source, String targetKey, String operation, CopyProfile profile) {
        String bucket = profile.location().bucket();
        CopyObjectRequest request = new CopyObjectRequest(
            bucket, keys.objectKey(source.key()), bucket, targetKey
        );
        request.setStorageClass(StorageClass.fromValue(profile.storageClass()));
        request.withMatchingETagConstraint(source.eTag());
        if ("generated_video".equals(operation)) {
            ObjectMetadata metadata = new ObjectMetadata();
            metadata.setContentType("video/mp4");
            request.setNewObjectMetadata(metadata);
        }
        if (isImmutableOriginalKey(targetKey)) {
            request.putCustomRequestHeader("x-cos-forbid-overwrite", "true");
        }
        try {
            metrics.record("COPY_OBJECT", operation, source.size(), () -> {
                requireCopyProfile(profile);
                source.requireConfiguration(properties);
                if (transfers == null) {
                    cos.copyObject(request);
                } else {
                    transfers.copy(request).waitForCopyResult();
                }
                return null;
            });
            requireCopyProfile(profile);
            StoredObject promoted = metadata(targetKey, bucket);
            requireCopyProfile(profile);
            if (promoted.size() != source.size()
                || !same(promoted.contentType(), source.contentType())
                || !same(promoted.storageClass(), profile.storageClass())) {
                throw new IllegalStateException("固化对象元数据校验失败。");
            }
            return new StoredObject(promoted.key(), promoted.size(), promoted.contentType(), promoted.eTag(),
                profile.storageClass(), profile.location());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw storageFailure("上传对象固化被中断", exception);
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            if (isImmutableOriginalKey(targetKey) && isCopyConflict(exception)) {
                requireCopyProfile(profile);
                StoredObject existing = verifiedExistingCopy(source, targetKey, profile);
                requireCopyProfile(profile);
                if (existing != null) return existing;
            }
            throw storageFailure("上传对象固化失败", exception);
        }
    }

    private boolean isCopyConflict(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof CosServiceException service && service.getStatusCode() == 409) return true;
        }
        return false;
    }

    private StoredObject verifiedExistingCopy(StoredObject source, String targetKey, CopyProfile profile) {
        String bucket = profile.location().bucket();
        try {
            ObjectMetadata currentSource = metrics.record("HEAD_OBJECT", "copy_replay", 0L,
                () -> cos.getObjectMetadata(bucket, source.key()));
            ObjectMetadata target = metrics.record("HEAD_OBJECT", "copy_replay", 0L,
                () -> cos.getObjectMetadata(bucket, targetKey));
            boolean sameContent = same(currentSource.getETag(), target.getETag())
                || currentSource.getCrc64Ecma() != null && !currentSource.getCrc64Ecma().isBlank()
                    && currentSource.getCrc64Ecma().equals(target.getCrc64Ecma());
            if (!same(source.eTag(), currentSource.getETag()) || !sameContent
                || source.size() != currentSource.getContentLength() || source.size() != target.getContentLength()
                || !same(source.contentType(), currentSource.getContentType())
                || !same(source.contentType(), target.getContentType())
                || !same(profile.storageClass(), storageClass(target))
                || target.getETag() == null || target.getETag().isBlank()) {
                return null;
            }
            return new StoredObject(targetKey, target.getContentLength(), target.getContentType(),
                target.getETag(), profile.storageClass(), profile.location());
        } catch (Exception unavailable) {
            return null;
        }
    }

    private StoredObject verifyOriginal(String storagePath, long size, String contentType) {
        StoredObject verified = metadata(storagePath);
        if (verified.size() != size
            || !same(verified.contentType(), contentType)
            || !same(verified.storageClass(), properties.getStorageClass())) {
            throw new IllegalStateException("原始对象元数据校验失败。");
        }
        return verified;
    }

    static boolean isImmutableOriginalKey(String key) {
        return key != null && (key.startsWith("materials/") || key.startsWith("products/")) && !key.contains("/derived/")
            && key.matches(".*/original\\.[^/]+");
    }

    private BusinessException storageFailure(String message, Exception exception) {
        return new BusinessException(
            ErrorCode.VALIDATION_ERROR,
            message + "：" + SensitiveValueRedactor.redact(exception.getMessage())
        );
    }

    private boolean same(String left, String right) {
        return left != null && right != null && left.equalsIgnoreCase(right);
    }

    private String storageClass(ObjectMetadata metadata) {
        // COS omits the storage-class header for STANDARD objects.
        String value = metadata.getStorageClass();
        return value == null || value.isBlank() ? "STANDARD" : value;
    }
}
