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
    private final AsyncImageCopyEvidenceStore evidence;
    public AsyncImageCopyService(COS cos,ObjectStorageProperties properties,ObjectStorageKeyFactory keys,AsyncImageCopyEvidenceStore evidence) {
        this.cos=cos;this.properties=properties;this.keys=keys;this.evidence=evidence;
    }

    public StoredObject copy(AsyncImageCopyEvidenceStore.CopyOwner owner,AsyncImageSource source,
        String url,String taskId,String targetPath) {
        String sourceKey=source.key(url,taskId,owner.outputIndex());
        var intent=new AsyncImageCopyEvidenceStore.CopyIntent(owner,taskId,source.bucket(),source.region(),sourceKey,
            properties.getBucket(),properties.getRegion(),keys.objectKey(targetPath),properties.getStorageClass());
        var prior=evidence.find(owner);
        if(prior!=null) {
            if(!prior.intent().equals(intent))throw new IllegalStateException("Copy source or storage configuration changed.");
            try {return verifiedTarget(prior);}
            catch(CosServiceException absent) {
                if(absent.getStatusCode()!=404||!"NoSuchKey".equals(absent.getErrorCode())||!"PREPARED".equals(prior.status()))throw absent;
            }
        }
        if(!intent.sourceRegion().equals(intent.targetRegion()))throw new IllegalArgumentException("源桶与业务桶必须位于相同地域。");
        requireConfiguration(intent);
        ObjectMetadata original=cos.getObjectMetadata(intent.sourceBucket(),intent.sourceKey());
        var sourceEvidence=new AsyncImageCopyEvidenceStore.SourceEvidence(original.getETag(),original.getCrc64Ecma(),
            original.getContentLength(),original.getContentType());
        requireConfiguration(intent);
        var prepared=evidence.prepare(intent,sourceEvidence);
        CopyObjectRequest request=new CopyObjectRequest(intent.sourceBucket(),intent.sourceKey(),intent.targetBucket(),intent.targetKey());
        request.withMatchingETagConstraint(prepared.source().etag());
        request.setStorageClass(StorageClass.fromValue(intent.storageClass()));
        request.putCustomRequestHeader("x-cos-forbid-overwrite","true");
        requireConfiguration(intent);
        if(!evidence.declareDispatch(prepared))return verifiedTarget(prepared);
        requireConfiguration(intent);
        try {cos.copyObject(request);}
        catch(com.qcloud.cos.exception.CosClientException uncertain) {
            try {return verifiedTarget(prepared);}
            catch(RuntimeException unresolved) {uncertain.addSuppressed(unresolved);throw uncertain;}
        }
        return verifiedTarget(prepared);
    }

    private StoredObject verifiedTarget(AsyncImageCopyEvidenceStore.CopyEvidence expected) {
        var intent=expected.intent();var source=expected.source();
        requireConfiguration(intent);
        ObjectMetadata stored=cos.getObjectMetadata(intent.targetBucket(),intent.targetKey());
        requireConfiguration(intent);
        String storageClass=stored.getStorageClass()==null||stored.getStorageClass().isBlank()?"STANDARD":stored.getStorageClass();
        boolean sameContent=source.etag().equals(stored.getETag())
            ||source.crc64()!=null&&!source.crc64().isBlank()&&source.crc64().equals(stored.getCrc64Ecma());
        if(!sameContent||source.size()!=stored.getContentLength()||!source.mime().equalsIgnoreCase(stored.getContentType())
            ||!intent.storageClass().equals(storageClass)||stored.getETag()==null||stored.getETag().isBlank())
            throw new IllegalStateException("Copied image does not match the recorded content and metadata.");
        evidence.verified(expected);
        requireConfiguration(intent);
        return new StoredObject(intent.targetKey(),stored.getContentLength(),stored.getContentType(),stored.getETag(),storageClass,
            new StoredObject.Location(intent.targetBucket(),intent.targetRegion()));
    }

    private void requireConfiguration(AsyncImageCopyEvidenceStore.CopyIntent intent) {
        if(!java.util.Objects.equals(intent.targetBucket(),properties.getBucket())
            ||!java.util.Objects.equals(intent.targetRegion(),properties.getRegion())
            ||!java.util.Objects.equals(intent.storageClass(),properties.getStorageClass()))
            throw new IllegalStateException("Copy storage configuration changed.");
    }

}
