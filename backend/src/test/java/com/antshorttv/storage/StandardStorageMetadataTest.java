package com.antshorttv.storage;

import com.qcloud.cos.COS;
import com.qcloud.cos.model.ObjectMetadata;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class StandardStorageMetadataTest {
    @Test
    void acceptsStandardOriginalWhenCosOmitsStorageClassHeader() {
        COS cos = mock(COS.class);
        when(cos.putObject(any(com.qcloud.cos.model.PutObjectRequest.class)))
            .thenReturn(new com.qcloud.cos.model.PutObjectResult());
        ObjectStorageProperties properties = new ObjectStorageProperties();
        properties.setBucket("test-bucket");
        properties.setStorageClass("STANDARD");
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(3);
        metadata.setContentType("image/png");
        when(cos.getObjectMetadata(anyString(), anyString())).thenReturn(metadata);
        ObjectStorageService service = new ObjectStorageService(properties, cos,
            new ObjectStorageKeyFactory(), new CosStorageMetrics(new SimpleMeterRegistry()));
        assertThat(service.uploadOriginal("materials/1/2/images/202611/1/v1/original.png",
            new byte[] {1, 2, 3}, "image/png").storageClass()).isEqualTo("STANDARD");
    }
}
