package com.antshorttv.aiimage;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.antshorttv.ai.*;
import com.antshorttv.storage.*;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

class AsyncImageStorageTest {
    @Test void registersCopiedOriginalUsingActualDimensionsWithoutUpload() throws Exception {
        var copy=mock(AsyncImageCopyService.class);
        var storage=mock(ObjectStorageService.class);
        var renditions=mock(ImageDisplayRenditionService.class);
        var service=new AsyncImageStorage(copy,storage,new ObjectStorageKeyFactory(),renditions);
        var task=new AiImageTaskEntity(); task.setId(4L);task.setTenantId(1L);task.setProjectId(2L);
        task.setCreatedAt(java.time.LocalDateTime.of(2026,11,25,1,0));
        var bytes=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(4,3,BufferedImage.TYPE_INT_RGB),"png",bytes);
        String key="materials/1/2/images/202611/5/task-4-1/original.png";
        var stored=new StoredObject(key,(long)bytes.size(),"image/png","etag","STANDARD");
        when(copy.copy(any(),anyString(),anyString(),eq(0),eq(key))).thenReturn(stored);
        when(storage.resource(key)).thenReturn(new ByteArrayResource(bytes.toByteArray()));
        when(renditions.registerOriginalAndSubmit(any(),eq(stored),eq(4),eq(3),anyString()))
            .thenReturn(mock(RegisteredImageDisplay.class));
        var source=new AsyncImageSource("source-123","ap-guangzhou","images/");
        String id="imgtask_0123456789abcdef0123456789abcdef";
        var result=service.store(task,5L,0,source,id,"https://source-123.cos.ap-guangzhou.myqcloud.com/images/"+id+"-0.png");
        assertThat(result.width()).isEqualTo(4);assertThat(result.height()).isEqualTo(3);
        assertThat(result.storagePath()).isEqualTo(key);
        verify(storage,never()).uploadOriginal(anyString(),any(byte[].class),anyString());
    }
}
