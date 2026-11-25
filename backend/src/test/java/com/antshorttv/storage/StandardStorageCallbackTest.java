package com.antshorttv.storage;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.qcloud.cos.COS;
import com.qcloud.cos.model.ObjectMetadata;
import com.qcloud.cos.model.CopyObjectRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class StandardStorageCallbackTest {
    @ParameterizedTest @NullAndEmptySource @ValueSource(strings = {"STANDARD", " "})
    void acceptsStandardOutputWithoutCopyingOrLosingMetadataValidation(String storageClass) {
        COS cos = mock(COS.class);
        MediaProcessingJobCoordinator coordinator = mock(MediaProcessingJobCoordinator.class);
        ObjectStorageProperties properties = new ObjectStorageProperties();
        properties.setBucket("bucket");
        properties.setStorageClass("STANDARD");
        ObjectStorageKeyFactory keys = new ObjectStorageKeyFactory();
        var service = new CloudInfiniteProcessingService(cos, properties, keys, coordinator,
            new ImageDisplayRenditionPlanner(keys));
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(123);
        metadata.setContentType("image/png");
        metadata.setHeader("ETag", "etag");
        if (storageClass != null) metadata.setHeader("x-cos-storage-class", storageClass);
        when(cos.getObjectMetadata(anyString(), anyString())).thenReturn(metadata);
        when(coordinator.requiresOutputVerification(anyString(), any())).thenReturn(true);
        var callback = TencentCiTaskCallback.success("job", "materials/1/original.png",
            "materials/1/derived/display.png", "correlation", 123, 30, 20, "", "PNG");
        service.handleCallback("token", callback);
        verify(cos, never()).copyObject(any(CopyObjectRequest.class));
        verify(coordinator).handleCallback(anyString(), argThat(c ->
            "etag".equals(c.jobsDetail().get(0).operation().picProcessResult().processResult().eTag())));
        metadata.setContentLength(124);
        assertThatThrownBy(() -> service.handleCallback("token", callback)).isInstanceOf(IllegalStateException.class);
    }
}
