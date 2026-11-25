package com.antshorttv.aiimage;

import com.antshorttv.ai.AsyncImageSource;
import com.antshorttv.storage.*;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Service;

/** Reuses the existing rendition pipeline after a server-side COS original copy. */
@Service
public class AsyncImageStorage {
    private final AsyncImageCopyService copies;
    private final ObjectStorageService storage;
    private final ObjectStorageKeyFactory keys;
    private final ImageDisplayRenditionService renditions;
    public AsyncImageStorage(AsyncImageCopyService copies,ObjectStorageService storage,
        ObjectStorageKeyFactory keys,ImageDisplayRenditionService renditions) {
        this.copies=copies;this.storage=storage;this.keys=keys;this.renditions=renditions;
    }

    public String referenceUrl(AiImageResultEntity result) {
        return storage.modelAccessUrl(result.getStoragePath(),java.time.Duration.ofHours(1));
    }

    public StoredImage store(AiImageTaskEntity task,Long resultId,int index,
        AsyncImageSource source,String taskId,String url) {
        String sourceKey=source.key(url,taskId,index);
        String extension=sourceKey.substring(sourceKey.lastIndexOf('.')+1);
        // Task creation date keeps the original key stable across month boundaries and retries.
        String key=keys.projectOriginal(task.getTenantId(),task.getProjectId(),"images",resultId,
            "task-%d-%d".formatted(task.getId(),index+1),task.getCreatedAt().toLocalDate(),extension);
        StoredObject copied=copies.copy(source,url,taskId,index,key);
        try(var stream=storage.resource(key).getInputStream();var input=ImageIO.createImageInputStream(stream)) {
            var readers=ImageIO.getImageReaders(input);
            if(!readers.hasNext()) throw new IllegalStateException("复制后的图片无法解码。");
            var reader=readers.next();
            try {
                reader.setInput(input);
                int width=reader.getWidth(0),height=reader.getHeight(0);
                var display=renditions.registerOriginalAndSubmit(new MediaObjectIdentity(task.getTenantId(),
                    task.getProjectId(),"AI_IMAGE_RESULT",resultId,"result-"+resultId),copied,width,height,"ai-image-result:"+resultId);
                return new StoredImage(copied.key(),display.displayKey(),display.displayKey(),copied.contentType(),width,height,copied.size());
            } finally { reader.dispose(); }
        } catch(RuntimeException failure) { throw failure; }
        catch(Exception failure) { throw new IllegalStateException("异步图片登记失败。",failure); }
    }
}
