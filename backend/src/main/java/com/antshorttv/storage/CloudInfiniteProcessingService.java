package com.antshorttv.storage;

import com.qcloud.cos.COS;
import com.qcloud.cos.model.CopyObjectRequest;
import com.qcloud.cos.model.ObjectMetadata;
import com.qcloud.cos.model.StorageClass;
import com.qcloud.cos.model.ciModel.common.MediaInputObject;
import com.qcloud.cos.model.ciModel.common.MediaOutputObject;
import com.qcloud.cos.model.ciModel.job.MediaJobObject;
import com.qcloud.cos.model.ciModel.job.MediaJobOperation;
import com.qcloud.cos.model.ciModel.job.MediaJobResponse;
import com.qcloud.cos.model.ciModel.job.MediaJobsRequest;
import com.qcloud.cos.model.ciModel.job.MediaPicProcessTemplateObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class CloudInfiniteProcessingService {
    private final COS cos;
    private final ObjectStorageProperties properties;
    private final ObjectStorageKeyFactory keys;
    private final MediaProcessingJobCoordinator coordinator;
    private final ImageDisplayRenditionPlanner imageRenditions;

    public CloudInfiniteProcessingService(
        COS cos,
        ObjectStorageProperties properties,
        ObjectStorageKeyFactory keys,
        MediaProcessingJobCoordinator coordinator,
        ImageDisplayRenditionPlanner imageRenditions
    ) {
        this.cos = cos;
        this.properties = properties;
        this.keys = keys;
        this.coordinator = coordinator;
        this.imageRenditions = imageRenditions;
    }

    public SubmittedMediaProcessingJob submitImageDisplay(SubmitImageDisplayJob command) {
        return submitImage(command, false);
    }

    public SubmittedMediaProcessingJob submitImageThumbnail(SubmitImageDisplayJob command) {
        return submitImage(command, true);
    }

    private SubmittedMediaProcessingJob submitImage(SubmitImageDisplayJob command, boolean thumbnail) {
        if (command == null || command.identity() == null || blank(command.inputKey())
            || blank(command.sourceMimeType()) || blank(command.storageClass())
            || blank(command.correlationData())) {
            throw new IllegalArgumentException("万象图片展示任务参数不完整。");
        }
        String bucket = properties.getBucket();
        String region = properties.getRegion();
        String profile = ObjectStorageProperties.profileIdentity(bucket, region);
        String inputKey = keys.objectKey(command.inputKey());
        ImageDisplayRenditionPlan plan = thumbnail ? imageRenditions.thumbnail(inputKey)
            : imageRenditions.plan(inputKey, command.sourceMimeType());
        String renditionType = thumbnail ? "LIST_THUMBNAIL" : "DISPLAY_IMAGE_SLIM";
        SubmitImageDisplayJob normalized = new SubmitImageDisplayJob(
            command.identity(), inputKey, command.sourceMimeType(), command.storageClass(),
            command.correlationData()
        );
        String token = token(plan.objectKey(), renditionType);
        PreparedMediaProcessingJob prepared = coordinator.prepareImageDisplay(
            normalized, plan, hash(token), renditionType
        );
        if (!prepared.shouldSubmit()) return prepared.current();

        try {
            if (!profile.equals(properties.profileIdentity())) {
                throw new IllegalStateException("Image processing storage configuration changed after preparation.");
            }
            // A retried legacy job must use the token matching its persisted hash.
            token = new CiCallbackTokens(properties).forRetry(
                plan.objectKey(), renditionType, prepared.callbackTokenHash());
            MediaJobObject detail = submitToTencent(prepared.command(), token, bucket, region);
            return coordinator.finalizeSubmission(prepared, detail);
        } catch (RuntimeException exception) {
            coordinator.failSubmission(
                prepared, SensitiveValueRedactor.redact(exception.getMessage())
            );
            throw exception;
        }
    }

    public void handleCallback(String token, TencentCiTaskCallback callback) {
        String bucket = properties.getBucket();
        String region = properties.getRegion();
        String profile = ObjectStorageProperties.profileIdentity(bucket, region);
        String storageClass = properties.getStorageClass();
        String tokenHash = hash(token);
        if (coordinator.requiresOutputVerification(tokenHash, callback)) {
            callback = verifyOutput(callback, bucket, profile, storageClass);
        }
        coordinator.handleCallback(tokenHash, callback);
    }

    private TencentCiTaskCallback verifyOutput(TencentCiTaskCallback callback, String bucket,
        String profile, String targetStorageClass) {
        requireCallbackProfile(profile);
        TencentCiJobDetail detail = callback.jobsDetail().get(0);
        TencentCiOperation operation = detail.operation();
        TencentCiProcessResult result = operation.picProcessResult().processResult();
        String key = keys.objectKey(operation.output().object());
        String mimeType = "jpg".equalsIgnoreCase(result.format()) || "jpeg".equalsIgnoreCase(result.format())
            ? "image/jpeg" : "image/" + result.format().toLowerCase(java.util.Locale.ROOT);
        ObjectMetadata metadata = cos.getObjectMetadata(bucket, key);
        verifyMetadata(metadata, result.size(), mimeType);
        String eTag = metadata.getETag();
        if (!blank(result.eTag()) && !eTag.equals(result.eTag())) {
            throw new IllegalStateException("万象回调 ETag 与派生对象不匹配。");
        }
        requireCallbackProfile(profile);
        if (!targetStorageClass.equals(storageClass(metadata))) {
            CopyObjectRequest copy = new CopyObjectRequest(bucket, key, bucket, key);
            copy.setMatchingETagConstraints(List.of(eTag));
            copy.setStorageClass(StorageClass.fromValue(targetStorageClass));
            cos.copyObject(copy);
            metadata = cos.getObjectMetadata(bucket, key);
            verifyMetadata(metadata, result.size(), mimeType);
            if (!eTag.equals(metadata.getETag()) || !targetStorageClass.equals(storageClass(metadata))) {
                throw new IllegalStateException("万象派生对象存储类型或内容校验失败。");
            }
        }
        requireCallbackProfile(profile);
        TencentCiProcessResult verified = new TencentCiProcessResult(
            result.size(), result.width(), result.height(), metadata.getETag(), result.format()
        );
        return new TencentCiTaskCallback(callback.eventName(), List.of(new TencentCiJobDetail(
            detail.code(), detail.message(), detail.jobId(), detail.state(), detail.input(),
            new TencentCiOperation(operation.output(), operation.userData(), List.of(new TencentCiPicProcessResult(verified)))
        )));
    }

    private void requireCallbackProfile(String profile) {
        if (!profile.equals(properties.profileIdentity())) {
            throw new IllegalStateException("万象输出核验期间存储配置已变化，禁止复制旧对象键。");
        }
    }

    private String storageClass(ObjectMetadata metadata) {
        // COS omits this header for STANDARD objects, including CI-derived images.
        return blank(metadata.getStorageClass()) ? "STANDARD" : metadata.getStorageClass();
    }

    private void verifyMetadata(ObjectMetadata metadata, long size, String mimeType) {
        if (metadata == null || metadata.getContentLength() != size || blank(metadata.getETag())
            || !mimeType.equalsIgnoreCase(metadata.getContentType())) {
            throw new IllegalStateException("万象派生对象元数据校验失败。");
        }
    }

    public void retireImage(MediaObjectIdentity identity) {
        coordinator.retireImage(identity);
    }

    private MediaJobObject submitToTencent(SubmitMediaProcessingJob command, String token, String bucket, String region) {
        MediaInputObject input = new MediaInputObject();
        input.setObject(command.inputKey());
        MediaOutputObject output = new MediaOutputObject();
        output.setBucket(bucket);
        output.setRegion(region);
        output.setObject(command.outputKey());
        MediaPicProcessTemplateObject process = new MediaPicProcessTemplateObject();
        process.setIsPicInfo("true");
        process.setProcessRule(command.processRule());
        MediaJobOperation operation = new MediaJobOperation();
        operation.setPicProcess(process);
        operation.setOutput(output);
        operation.setUserData(command.correlationData());
        MediaJobsRequest request = new MediaJobsRequest();
        request.setBucketName(bucket);
        request.setTag("PicProcess");
        request.setInput(input);
        request.setOperation(operation);
        request.setCallBack(callbackBase() + "/" + token);
        request.setCallBackFormat("JSON");
        request.setCallBackType("Url");
        MediaJobResponse response = cos.createPicProcessJob(request);
        return response == null ? null : response.getJobsDetail();
    }

    private String callbackBase() {
        String value = properties.getCiCallbackUrl();
        if (blank(value)) throw new IllegalStateException("object-storage.ci-callback-url 未配置。");
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private String token(String outputKey, String operation) {
        return new CiCallbackTokens(properties).issue(outputKey, operation);
    }

    static String hash(String value) {
        if (blank(value)) return "";
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("无法计算回调令牌摘要。", exception);
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
