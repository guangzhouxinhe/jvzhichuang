package com.antshorttv.freecreation;

import com.antshorttv.common.*;
import com.antshorttv.execution.*;
import com.antshorttv.security.TenantContext;
import com.antshorttv.storage.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.qcloud.cos.COS;
import com.qcloud.cos.model.ciModel.mediaInfo.MediaInfoRequest;
import com.qcloud.cos.model.ciModel.common.MediaInputObject;
import java.io.*;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Accepts verified uploads, visible free creation media, or authorized project images. */
@Service
public class FreeCreationMediaService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.project.ProjectMediaReferenceGuard projectMediaReferences;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.avatar.ArkImageSourceIdentity imageSources;
    @org.springframework.beans.factory.annotation.Autowired
    private com.fasterxml.jackson.databind.ObjectMapper json;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.ai.AsyncImageCoordinator asyncImages;
    @org.springframework.beans.factory.annotation.Autowired
    private AsyncImageCopyService asyncCopies;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.ai.AsyncImageStorageRecoveryService storageRecovery;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.ai.VideoQueryRecoveryService videoQueryRecovery;
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(FreeCreationMediaService.class);
    private final FreeCreationMediaMapper media;
    private final FreeCreationMapper creations;
    private final ProjectImageReferenceService projectImages;
    private final MediaUploadSessionService uploads;
    private final ObjectStorageService storage;
    private final ObjectStorageKeyFactory keys;
    private final ImageDisplayRenditionService images;
    private final CloudInfiniteVideoCoverService covers;
    private final MediaDeliveryGrantService grants;
    private final COS cos;
    private final ObjectStorageProperties properties;
    private final JdbcTemplate jdbc;
    private final AiExecutionService executions;
    private final org.springframework.transaction.support.TransactionTemplate transactions;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    // Completed uploads are promoted to immutable original keys. Cache metadata, never authorization or prices.
    private record UploadIdentity(Long tenant, String key, String etag, String type, long size) {}
    private record Metadata(Integer width,Integer height,BigDecimal duration,BigDecimal fps,String format,long loadedAt) {}
    private final Map<UploadIdentity,Metadata> uploadMetadata=Collections.synchronizedMap(
        new LinkedHashMap<UploadIdentity,Metadata>(32,0.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<UploadIdentity,Metadata> eldest) {return size()>256;}
        });
    private final Object[] probeLocks=java.util.stream.IntStream.range(0,32).mapToObj(ignored->new Object()).toArray();

    public FreeCreationMediaService(FreeCreationMediaMapper media, FreeCreationMapper creations,
        MediaUploadSessionService uploads, ObjectStorageService storage, ObjectStorageKeyFactory keys,
        ImageDisplayRenditionService images, MediaDeliveryGrantService grants, COS cos,
        ObjectStorageProperties properties, JdbcTemplate jdbc, CloudInfiniteVideoCoverService covers,
        AiExecutionService executions,org.springframework.transaction.PlatformTransactionManager transactionManager,
        ProjectImageReferenceService projectImages) {
        this.projectImages=projectImages;
        this.media=media; this.creations=creations; this.uploads=uploads; this.storage=storage;
        this.executions=executions;this.transactions=new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        this.covers=covers; this.keys=keys; this.images=images; this.grants=grants; this.cos=cos; this.properties=properties; this.jdbc=jdbc;
    }

    public FreeCreationMediaEntity reference(TenantContext context, FreeCreationRequest.Reference request) {
        return reference(context, request, true);
    }

    /** Image pricing uses reference count, not pixel dimensions. Ownership and completed-upload checks still run. */
    public FreeCreationMediaEntity referenceForImageEstimate(TenantContext context, FreeCreationRequest.Reference request) {
        if (!"IMAGE".equals(request.kind())) throw invalid("图片生成仅支持图片参考素材。");
        return reference(context, request, false);
    }

    private FreeCreationMediaEntity reference(TenantContext context, FreeCreationRequest.Reference request, boolean inspectMetadata) {
        if(request.canvasAssetId()!=null) {
            if(request.uploadSessionToken()!=null || request.referenceId()!=null || request.projectImage()!=null)
                throw invalid("请指定唯一素材来源");
            var asset=jdbc.queryForList("""
                select a.upload_token,a.output_media_id,a.name,a.object_key,a.content_type,a.verified_size,a.etag
                from free_canvas_asset a join free_canvas_project p on p.id=a.canvas_id
                where a.id=? and a.kind=? and p.owner_id=? and p.tenant_id=?
                """,request.canvasAssetId(),request.kind(),context.userId(),context.tenantId())
                .stream().findFirst().orElseThrow(()->invalid("画布素材不可用"));
            // The verified original outlives the short-lived browser upload authorization.
            if(asset.get("verified_size") instanceof Number size) {
                var file=new VerifiedMediaUpload((String)asset.get("upload_token"),(String)asset.get("object_key"),
                    (String)asset.get("content_type"),size.longValue(),(String)asset.get("etag"));
                var pinned=new FreeCreationMediaEntity();
                pinned.tenantId=context.tenantId(); pinned.kind=request.kind(); pinned.fileName=(String)asset.get("name");
                pinned.objectKey=file.objectKey(); pinned.mimeType=file.contentType(); pinned.fileSize=file.size();
                pinned.format=format(pinned.mimeType); pinned.role="REFERENCE"; pinned.createdAt=LocalDateTime.now();
                if(inspectMetadata) probeUpload(pinned,file);
                return pinned;
            }
            return reference(context,new FreeCreationRequest.Reference(request.kind(),(String)asset.get("upload_token"),
                (Long)asset.get("output_media_id")),inspectMetadata);
        }
        boolean token=request.uploadSessionToken()!=null && !request.uploadSessionToken().isBlank();
        int sources=(token?1:0)+(request.referenceId()!=null?1:0)+(request.projectImage()!=null?1:0);
        if (sources!=1) throw invalid("参考素材必须指定上传会话、已授权素材或项目图片之一。");
        if (request.projectImage()!=null && !"IMAGE".equals(request.kind()))
            throw invalid("项目图片仅可用作图片参考素材。");
        FreeCreationMediaEntity result;
        if (request.projectImage()!=null) {
            result=projectImages.resolve(context,request.projectImage());
            if (inspectMetadata && (result.width==null || result.height==null || result.width<=0 || result.height<=0)) probe(result);
        } else if (token) {
            VerifiedMediaUpload verified;
            try { verified=uploads.requireCompleted(context.userId(),context.tenantId(),null,request.uploadSessionToken()); }
            catch (IllegalArgumentException ex) { throw invalid("参考素材上传会话不可用或不属于当前用户及团队。"); }
            if (!verified.contentType().toUpperCase(Locale.ROOT).startsWith(request.kind()+"/"))
                throw invalid("参考素材类型与已验证文件不一致。");
            result=new FreeCreationMediaEntity(); result.tenantId=context.tenantId(); result.kind=request.kind();
            result.objectKey=verified.objectKey(); result.mimeType=verified.contentType(); result.fileSize=verified.size();
            if (inspectMetadata) result.fileName=jdbc.queryForObject("select file_name from media_upload_session where session_token=?",String.class,request.uploadSessionToken());
            result.format=format(result.mimeType);
            if (inspectMetadata) probeUpload(result,verified);
        } else {
            result=media.selectById(request.referenceId());
            FreeCreationEntity owner=result==null?null:creations.selectById(result.creationId);
            if (result==null || owner==null || !context.tenantId().equals(owner.tenantId) || !owner.visibleTo(context.userId())
                || !context.tenantId().equals(result.tenantId) || !request.kind().equals(result.kind))
                throw new BusinessException(ErrorCode.NOT_FOUND,"参考素材不存在。");
            if ("OUTPUT".equals(result.role)) {
                String state=jdbc.queryForObject("select status from ai_execution_task where id=?",String.class,owner.executionId);
                if (!"SUCCEEDED".equals(state)) throw invalid("仅已完成作品可用作参考素材。");
            }
            // MyBatis may return the same instance again in this read transaction.
            result=copyReference(result);
            try {
                if ("IMAGE".equals(result.kind) && "OUTPUT".equals(result.role) && imageSources!=null) {
                    var source=imageSources.resolve(result.tenantId,null,"FREE_CREATION:"+result.creationId,result.objectKey,"IMAGE_REFERENCE");
                    if(source.isPresent()) {
                        result.sourceCreationId=result.creationId;
                        result.sourceDescriptorJson=json.valueToTree(source.get()).toString();
                    }
                }
                requireReferenceSource(result);
            } catch (IllegalArgumentException | IllegalStateException changed) {
                throw invalid("参考图片来源或存储配置已变化，请重新选择素材。");
            }
        }
        if (inspectMetadata && "OUTPUT".equals(result.role) && "IMAGE".equals(result.kind)) {
            var display=images.display(identity(result));
            result.thumbnailKey=display!=null && "READY".equals(display.status())?display.objectKey():result.objectKey;
        }
        result.id=null; result.creationId=null; result.role="REFERENCE"; result.createdAt=LocalDateTime.now();
        return result;
    }

    private static FreeCreationMediaEntity copyReference(FreeCreationMediaEntity source) {
        var copy=new FreeCreationMediaEntity();
        copy.id=source.id;copy.tenantId=source.tenantId;copy.creationId=source.creationId;copy.role=source.role;copy.position=source.position;
        copy.kind=source.kind;copy.fileName=source.fileName;copy.objectKey=source.objectKey;copy.thumbnailKey=source.thumbnailKey;
        copy.sourceCreationId=source.sourceCreationId;copy.sourceDescriptorJson=source.sourceDescriptorJson;
        copy.mimeType=source.mimeType;copy.format=source.format;copy.fileSize=source.fileSize;
        copy.width=source.width;copy.height=source.height;copy.durationSeconds=source.durationSeconds;copy.fps=source.fps;
        return copy;
    }

    void requireReferenceSource(FreeCreationMediaEntity item) {
        if(item.sourceCreationId==null && item.sourceDescriptorJson==null)return;
        if(imageSources==null || item.sourceCreationId==null || item.sourceDescriptorJson==null || !"IMAGE".equals(item.kind)
            || jdbc.queryForObject("select count(*) from free_creation_media m join free_creation f on f.id=m.creation_id and f.tenant_id=m.tenant_id join ai_execution_task e on e.id=f.execution_id and e.tenant_id=f.tenant_id where m.tenant_id=? and m.creation_id=? and m.role='OUTPUT' and m.kind='IMAGE' and m.object_key=? and e.status='SUCCEEDED'",
                Long.class,item.tenantId,item.sourceCreationId,item.objectKey)!=1L)
            throw new com.antshorttv.avatar.ArkImageSourceIdentity.SourceChanged();
        imageSources.requireCurrent(item.tenantId,null,"FREE_CREATION:"+item.sourceCreationId,item.objectKey,item.sourceDescriptorJson);
        imageSources.requireDescriptor(item.tenantId,null,item.objectKey,item.sourceDescriptorJson);
    }

    private void probe(FreeCreationMediaEntity item) {
        try {
            if ("IMAGE".equals(item.kind)) {
                try (var stream=storage.resource(item.objectKey).getInputStream(); var input=ImageIO.createImageInputStream(stream)) {
                    var readers=ImageIO.getImageReaders(input);
                    if (!readers.hasNext()) throw invalid("参考图片格式无法识别。");
                    var reader=readers.next();
                    try { reader.setInput(input); item.width=reader.getWidth(0); item.height=reader.getHeight(0);
                        String actual=reader.getFormatName().toLowerCase(Locale.ROOT);
                        if("jpg".equals(actual)) actual="jpeg";
                        if(!actual.equals(item.format)) throw invalid("参考图片实际格式与上传类型不一致。");
                        item.format=actual;
                    }
                    finally { reader.dispose(); }
                }
            } else {
                MediaInfoRequest request=new MediaInfoRequest(); request.setBucketName(properties.getBucket());
                MediaInputObject input=new MediaInputObject(); input.setObject(item.objectKey); request.setInput(input);
                var info=cos.generateMediainfo(request).getMediaInfo();
                if ("VIDEO".equals(item.kind)) {
                    var video=info.getStream().getMediaInfoVideoList().get(0);
                    item.width=Integer.valueOf(video.getWidth()); item.height=Integer.valueOf(video.getHeight());
                    item.durationSeconds=new BigDecimal(video.getDuration()); item.fps=decimalRate(video.getFps());
                } else item.durationSeconds=new BigDecimal(info.getStream().getMediaInfoAudioList().get(0).getDuration());
            }
        } catch (BusinessException ex) { throw ex; }
        catch (Exception ex) { throw invalid("无法读取参考素材元数据，请检查文件格式后重新上传。"); }
    }

    private void probeUpload(FreeCreationMediaEntity item,VerifiedMediaUpload upload) {
        if(upload.eTag()==null || upload.eTag().isBlank()) {probe(item);return;}
        var identity=new UploadIdentity(item.tenantId,upload.objectKey(),upload.eTag(),upload.contentType(),upload.size());
        synchronized(probeLocks[Math.floorMod(identity.hashCode(),probeLocks.length)]) {
            var metadata=uploadMetadata.get(identity);
            if(metadata==null || System.nanoTime()-metadata.loadedAt()>=Duration.ofMinutes(10).toNanos()) {
                probe(item);
                metadata=new Metadata(item.width,item.height,item.durationSeconds,item.fps,item.format,System.nanoTime());
                uploadMetadata.put(identity,metadata);
            }
            item.width=metadata.width();item.height=metadata.height();item.durationSeconds=metadata.duration();
            item.fps=metadata.fps();item.format=metadata.format();
        }
    }

    static BigDecimal decimalRate(String value) {
        String[] parts=value.split("/");
        return parts.length==2?new BigDecimal(parts[0]).divide(new BigDecimal(parts[1]),4,java.math.RoundingMode.HALF_UP):new BigDecimal(value);
    }

    public List<FreeCreationMediaEntity> items(Long creationId,String role) {
        return media.selectList(new QueryWrapper<FreeCreationMediaEntity>().eq("creation_id",creationId).eq("role",role).orderByAsc("position"));
    }

    public void attach(Long creationId,List<FreeCreationMediaEntity> references) {
        if (projectMediaReferences != null) {
            for (var reference : references) {
                projectMediaReferences.requireAvailable(reference.objectKey, reference.thumbnailKey);
            }
        }
        for(int i=0;i<references.size();i++) { var ref=references.get(i); ref.creationId=creationId; ref.position=i; media.insert(ref); }
    }

    public FreeCreationMediaEntity store(FreeCreationEntity creation,int index,String url,BigDecimal duration,AiExecutionContext context) {
        if(videoQueryRecovery!=null && context!=null && videoQueryRecovery.active(context.task()))owned(context,()->{});
        var async=context!=null&&context.task().storageRecoveryJson!=null?storageRecovery.requireCompleted(context.task())
            :asyncImages==null?null:asyncImages.state(creation.executionId);
        var prior=media.selectOne(new QueryWrapper<FreeCreationMediaEntity>().eq("creation_id",creation.id).eq("role","OUTPUT").eq("position",index));
        if(prior!=null) {
            owned(context,()->{});
            StoredObject copied=null;
            if("IMAGE".equals(prior.kind) && images.originalDetails(identity(prior))==null) {
                if(async!=null)copied=asyncCopies.copy(new AsyncImageCopyEvidenceStore.CopyOwner(creation.executionId,index,identity(prior)),
                    async.snapshot().source(),url,async.taskId(),prior.objectKey);
            }
            completeRenditions(creation,prior,context,copied);return prior;
        }
        if("IMAGE".equals(creation.mediaType) && async!=null) {
            // Reuse immutable upstream outputs; storage failures must not regenerate a paid image.
            String sourceKey=async.snapshot().source().key(url,async.taskId(),index);
            String extension=sourceKey.substring(sourceKey.lastIndexOf('.')+1);
            String key=keys.tenantOriginal(creation.tenantId,"free-creations",creation.id,"output-"+index,creation.createdAt.toLocalDate(),extension);
            var identity=new MediaObjectIdentity(creation.tenantId,null,"FREE_CREATION_OUTPUT",creation.id,"output-"+index);
            StoredObject copied=asyncCopies.copy(new AsyncImageCopyEvidenceStore.CopyOwner(creation.executionId,index,identity),
                async.snapshot().source(),url,async.taskId(),key);
            var item=new FreeCreationMediaEntity();item.tenantId=creation.tenantId;item.creationId=creation.id;
            item.role="OUTPUT";item.position=index;item.kind="IMAGE";item.objectKey=key;
            item.mimeType=copied.contentType();item.format=extension;item.fileSize=copied.size();
            item.fileName="free-creation-"+creation.id+"-"+(index+1)+"."+extension;item.createdAt=LocalDateTime.now();
            try(var stream=storage.verifiedResource(copied).getInputStream();var input=ImageIO.createImageInputStream(stream)) {
                var readers=ImageIO.getImageReaders(input);
                if(!readers.hasNext()) throw invalid("复制后的图片无法解码。");
                var reader=readers.next();
                try {reader.setInput(input);item.width=reader.getWidth(0);item.height=reader.getHeight(0);}
                finally {reader.dispose();}
            } catch(IOException failure) {throw new IllegalStateException("复制后的图片读取失败。",failure);}
            owned(context,()->{copied.requireConfiguration(properties);media.insert(item);});
            completeRenditions(creation,item,context,copied);return item;
        }
        Path file=null;
        try {
            boolean image="IMAGE".equals(creation.mediaType);
            StoredObject pulled=null;
            if("VIDEO".equals(creation.mediaType) && com.antshorttv.video.AiVideoProviderAdapter.supportsCosPull(creation.providerCode)) {
                var target=keys.tenantOriginal(creation.tenantId,"free-creations",creation.id,"output-"+index,creation.createdAt.toLocalDate(),"mp4");
                pulled=storage.pullGeneratedVideo(url,target);
            }
            if(pulled==null) file=Files.createTempFile("free-creation-",image?".image":".mp4");
            if(image && url.startsWith("data:image/")) {
                int comma=url.indexOf(',');
                byte[] bytes=Base64.getDecoder().decode(url.substring(comma+1));
                if(bytes.length>64*1024*1024) throw invalid("生成图片超过文件大小限制。");
                Files.write(file,bytes);
            } else if(pulled==null) {
                URI uri=URI.create(url);
                if(!Set.of("https","http").contains(uri.getScheme())) throw invalid("供应商生成文件地址无效。");
                var response=http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(5)).GET().build(),HttpResponse.BodyHandlers.ofInputStream());
                try(InputStream input=response.body(); OutputStream output=Files.newOutputStream(file)) {
                    if(response.statusCode()<200 || response.statusCode()>=300) throw invalid("生成文件暂时无法下载。");
                    long total=0; byte[] buffer=new byte[65536]; int read;
                    while((read=input.read(buffer))!=-1) { total+=read; if(total>(image?64L:512L)*1024*1024) throw invalid("生成文件超过大小限制。"); output.write(buffer,0,read); }
                }
            }
            FreeCreationMediaEntity item=new FreeCreationMediaEntity(); item.tenantId=creation.tenantId; item.creationId=creation.id;
            item.role="OUTPUT"; item.position=index; item.kind=creation.mediaType; item.durationSeconds=duration;
            item.mimeType="video/mp4"; item.format="mp4";
            if(image) {
                try(var input=ImageIO.createImageInputStream(file.toFile())) {
                    var readers=ImageIO.getImageReaders(input); if(!readers.hasNext()) throw invalid("供应商未生成有效图片。");
                    var reader=readers.next();
                    try { reader.setInput(input); item.width=reader.getWidth(0); item.height=reader.getHeight(0);
                        item.format=reader.getFormatName().toLowerCase(Locale.ROOT); if("jpg".equals(item.format)) item.format="jpeg";
                        item.mimeType="image/"+item.format;
                    } finally { reader.dispose(); }
                }
            }
            item.fileName="free-creation-"+creation.id+"-"+(index+1)+"."+item.format;
            item.objectKey=keys.tenantOriginal(creation.tenantId,"free-creations",creation.id,"output-"+index,creation.createdAt.toLocalDate(),item.format);
            StoredObject stored=pulled;
            if(videoQueryRecovery!=null && videoQueryRecovery.active(context.task()))owned(context,()->{});
            if(stored==null) {
                try { stored=storage.metadata(item.objectKey); }
                catch(BusinessException missing) { stored=storage.uploadOriginal(item.objectKey,file,item.mimeType); }
                if(stored.size()!=Files.size(file) || !item.mimeType.equals(stored.contentType())) throw invalid("已保存作品与供应商结果不一致。");
            }
            item.fileSize=stored.size(); item.createdAt=LocalDateTime.now();
            owned(context,()->media.insert(item));
            completeRenditions(creation,item,context); return item;
        } catch(BusinessException ex) { throw ex; }
        catch(Exception ex) { throw new IllegalStateException("生成文件保存失败。",ex); }
        finally { if(file!=null) try { Files.deleteIfExists(file); } catch(IOException ignored) {} }
    }

    private void owned(AiExecutionContext context,Runnable work) {
        transactions.executeWithoutResult(transaction->{
            var task=executions.requireTaskForUpdate(context.task().id);
            if(!"RUNNING".equals(task.status) || !Objects.equals(task.claimToken,context.claim().claimToken())) throw new AiExecutionClaimLostException(task.id);
            if(videoQueryRecovery!=null && videoQueryRecovery.active(context.task()))videoQueryRecovery.requireCurrentForUpdate(context.task());
            work.run();
        });
    }

    private void completeRenditions(FreeCreationEntity creation,FreeCreationMediaEntity item,AiExecutionContext context) {
        completeRenditions(creation,item,context,null);
    }

    private void completeRenditions(FreeCreationEntity creation,FreeCreationMediaEntity item,AiExecutionContext context,StoredObject copied) {
        owned(context,()->{});
        if("IMAGE".equals(item.kind)) {
            var original=images.originalDetails(identity(item));
            var display=images.display(identity(item));
            if(original==null) {
                var registered=images.registerOriginalAndSubmit(identity(item),copied==null?storage.metadata(item.objectKey):copied,item.width,item.height,"free-creation:"+creation.id+":"+item.position,registration->owned(context,registration));
                item.thumbnailKey=registered.displayKey();
            } else if(display==null || "FAILED".equals(display.status())) {
                item.thumbnailKey=images.retryFailedDisplay(identity(item),"free-creation:"+creation.id+":"+item.position).displayKey();
            } else item.thumbnailKey=display.objectKey();
        } else {
            if(item.width==null || item.fps==null) probe(item);
            String coverKey=keys.tenantOriginal(creation.tenantId,"free-creation-covers",creation.id,"output-"+item.position,creation.createdAt.toLocalDate(),"jpg");
            item.thumbnailKey=covers.create(coverIdentity(item),item.objectKey,coverKey).originalKey();
        }
        owned(context,()->media.updateById(item));
        try {
            images.submitThumbnail("VIDEO".equals(item.kind)?coverIdentity(item):identity(item));
        } catch (RuntimeException failure) {
            LOG.warn("Thumbnail submission deferred for creation {}: {}", creation.id,
                SensitiveValueRedactor.redact(failure.getMessage()));
        }
    }

    /** Batch list presentation keeps original URLs, thumbnails and grant expiry behavior identical to detail. */
    public Map<Long,Map<String,Object>> presentAll(TenantContext context,List<FreeCreationMediaEntity> items) {
        if(items.isEmpty()) return Map.of();
        for(var item:items) if(!context.tenantId().equals(item.tenantId))
            throw new BusinessException(ErrorCode.NOT_FOUND,"\u7d20\u6750\u4e0d\u5b58\u5728\u3002");
        var outputIds=items.stream().filter(item->"OUTPUT".equals(item.role) && !"AUDIO".equals(item.kind))
            .map(item->item.creationId).distinct().toList();
        Map<String,Map<String,Object>> renditions=new HashMap<>();
        if(!outputIds.isEmpty()) {
            var args=new ArrayList<Object>();args.add(context.tenantId());args.addAll(outputIds);
            String slots=String.join(",",Collections.nCopies(outputIds.size(),"?"));
            for(var row:jdbc.queryForList("select asset_id,asset_type,version_id,rendition_type,object_key,status from media_object "
                +"where tenant_id=? and project_id is null and asset_type in ('FREE_CREATION_OUTPUT','FREE_CREATION_VIDEO_COVER') "
                +"and asset_id in ("+slots+") and rendition_type in ('DISPLAY_IMAGE_SLIM','LIST_THUMBNAIL')",args.toArray()))
                renditions.put(row.get("asset_type")+":"+row.get("asset_id")+":"+row.get("version_id")+":"+row.get("rendition_type"),row);
        }
        var requests=new ArrayList<DeliveryGrantRequest>();
        Map<Long,Map<String,Object>> results=new LinkedHashMap<>();
        for(var item:items) {
            String identity=("VIDEO".equals(item.kind)?"FREE_CREATION_VIDEO_COVER":"FREE_CREATION_OUTPUT")+":"+item.creationId+":output-"+item.position;
            String preview=item.objectKey;
            if("IMAGE".equals(item.kind) && item.thumbnailKey!=null) {
                if("OUTPUT".equals(item.role)) {
                    var display=renditions.get(identity+":DISPLAY_IMAGE_SLIM");
                    if(display!=null && "READY".equals(display.get("status"))) preview=(String)display.get("object_key");
                } else preview=item.thumbnailKey;
            }
            String thumbnail=null;Map<String,Object> result=new LinkedHashMap<>();
            result.put("id",item.id);result.put("referenceId",item.id);result.put("kind",item.kind);
            result.put("fileName",item.fileName);result.put("durationSeconds",item.durationSeconds);
            boolean output="OUTPUT".equals(item.role) && !"AUDIO".equals(item.kind);
            if(output) {
                var rendition=renditions.get(identity+":LIST_THUMBNAIL");
                result.put("thumbnailStatus",rendition==null?"PENDING":rendition.get("status"));
                if(rendition!=null && "READY".equals(rendition.get("status"))) thumbnail=(String)rendition.get("object_key");
            } else if(!"AUDIO".equals(item.kind) && ("IMAGE".equals(item.kind) || item.thumbnailKey!=null)) {
                thumbnail=item.thumbnailKey==null?item.objectKey:item.thumbnailKey;
            }
            requests.add(new DeliveryGrantRequest(context.tenantId(),null,context.userId(),"FREE_CREATION_MEDIA",item.id,
                "v1","IMAGE".equals(item.kind)?"THUMBNAIL":"ORIGINAL",preview,"VIDEO".equals(item.kind)));
            if(thumbnail!=null) requests.add(new DeliveryGrantRequest(context.tenantId(),null,context.userId(),"FREE_CREATION_MEDIA",item.id,
                "v1","THUMBNAIL",thumbnail,!output && "VIDEO".equals(item.kind)));
            result.put("previewUrl",preview);result.put("thumbnailUrl",thumbnail);
            result.put("downloadUrl","/api/free-creations/"+item.creationId+"/outputs/"+item.id+"/download");results.put(item.id,result);
        }
        var signed=grants.issueAll(requests);
        for(var result:results.values()) for(String field:List.of("previewUrl","thumbnailUrl")) {
            String key=(String)result.get(field);
            if(key!=null) result.put(field,signed.get(key).url());
        }
        return results;
    }

    public Map<String,Object> present(TenantContext context,FreeCreationMediaEntity item) {
        Map<String,Object> result=new LinkedHashMap<>(); result.put("id",item.id); result.put("referenceId",item.id);
        result.put("kind",item.kind); result.put("fileName",item.fileName); result.put("durationSeconds",item.durationSeconds);
        result.put("previewUrl",grant(context,item,"IMAGE".equals(item.kind)));
        if ("OUTPUT".equals(item.role) && !"AUDIO".equals(item.kind)) {
            var thumbnail=images.thumbnail("VIDEO".equals(item.kind)?coverIdentity(item):identity(item));
            result.put("thumbnailStatus",thumbnail==null?"PENDING":thumbnail.status());
            result.put("thumbnailUrl",thumbnail!=null && "READY".equals(thumbnail.status())
                ?grants.issue(new DeliveryGrantRequest(context.tenantId(),null,context.userId(),"FREE_CREATION_MEDIA",item.id,
                    "v1","THUMBNAIL",thumbnail.objectKey(),false)).url():null);
        } else result.put("thumbnailUrl",!"AUDIO".equals(item.kind) && ("IMAGE".equals(item.kind) || item.thumbnailKey!=null)?grant(context,item,true):null);
        result.put("downloadUrl","/api/free-creations/"+item.creationId+"/outputs/"+item.id+"/download"); return result;
    }

    public String grant(TenantContext context,FreeCreationMediaEntity item,boolean thumbnail) {
        if(!context.tenantId().equals(item.tenantId)) throw new BusinessException(ErrorCode.NOT_FOUND,"素材不存在。");
        String key=item.objectKey;
        if(thumbnail && item.thumbnailKey!=null) {
            if("OUTPUT".equals(item.role)) {
                if("VIDEO".equals(item.kind)) key=item.thumbnailKey;
                var display=images.display("VIDEO".equals(item.kind)?coverIdentity(item):identity(item));
                if(display!=null && "READY".equals(display.status())) key=display.objectKey();
            } else key=item.thumbnailKey;
        }
        return grants.issue(new DeliveryGrantRequest(context.tenantId(),null,context.userId(),"FREE_CREATION_MEDIA",item.id,
            "v1",thumbnail?"THUMBNAIL":"ORIGINAL",key,"VIDEO".equals(item.kind))).url();
    }

    private MediaObjectIdentity coverIdentity(FreeCreationMediaEntity item) {
        return new MediaObjectIdentity(item.tenantId,null,"FREE_CREATION_VIDEO_COVER",item.creationId,"output-"+item.position);
    }
    private MediaObjectIdentity identity(FreeCreationMediaEntity item) {
        return new MediaObjectIdentity(item.tenantId,null,"FREE_CREATION_OUTPUT",item.creationId,"output-"+item.position);
    }
    private static String format(String mime) {
        return switch(mime.toLowerCase(Locale.ROOT)) { case "image/jpeg" -> "jpeg"; case "audio/mpeg" -> "mp3";
            case "audio/x-wav" -> "wav"; case "audio/mp4" -> "m4a"; case "video/quicktime" -> "mov";
            default -> mime.substring(mime.indexOf('/')+1); };
    }
    private static BusinessException invalid(String message) { return new BusinessException(ErrorCode.VALIDATION_ERROR,message); }
}
