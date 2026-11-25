package com.antshorttv.storage;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.antshorttv.ai.AsyncImageSource;
import com.qcloud.cos.COS;
import com.qcloud.cos.exception.CosServiceException;
import com.qcloud.cos.model.ObjectMetadata;
import com.qcloud.cos.model.CopyObjectRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AsyncImageCopyServiceTest {
    final COS cos = mock(COS.class);
    final ObjectStorageProperties properties = new ObjectStorageProperties();
    final String id = "imgtask_0123456789abcdef0123456789abcdef";
    final String bucket = "jvzhichuang-1300885142";
    final String target = "materials/1/2/images/202611/99/task-9-1/original.png";
    final AsyncImageSource source = new AsyncImageSource(bucket,"ap-guangzhou","images/");
    final String url = "https://"+bucket+".cos.ap-guangzhou.myqcloud.com/images/"+id+"-0.png";
    AsyncImageCopyService service() {
        properties.setBucket(bucket); properties.setRegion("ap-guangzhou"); properties.setStorageClass("STANDARD");
        return new AsyncImageCopyService(cos,properties,new ObjectStorageKeyFactory());
    }
    ObjectMetadata metadata(String etag) {
        var m=new ObjectMetadata(); m.setContentLength(123);m.setContentType("image/png");m.setHeader("ETag",etag);return m;
    }
    @Test void copiesWithinSameBucketAndAcceptsMissingStandardHeader() {
        when(cos.getObjectMetadata(anyString(),anyString())).thenReturn(metadata("same"));
        assertThat(service().copy(source,url,id,0,target).size()).isEqualTo(123);
        var captured=ArgumentCaptor.forClass(CopyObjectRequest.class);verify(cos).copyObject(captured.capture());
        assertThat(captured.getValue().getSourceBucketName()).isEqualTo(bucket);
        assertThat(captured.getValue().getDestinationBucketName()).isEqualTo(bucket);
        assertThat(captured.getValue().getMatchingETagConstraints()).containsExactly("same");
    }
    @Test void conflictingDifferentContentCannotBeReused() {
        when(cos.getObjectMetadata(bucket,"images/"+id+"-0.png")).thenReturn(metadata("source"));
        when(cos.getObjectMetadata(bucket,target)).thenReturn(metadata("different"));
        CosServiceException conflict=new CosServiceException("exists");conflict.setStatusCode(409);
        when(cos.copyObject(any(CopyObjectRequest.class))).thenThrow(conflict);
        assertThatThrownBy(()->service().copy(source,url,id,0,target)).isInstanceOf(IllegalStateException.class);
    }
    @Test void validatesSourceBeforeCopy() {
        var invalid=metadata("source");invalid.setContentLength(0);
        when(cos.getObjectMetadata(anyString(),anyString())).thenReturn(invalid);
        assertThatThrownBy(()->service().copy(source,url,id,0,target)).isInstanceOf(IllegalStateException.class);
        verify(cos,never()).copyObject(any(CopyObjectRequest.class));
    }
}
