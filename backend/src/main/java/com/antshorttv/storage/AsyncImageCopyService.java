package com.antshorttv.storage;

import com.antshorttv.ai.AsyncImageSource;
import com.qcloud.cos.COS;
import com.qcloud.cos.exception.CosServiceException;
import com.qcloud.cos.model.CopyObjectRequest;
import com.qcloud.cos.model.ObjectMetadata;
import com.qcloud.cos.model.StorageClass;
import org.springframework.stereotype.Service;

/** Copies verified gateway output without downloading and uploading the original image. */
@Service
public class AsyncImageCopyService {
    private final COS cos;
    private final ObjectStorageProperties properties;
    private final ObjectStorageKeyFactory keys;
    public AsyncImageCopyService(COS cos, ObjectStorageProperties properties, ObjectStorageKeyFactory keys) {
        this.cos=cos; this.properties=properties; this.keys=keys;
    }

    public StoredObject copy(AsyncImageSource source, String url, String taskId, int index, String targetPath) {
        if (!source.region().equals(properties.getRegion())) throw new IllegalArgumentException("源桶与业务桶必须位于相同地域。");
        String sourceKey=source.key(url,taskId,index);
        String target=keys.objectKey(targetPath);
        if (!target.startsWith("materials/") || !target.matches(".+/original\\.(png|jpg|jpeg|webp)$")
            || source.bucket().equals(properties.getBucket()) && sourceKey.equals(target))
            throw new IllegalArgumentException("复制目标必须是独立业务原图路径。");
        String extension=sourceKey.substring(sourceKey.lastIndexOf('.')+1);
        String mime="image/"+(extension.equals("jpg")?"jpeg":extension);
        ObjectMetadata original=cos.getObjectMetadata(source.bucket(),sourceKey);
        if (original.getContentLength()<=0 || original.getContentLength()>64L*1024*1024
            || !mime.equalsIgnoreCase(original.getContentType()) || original.getETag()==null || original.getETag().isBlank())
            throw new IllegalStateException("源图片大小、格式或 ETag 无效。");
        CopyObjectRequest request=new CopyObjectRequest(source.bucket(),sourceKey,properties.getBucket(),target);
        request.withMatchingETagConstraint(original.getETag());
        request.setStorageClass(StorageClass.fromValue(properties.getStorageClass()));
        request.putCustomRequestHeader("x-cos-forbid-overwrite","true");
        try { cos.copyObject(request); }
        catch (CosServiceException exception) {
            // A conflict is a replay only after verifying actual content identity below.
            if (exception.getStatusCode()!=409) throw exception;
        }
        ObjectMetadata stored=cos.getObjectMetadata(properties.getBucket(),target);
        String storageClass=stored.getStorageClass()==null || stored.getStorageClass().isBlank()?"STANDARD":stored.getStorageClass();
        boolean sameContent=original.getETag().equals(stored.getETag())
            || original.getCrc64Ecma()!=null && !original.getCrc64Ecma().isBlank() && original.getCrc64Ecma().equals(stored.getCrc64Ecma());
        if (!sameContent || original.getContentLength()!=stored.getContentLength()
            || !mime.equalsIgnoreCase(stored.getContentType()) || !properties.getStorageClass().equals(storageClass)
            || stored.getETag()==null || stored.getETag().isBlank()) throw new IllegalStateException("复制目标内容或元数据不匹配。");
        return new StoredObject(target,stored.getContentLength(),stored.getContentType(),stored.getETag(),storageClass);
    }
}
