package com.antshorttv.freecreation;

import com.antshorttv.aiimage.GptImageOptions;

import com.antshorttv.accounting.AiUsageMetric;
import com.antshorttv.ai.*;
import com.antshorttv.common.*;
import com.antshorttv.execution.*;
import com.antshorttv.points.AiPointEstimatePlan;
import com.antshorttv.script.StoryboardPromptCompiler;
import com.antshorttv.security.*;
import com.antshorttv.storage.ObjectStorageService;
import com.antshorttv.video.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FreeCreationService {
    private final FreeCreationMapper creations;
    private final FreeCreationMediaMapper mediaMapper;
    private final FreeCreationMediaService media;
    private final TenantContextResolver tenants;
    private final AiModelRouter router;
    private final AiExecutionService executions;
    private final AiVideoTaskService videos;
    private final SeedanceVideoRequestValidator videoValidator;
    private final ObjectStorageService storage;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final Validator validator;
    private FreeCreationAvatarRecoveryService avatarRecovery;
    private com.antshorttv.avatar.ArkAssetPool avatarAssets;
    private ModelAccessibleVideoUrlResolver avatarUrls;
    @org.springframework.beans.factory.annotation.Autowired
    void setAvatarRecovery(FreeCreationAvatarRecoveryService recovery,com.antshorttv.avatar.ArkAssetPool assets,ModelAccessibleVideoUrlResolver urls) {
        this.avatarRecovery=recovery;this.avatarAssets=assets;this.avatarUrls=urls;
    }

    public FreeCreationService(FreeCreationMapper creations,FreeCreationMediaMapper mediaMapper,FreeCreationMediaService media,
        TenantContextResolver tenants,AiModelRouter router,AiExecutionService executions,
        AiVideoTaskService videos,SeedanceVideoRequestValidator videoValidator,ObjectStorageService storage,
        ObjectMapper json,JdbcTemplate jdbc,Validator validator) {
        this.creations=creations; this.mediaMapper=mediaMapper; this.media=media; this.tenants=tenants;
        this.router=router; this.executions=executions; this.videos=videos; this.videoValidator=videoValidator;
        this.storage=storage; this.json=json; this.jdbc=jdbc; this.validator=validator;
    }

    public TenantContext authorize(Long tenantId) { return tenants.requireActiveMember(tenantId); }
    public String showcase(Long tenantId) {
        authorize(tenantId);
        return storage.publicUrl("showcase/free-creation/anime-fight-v1.mp4");
    }

    public record ModelOption(Long id,Long providerId,String providerName,String name,String description,
        String serviceType,String status,Boolean isDefault,Integer sort,List<String> capabilities,String configJson,boolean imageOptions,boolean videoEditing) {}
    public record ProviderOption(Long id,String code,String status) {}
    public record ModelCatalog(List<ModelOption> models,List<ProviderOption> providers) {}

    public ModelCatalog models(Long tenantId) {
        authorize(tenantId);
        List<ModelOption> models=new ArrayList<>();
        Map<Long,ProviderOption> providers=new LinkedHashMap<>();
        var candidates=jdbc.queryForList("select id,service_type from ai_model where status='ENABLED' and service_type in ('IMAGE','VIDEO') order by sort desc,id desc");
        for(var candidate:candidates) {
            AiModelRoute route;
            try { route=router.route(((Number)candidate.get("id")).longValue(),(String)candidate.get("service_type")); }
            catch(AiGatewayException unavailable) { continue; }
            var model=route.model(); var provider=route.provider();
            models.add(new ModelOption(model.getId(),provider.getId(),provider.getName(),model.getName(),model.getDescription(),
                model.getServiceType(),model.getStatus(),model.getIsDefault(),model.getSort(),
                List.of(model.getServiceType()+"_GENERATION"),creationConfig(model.getConfigJson()),
                GptImageOptions.supported(provider.getCode(),model.getModelCode()),
                route.adapter() instanceof GptProtoVideoProviderAdapter && GptProtoVideoProviderAdapter.SEEDANCE_25.equals(model.getModelCode())));
            providers.put(provider.getId(),new ProviderOption(provider.getId(),provider.getCode(),provider.getStatus()));
        }
        return new ModelCatalog(models,List.copyOf(providers.values()));
    }

    private String creationConfig(String value) {
        if(value==null || value.isBlank()) return value;
        try {
            JsonNode config=json.readTree(value);
            if(!config.isObject()) return "null";
            ObjectNode safe=json.createObjectNode();
            for(String key:List.of("quality","outputFormat","videoGeneration")) if(config.has(key)) safe.set(key,config.get(key));
            return safe.toString();
        } catch(Exception invalidConfig) { return "null"; }
    }

    @Transactional
    public Map<String,Object> create(Long tenantId,FreeCreationRequest request) {
        var context=authorize(tenantId);
        var canvas=request.canvas();
        if(canvas==null) return create(context,request,null,null,false);
        var documents=jdbc.queryForList("""
            select document from free_canvas_project where id=? and tenant_id=? and owner_id=? and deleted_at is null for update
            """,String.class,canvas.id(),tenantId,context.userId());
        if(documents.isEmpty()) throw invalid("画布不可用");
        try {
            boolean found=false;
            for(var node:json.readTree(documents.get(0)).path("drafts"))
                if(node.path("id").asText().equals(canvas.nodeId())) found=true;
            if(!found) throw invalid("请先保存生成节点");
        } catch(java.io.IOException e) { throw invalid("画布数据不可读"); }
        var record=create(context,request,null,null,true);
        jdbc.update("""
            insert into free_canvas_generation(creation_id,canvas_id,node_id) values(?,?,?)
            on duplicate key update creation_id=creation_id
            """,record.get("id"),canvas.id(),canvas.nodeId());
        return record;
    }
    private Map<String,Object> create(TenantContext context,FreeCreationRequest request,Long recoverySource,JsonNode snapshot,boolean privateCanvas) {
        Long tenantId=context.tenantId();validate(request);
        if(request.requestId()==null || !request.requestId().matches("[A-Za-z0-9_-]{16,100}")) throw invalid("请提供有效请求标识。");
        String hash=requestHash(request);
        // Serialize only creation writes within the team: a duplicate cannot reserve points twice.
        jdbc.queryForObject("select id from tenant where id=? for update",Long.class,tenantId);
        var existing=creations.selectOne(new QueryWrapper<FreeCreationEntity>().eq("tenant_id",tenantId)
            .eq("creator_id",context.userId()).eq("request_id",request.requestId()));
        if(existing!=null) {
            if(recoverySource!=null && !recoverySource.equals(existing.avatarRecoverySourceCreationId))
                throw invalid("关联重试请求标识已被占用。");
            if(!hash.equals(existing.requestHash)) throw invalid("同一请求标识不能用于不同生成参数。");
            return present(context,existing);
        }
        Prepared prepared=prepare(context,request);
        FreeCreationEntity item=new FreeCreationEntity(); item.tenantId=tenantId; item.creatorId=context.userId();
        item.requestId=request.requestId(); item.requestHash=hash; item.mediaType=request.mediaType();
        item.modelId=prepared.route().model().getId(); item.modelName=prepared.route().model().getName();
        item.providerCode=prepared.route().provider().getCode(); item.prompt=request.prompt().trim();
        item.avatarRecoverySourceCreationId=recoverySource;
        item.canvasPrivate=privateCanvas;
        item.videoRequestSnapshotJson=snapshot==null?
            (prepared.audioChanges().isEmpty()?null:videoTask(prepared.route().model().getId(),item.providerCode,
                prepared.route().model().getModelCode(),item.prompt,prepared.parameters(),prepared.references(),false,
                prepared.audioChanges()).requestSnapshotJson):snapshot.toString();
        item.parametersJson=prepared.parameters().toString(); item.createdAt=LocalDateTime.now(); item.updatedAt=item.createdAt;
        creations.insert(item); media.attach(item.id,prepared.references());
        if(snapshot!=null && avatarAssets!=null)avatarAssets.pinFreeCreation(item.id,snapshot);
        var execution=executions.createWithReservation(new AiExecutionCreateCommand(tenantId,context.userId(),null,
            "IMAGE".equals(item.mediaType)?"free_creation_image":"free_creation_video",item.mediaType,"FREE_CREATION",item.id,
            item.modelId, snapshot == null && !prepared.audioChanges().isEmpty()
                ? ReferenceAudioPlan.PHASE : "SUBMIT","free:"+context.userId()+":"+request.requestId(),request.requestId(),true,"{}"),
            prepared.usage(),prepared.dimensions());
        item.executionId=execution.id; creations.updateById(item); return present(context,item);
    }

    @Transactional
    public Long createAvatarRecovery(Long tenantId,Long sourceId,String requestId,JsonNode snapshot) {
        var context=authorize(tenantId);var source=requireControl(context,sourceId);
        if(!"VIDEO".equals(source.mediaType)
            || !"FAILED".equals(executions.requireTask(source.executionId).status)
            || !VolcengineProviderCodes.isArk(router.route(source.modelId,"VIDEO").provider().getCode()))
            throw invalid("原视频状态或模型已变化，无法自动恢复。");
        if(avatarRecovery==null)throw invalid("自动恢复服务不可用。");
        avatarRecovery.requireRecoveryBudget(source);
        return ((Number)create(context,resubmission(source,requestId),sourceId,snapshot,Boolean.TRUE.equals(source.canvasPrivate)).get("id")).longValue();
    }

    public AiPointEstimatePlan pointEstimate(Long tenantId,JsonNode data) {
        TenantContext context=authorize(tenantId); FreeCreationRequest request;
        try { request=json.treeToValue(data,FreeCreationRequest.class); } catch(Exception ex) { throw invalid("自由创作参数格式不正确。"); }
        validate(request); Prepared prepared=prepare(context,request,true);
        var plan=new AiPointEstimatePlan("自由创作"+("IMAGE".equals(request.mediaType())?"图片":"视频"),request.modelId(),
            prepared.usage(),prepared.dimensions(),"VIDEO".equals(request.mediaType()));
        return "VIDEO".equals(request.mediaType())?plan.paidOnly():plan;
    }

    public static List<String> controlActions(String status) {
        return switch(status) {
            case "PENDING", "RUNNING" -> List.of("CANCEL");
            case "FAILED", "TIMED_OUT" -> List.of("RETRY");
            case "SUCCEEDED", "CANCELED" -> List.of("REGENERATE");
            default -> List.of();
        };
    }

    private FreeCreationEntity requireControl(TenantContext context,Long id) {
        var item=require(context,id);
        if(!context.userId().equals(item.creatorId)) throw new BusinessException(ErrorCode.FORBIDDEN,"只能操作自己提交的自由创作任务。");
        return item;
    }

    private void requireAction(AiExecutionTaskEntity task,String action) {
        if(!controlActions(task.status).contains(action)) throw invalid("当前任务状态不支持此操作。");
    }

    public boolean videoSubmissionUnderReview(long tenantId,long executionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from free_creation f join ai_point_reservation r
              on r.execution_id=f.execution_id and r.tenant_id=f.tenant_id and r.business_id=f.id
                 and r.business_type='FREE_CREATION' and r.user_id=f.creator_id
             where f.tenant_id=? and f.execution_id=? and f.media_type='VIDEO'
               and f.provider_started_at is not null and f.provider_result_json is null
               and r.status in ('RESERVED','SETTLEMENT_REVIEW_REQUIRED'))
            """,Boolean.class,tenantId,executionId));
    }

    private void requireNewGenerationAllowed(FreeCreationEntity source) {
        if("VIDEO".equals(source.mediaType) && videoSubmissionUnderReview(source.tenantId,source.executionId))
            throw invalid("原视频任务结果待核实，暂不能重新生成。");
    }

    private FreeCreationRequest resubmission(FreeCreationEntity source,String requestId) {
        Map<String,Object> parameters=json.convertValue(read(source.parametersJson),new com.fasterxml.jackson.core.type.TypeReference<>() {});
        var references=media.items(source.id,"REFERENCE").stream()
            .map(ref->new FreeCreationRequest.Reference(ref.kind,null,ref.id)).toList();
        return new FreeCreationRequest(requestId,source.mediaType,source.modelId,source.prompt,parameters,references);
    }

    public AiPointEstimatePlan pointEstimateControl(Long tenantId,Long id,String action) {
        var source=requireControl(authorize(tenantId),id);
        requireAction(executions.requireTask(source.executionId),action);
        if(!Set.of("RETRY","REGENERATE").contains(action)) throw invalid("该操作无需积分预估。");
        if("RETRY".equals(action) && avatarRecovery!=null && avatarRecovery.retryTarget(tenantId,id)!=null)
            throw invalid("已自动创建关联视频，请在关联视频中查看结果或重试。");
        requireNewGenerationAllowed(source);
        return pointEstimate(tenantId,json.valueToTree(resubmission(source,"free-creation-estimate")));
    }

    /** A user-requested retry is a new, separately reserved generation; the old provider attempt stays immutable. */
    @Transactional
    public Map<String,Object> control(Long tenantId,Long id,String action,String idempotencyKey) {
        TenantContext context=authorize(tenantId);
        // Use the same lock order as create: team, then execution. It also serializes duplicate control requests.
        jdbc.queryForObject("select id from tenant where id=? for update",Long.class,tenantId);
        var source=requireControl(context,id);
        var task=executions.requireTaskForUpdate(source.executionId);
        if("CANCEL".equals(action)) {
            if("CANCELED".equals(task.status)) return present(context,source);
            requireAction(task,action);
            executions.cancel(task.id);
            return present(context,source);
        }
        if(!Set.of("RETRY","REGENERATE").contains(action)) throw invalid("任务操作无效。");
        if("RETRY".equals(action) && avatarRecovery!=null) {
            Long linked=avatarRecovery.retryTarget(tenantId,id);
            if(linked!=null)return present(context,require(context,linked));
        }
        if(idempotencyKey==null || idempotencyKey.isBlank() || idempotencyKey.length()>128) throw invalid("请提供有效操作标识。");
        String requestId="control-"+UUID.nameUUIDFromBytes((tenantId+":"+context.userId()+":"+id+":"+action+":"+idempotencyKey).getBytes(StandardCharsets.UTF_8));
        var existing=creations.selectOne(new QueryWrapper<FreeCreationEntity>().eq("tenant_id",tenantId)
            .eq("creator_id",context.userId()).eq("request_id",requestId));
        if(existing!=null) return present(context,existing);
        requireAction(task,action);
        requireNewGenerationAllowed(source);
        var retry=resubmission(source,requestId);
        if(!Boolean.TRUE.equals(source.canvasPrivate)) return create(tenantId,retry);
        validate(retry);
        return create(context,retry,null,null,true);
    }

    private void validate(FreeCreationRequest request) {
        if(request==null || !validator.validate(request).isEmpty()) throw invalid("请检查媒体类型、模型、提示词与参考素材参数。");
    }

    Prepared prepare(TenantContext context,FreeCreationRequest request) {
        return prepare(context,request,false);
    }

    private Prepared prepare(TenantContext context,FreeCreationRequest request,boolean estimate) {
        AiModelRoute route=router.route(request.modelId(),request.mediaType());
        boolean sandAi=route.adapter() instanceof SandAiVideoProviderAdapter;
        ObjectNode params=request.parameters()==null?json.createObjectNode():json.valueToTree(request.parameters());
        JsonNode config=read(route.model().getConfigJson());
        List<FreeCreationMediaEntity> refs=new ArrayList<>();
        for(var ref:request.references()==null?List.<FreeCreationRequest.Reference>of():request.references())
            refs.add(estimate && "IMAGE".equals(request.mediaType()) ? media.referenceForImageEstimate(context,ref) : media.reference(context,ref));
        Map<AiUsageMetric,BigDecimal> usage; Map<String,String> dimensions;
        List<ReferenceAudioPlan.Change> audioChanges = List.of();
        if("IMAGE".equals(request.mediaType())) {
            allow(params,Set.of("count","aspectRatio","quality","outputFormat","size","negativePrompt","resolution"));
            for(var ref:refs) if(!"IMAGE".equals(ref.kind)) throw invalid("图片生成仅支持图片参考素材。");
            defaultValue(params,"count",1); defaultValue(params,"aspectRatio","1:1");
            defaultValue(params,"quality",config.path("quality").asText("STANDARD"));
            defaultValue(params,"outputFormat",config.path("outputFormat").asText("png"));
            requireInteger(params,"count",1,4);
            boolean dedicated=AiModelRouter.ANTV_4K.equals(route.provider().getCode());
            if((dedicated || "OpenAI".equalsIgnoreCase(route.provider().getCode())) && params.path("count").asInt()!=1)
                throw invalid("所选图片模型每次支持生成1张图片，请分次提交。");
            if((dedicated || "OpenAI".equalsIgnoreCase(route.provider().getCode())) && !"STANDARD".equalsIgnoreCase(params.path("quality").asText())
                && !XiongXiongAiAdapter.supportedQualities(route.model().getModelCode()).contains(params.path("quality").asText())) throw invalid("所选模型不支持此图片质量。");
            if(!Set.of("1:1","2:3","3:2","3:4","4:3","9:16","16:9").contains(params.path("aspectRatio").asText())) throw invalid("不支持的图片比例。");
            if(!Set.of("STANDARD","standard","auto","low","medium","high","hd","xhigh","max").contains(params.path("quality").asText())) throw invalid("不支持的图片质量。");
            if(!Set.of("png","jpeg","webp").contains(params.path("outputFormat").asText())) throw invalid("不支持的图片格式。");
            if(params.has("size") && !params.path("size").asText().matches("auto|[1-9][0-9]{2,3}x[1-9][0-9]{2,3}")) throw invalid("图片尺寸无效。");
            if(params.has("negativePrompt") && (!params.path("negativePrompt").isTextual() || params.path("negativePrompt").asText().length()>4000)) throw invalid("反向提示词过长。");
            if(refs.size()>14) throw invalid("参考图片不能超过14张。");
            usage=Map.of(AiUsageMetric.CALL,BigDecimal.ONE,AiUsageMetric.IMAGE,BigDecimal.valueOf(params.path("count").asInt()),
                AiUsageMetric.INPUT_IMAGE,BigDecimal.valueOf(Math.max(0,refs.size()-1)));
            String resolution=params.path("resolution").asText(null);
            if(dedicated) {
                resolution="4K";
                params.put("resolution",resolution);
            }
            if(resolution!=null) {
                if(!GptImageOptions.supported(route.provider().getCode(),route.model().getModelCode())
                    || !Set.of("STANDARD","2K","4K").contains(resolution)) throw invalid("当前模型不支持所选分辨率。");
                String size=GptImageOptions.size(resolution,params.path("aspectRatio").asText());
                if(size==null) params.remove("size");
                else params.put("size",size);
            }
            dimensions=GptImageOptions.dimensions(params.path("aspectRatio").asText(),params.path("quality").asText(),resolution);
        } else {
            allow(params,Set.of("durationSeconds","resolution","intelligentDuration","aspectRatio","generateAudio","watermark","videoEdit"));
            if (params.has("videoEdit") && !params.path("videoEdit").isBoolean()) throw invalid("视频编辑参数格式不正确。");
            var clips=refs.stream().filter(ref->"VIDEO".equals(ref.kind)).toList();
            boolean editable=route.adapter() instanceof GptProtoVideoProviderAdapter
                && GptProtoVideoProviderAdapter.SEEDANCE_25.equals(route.model().getModelCode()) && clips.size()==1;
            if (params.path("videoEdit").asBoolean(editable)) {
                if (!editable) throw invalid("视频编辑需要选择 Seedance 2.5 并提供一个原视频。");
                var duration=clips.get(0).durationSeconds;
                params.put("videoEdit",true).put("aspectRatio","adaptive").put("intelligentDuration",false)
                    .put("durationSeconds",GptProtoVideoProviderAdapter.editSeconds(duration));
            } else if (GptProtoVideoProviderAdapter.SEEDANCE_25.equals(route.model().getModelCode())
                && "adaptive".equals(params.path("aspectRatio").asText())) {
                throw invalid("请在视频编辑模式下使用自适应比例。");
            }
            defaultValue(params,"durationSeconds",5); defaultValue(params,"resolution",
                sandAi || GptProtoVideoProviderAdapter.HAPPY.equals(route.model().getModelCode())?"1080p":"720p"); defaultValue(params,"aspectRatio","9:16");
            defaultValue(params,"generateAudio",true); defaultValue(params,"watermark",false); defaultValue(params,"intelligentDuration",false);
            for(String key:List.of("generateAudio","watermark","intelligentDuration")) if(!params.path(key).isBoolean()) throw invalid("视频开关参数格式不正确。");
            if(params.path("intelligentDuration").asBoolean()) params.put("durationSeconds",-1);
            if(!params.path("durationSeconds").isIntegralNumber() || !params.path("durationSeconds").canConvertToInt()) throw invalid("视频时长必须为整数。");
            if(!Set.of("1:1","3:4","4:3","9:16","16:9","21:9","adaptive").contains(params.path("aspectRatio").asText())) throw invalid("不支持的视频比例。");
            if(sandAi && "adaptive".equals(params.path("aspectRatio").asText())) throw invalid("该模型不支持自适应比例。");
            if(route.adapter() instanceof GptProtoVideoProviderAdapter gptProto) {
                gptProto.validate(route.model().getModelCode(),params.path("durationSeconds").asInt(),
                    params.path("resolution").asText(),params.path("aspectRatio").asText(),params.path("watermark").asBoolean());
            }
            if(route.adapter() instanceof GptProtoVideoProviderAdapter || sandAi || VolcengineProviderCodes.isArk(route.provider().getCode())) {
                if(params.path("durationSeconds").asInt()==-1 && !videoValidator.constraints(route.model()).path("duration").path("intelligent").asBoolean()) throw invalid("所选模型不支持智能时长。");
                var plan = ReferenceAudioPlan.prepare(resolved(refs,false),videoValidator.constraints(route.model()).path("audio"));
                audioChanges = plan.changes();
                videoValidator.validate(route.model(),params.path("durationSeconds").asInt(),params.path("resolution").asText(),plan.projected());
            } else {
                requireInteger(params,"durationSeconds",1,60);
                if(!Set.of("480p","720p","1080p","STANDARD","HD").contains(params.path("resolution").asText())) throw invalid("不支持的视频分辨率。");
                if(refs.size()>1 || refs.stream().anyMatch(ref->!"IMAGE".equals(ref.kind))) throw invalid("该视频模型仅支持一张首帧参考图片。");
            }
            AiVideoTaskEntity task=videoTask(route.model().getId(),route.provider().getCode(),route.model().getModelCode(),request.prompt(),params,refs,false);
            int max=params.path("durationSeconds").asInt();
            if(max==-1) max=videoValidator.constraints(route.model()).path("duration").path("max").asInt();
            usage=videos.videoAuthorizedUsage(task,max); dimensions=videos.videoDimensions(task);
        }
        return new Prepared(route,params,refs,usage,dimensions,audioChanges);
    }

    public AiVideoTaskEntity videoTask(FreeCreationEntity creation,boolean urls) {
        String modelCode=urls?router.route(creation.modelId,"VIDEO").model().getModelCode():"";
        var task=videoTask(creation.modelId,creation.providerCode,modelCode,creation.prompt,
            read(creation.parametersJson),media.items(creation.id,"REFERENCE"),urls);
        if(creation.videoRequestSnapshotJson!=null) {
            JsonNode snapshot=read(creation.videoRequestSnapshotJson);
            task.requestSnapshotJson=(urls && avatarUrls!=null?avatarUrls.refreshSnapshotUrls(snapshot):snapshot).toString();
        }
        return task;
    }

    private AiVideoTaskEntity videoTask(Long modelId,String provider,String model,String prompt,JsonNode params,
        List<FreeCreationMediaEntity> refs,boolean urls) {
        return videoTask(modelId,provider,model,prompt,params,refs,urls,List.of());
    }

    private AiVideoTaskEntity videoTask(Long modelId,String provider,String model,String prompt,JsonNode params,
        List<FreeCreationMediaEntity> refs,boolean urls,List<ReferenceAudioPlan.Change> audioChanges) {
        AiVideoTaskEntity task=new AiVideoTaskEntity(); task.modelId=modelId; task.providerCode=provider; task.model=model;
        task.prompt=prompt; task.compiledPrompt=prompt; task.durationSeconds=params.path("durationSeconds").asInt();
        task.resolution=params.path("resolution").asText(); task.aspectRatio=params.path("aspectRatio").asText();
        task.generateAudio=params.path("generateAudio").asBoolean(); task.watermark=params.path("watermark").asBoolean();
        task.firstFrameUrl=refs.isEmpty()?"":urls?storage.modelAccessUrl(refs.get(0).objectKey,Duration.ofHours(1)):"";
        ObjectNode snapshot=json.createObjectNode(); snapshot.set("references",json.valueToTree(resolved(refs,urls)));
        if(!audioChanges.isEmpty()) snapshot.set(ReferenceAudioPlan.SNAPSHOT_FIELD,json.valueToTree(audioChanges));
        task.requestSnapshotJson=snapshot.toString(); return task;
    }

    private List<VideoTaskReferenceResolver.ResolvedReference> resolved(List<FreeCreationMediaEntity> refs,boolean urls) {
        List<VideoTaskReferenceResolver.ResolvedReference> result=new ArrayList<>(); int index=0;
        for(var ref:refs) {
            index++;
            var reference=new StoryboardPromptCompiler.Reference(ref.kind,index,"参考"+index,"reference_"+ref.kind.toLowerCase(Locale.ROOT),
                "FREE_CREATION",ref.id,null,null,null,ref.fileName,index);
            result.add(new VideoTaskReferenceResolver.ResolvedReference(reference,ref.fileName,ref.objectKey,
                urls?storage.modelAccessUrl(ref.objectKey,Duration.ofHours(1)):"",ref.format,ref.fileSize,ref.width,ref.height,ref.durationSeconds,ref.fps));
        }
        return result;
    }

    public Map<String,Object> list(Long tenantId,String scope,String type,String status,String keyword,int current,int pageSize) {
        TenantContext context=authorize(tenantId);
        if(!Set.of("mine","team").contains(scope)) throw invalid("列表范围无效。");
        if(type!=null && !Set.of("IMAGE","VIDEO").contains(type)) throw invalid("媒体类型无效。");
        if(status!=null && !Set.of("QUEUED","RUNNING","SUCCEEDED","FAILED","CANCELED").contains(status)) throw invalid("任务状态无效。");
        if(current<1 || pageSize<1 || pageSize>100 || current>100000) throw invalid("分页参数无效。");
        String base=" from free_creation f join ai_execution_task e on e.id=f.execution_id left join app_user u on u.id=f.creator_id"
            +(status==null?"":RECOVERY_JOINS)+" where f.tenant_id=? and f.avatar_recovery_source_creation_id is null";
        List<Object> args=new ArrayList<>(List.of(tenantId));
        if("mine".equals(scope)) { base+=" and f.creator_id=?"; args.add(context.userId()); }
        else { base+=" and (f.canvas_private=false or f.creator_id=?)"; args.add(context.userId()); }
        if(type!=null) {base+=" and f.media_type=?";args.add(type);}
        if(status!=null) {base+=" and "+STATUS_SQL+"=?";args.add(status);}
        if(keyword!=null && !keyword.isBlank()) { if(keyword.length()>200) throw invalid("搜索内容过长。"); base+=" and (lower(f.prompt) like ? or lower(u.nickname) like ?)"; String query="%"+keyword.toLowerCase(Locale.ROOT)+"%";args.add(query);args.add(query);}
        Long total=jdbc.queryForObject("select count(*)"+base,Long.class,args.toArray());
        args.add(pageSize); args.add((current-1)*pageSize);
        var ids=jdbc.queryForList("select f.id"+base+" order by f.created_at desc,f.id desc limit ? offset ?",Long.class,args.toArray());
        var batch=presentationBatch(context,ids);
        Map<Long,FreeCreationMediaEntity> selectedMedia=new LinkedHashMap<>();
        Map<Long,Map<String,Object>> mediaViews=new HashMap<>();
        var records=ids.stream().map(id->present(context,batch.creations().get(id),0,item->{
            selectedMedia.putIfAbsent(item.id,item);
            return mediaViews.computeIfAbsent(item.id,ignored->new LinkedHashMap<>());
        },batch)).toList();
        if(!selectedMedia.isEmpty()) media.presentAll(context,new ArrayList<>(selectedMedia.values()))
            .forEach((id,view)->mediaViews.get(id).putAll(view));
        return Map.of("records",records,"total",total,"current",current,"pageSize",pageSize);
    }

    public Map<String,Object> detail(Long tenantId,Long id) {
        var context=authorize(tenantId);var item=creations.selectForPresentation(id);
        if(item==null || !context.tenantId().equals(item.tenantId) || !item.visibleTo(context.userId()))throw new BusinessException(ErrorCode.NOT_FOUND,"自由创作记录不存在。");
        return present(context,item);
    }

    private record PresentationBatch(Map<Long,FreeCreationEntity> creations,Map<Long,AiExecutionTaskEntity> tasks,
        Map<Long,String> authors,Map<Long,List<FreeCreationMediaEntity>> references,
        Map<Long,List<FreeCreationMediaEntity>> outputs,Map<Long,Map<String,Object>> recoveries) {}

    private PresentationBatch presentationBatch(TenantContext context,List<Long> ids) {
        Map<Long,FreeCreationEntity> items=new HashMap<>();Map<Long,AiExecutionTaskEntity> tasks=new HashMap<>();
        Map<Long,String> authors=new HashMap<>();Map<Long,List<FreeCreationMediaEntity>> references=new HashMap<>(),outputs=new HashMap<>();
        if(ids.isEmpty())return new PresentationBatch(items,tasks,authors,references,outputs,Map.of());
        creations.selectForPresentation(context.tenantId(),ids).forEach(item->items.put(item.id,item));
        var taskIds=items.values().stream().map(item->item.executionId).distinct().toList();
        var authorIds=items.values().stream().map(item->item.creatorId).distinct().toList();
        if(!taskIds.isEmpty()) {
            var args=new ArrayList<Object>();args.add(context.tenantId());args.addAll(taskIds);
            jdbc.query("select id,status,phase,error_message from ai_execution_task where tenant_id=? and id in ("
                +String.join(",",Collections.nCopies(taskIds.size(),"?"))+")",rs->{
                    var task=new AiExecutionTaskEntity();task.id=rs.getLong("id");task.status=rs.getString("status");
                    task.phase=rs.getString("phase");task.errorMessage=rs.getString("error_message");tasks.put(task.id,task);
                },args.toArray());
        }
        if(!authorIds.isEmpty())jdbc.query("select id,nickname from app_user where id in ("
            +String.join(",",Collections.nCopies(authorIds.size(),"?"))+")",rs->{authors.put(rs.getLong("id"),rs.getString("nickname"));},authorIds.toArray());
        for(var item:mediaMapper.selectList(new QueryWrapper<FreeCreationMediaEntity>().eq("tenant_id",context.tenantId())
            .in("creation_id",ids).in("role",List.of("REFERENCE","OUTPUT")).orderByAsc("position"))) {
            var target="REFERENCE".equals(item.role)?references:outputs;
            target.computeIfAbsent(item.creationId,ignored->new ArrayList<>()).add(item);
        }
        return new PresentationBatch(items,tasks,authors,references,outputs,avatarRecovery==null?Map.of():avatarRecovery.getAll(context.tenantId(),ids));
    }
    FreeCreationEntity require(TenantContext context,Long id) {
        var item=creations.selectById(id); if(item==null || !context.tenantId().equals(item.tenantId) || !item.visibleTo(context.userId())) throw new BusinessException(ErrorCode.NOT_FOUND,"自由创作记录不存在。");return item;
    }
    public Map<String,Object> download(Long tenantId,Long id,Long outputId) {
        var context=authorize(tenantId); var output=downloadOutput(context,id,outputId);
        return Map.of("url",media.grant(context,output,false),"fileName",output.fileName);
    }
    public CreationDownload downloadFile(Long tenantId,Long id,Long outputId) {
        var output=downloadOutput(authorize(tenantId),id,outputId);
        return new CreationDownload(storage.resource(output.objectKey),output.fileName,
            output.mimeType==null?"application/octet-stream":output.mimeType,output.fileSize);
    }
    public record DownloadSource(String objectKey, String fileName) {}
    public DownloadSource describeDownload(Long tenantId, Long id, Long outputId) {
        var output=downloadOutput(authorize(tenantId),id,outputId);
        return new DownloadSource(output.objectKey,output.fileName);
    }
    public DownloadSource describeReference(Long tenantId, Long id, Long mediaId) {
        var context=authorize(tenantId);require(context,id);
        var item=mediaMapper.selectById(mediaId);
        if(item==null || !id.equals(item.creationId) || !tenantId.equals(item.tenantId) || "OUTPUT".equals(item.role))
            throw new BusinessException(ErrorCode.NOT_FOUND,"参考素材不存在。");
        return new DownloadSource(item.objectKey,item.fileName);
    }
    public record CreationDownload(org.springframework.core.io.Resource resource,String fileName,String contentType,Long fileSize) {}
    private FreeCreationMediaEntity downloadOutput(TenantContext context,Long id,Long outputId) {
        var creation=require(context,id);
        for(int depth=0;avatarRecovery!=null;depth++) {
            var recovery=avatarRecovery.get(context.tenantId(),creation.id);
            if(recovery==null || !"SUCCEEDED".equals(recovery.get("status")))break;
            if(depth>=FreeCreationAvatarRecoveryService.HARD_MAX_ATTEMPTS)throw new BusinessException(ErrorCode.NOT_FOUND,"关联视频链超过安全上限。");
            creation=linkedCreation(context,creation,recovery);
            if(creation==null)throw new BusinessException(ErrorCode.NOT_FOUND,"关联视频不可用。");
        }
        if (!"SUCCEEDED".equals(executions.requireTask(creation.executionId).status)) throw new BusinessException(ErrorCode.NOT_FOUND,"作品尚未发布。");
        var output=mediaMapper.selectById(outputId);
        if(output==null || !creation.id.equals(output.creationId) || !"OUTPUT".equals(output.role) || !context.tenantId().equals(output.tenantId)) throw new BusinessException(ErrorCode.NOT_FOUND,"生成作品不存在。");
        return output;
    }
    Map<String,Object> present(TenantContext context,FreeCreationEntity item) {return present(context,item,0,value->media.present(context,value),null);}
    private Map<String,Object> present(TenantContext context,FreeCreationEntity item,int depth,
        java.util.function.Function<FreeCreationMediaEntity,Map<String,Object>> mediaPresenter,PresentationBatch batch) {
        if(item==null)throw new BusinessException(ErrorCode.NOT_FOUND,"自由创作记录不存在。");
        var task=batch==null?executions.requireTask(item.executionId):batch.tasks().get(item.executionId);
        if(task==null)throw new BusinessException(ErrorCode.AI_EXECUTION_NOT_FOUND,"AI execution not found: "+item.executionId);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("id",item.id); result.put("executionId",item.executionId); result.put("mediaType",item.mediaType);
        result.put("status",status(task,item));result.put("phase",task.phase);result.put("prompt",item.prompt);result.put("creatorId",item.creatorId);
        result.put("creatorName",batch==null?jdbc.queryForObject("select nickname from app_user where id=?",String.class,item.creatorId):batch.authors().get(item.creatorId));
        result.put("createdAt",item.createdAt); result.put("modelId",item.modelId); result.put("modelName",item.modelName);
        result.put("parameters",read(item.parametersJson)); result.put("references",(batch==null?media.items(item.id,"REFERENCE"):
            batch.references().getOrDefault(item.id,List.of())).stream().map(mediaPresenter).toList());
        result.put("taskKey","FREE_CREATION:"+item.id);
        var recovery=batch==null?(avatarRecovery==null?null:avatarRecovery.get(item.tenantId,item.id)):batch.recoveries().get(item.id);
        result.put("avatarRecovery",recovery);
        result.put("avatarRecoverySourceCreationId",item.avatarRecoverySourceCreationId);
        boolean recovering=recovery!=null && Set.of("PENDING","RUNNING","SUCCEEDED").contains(recovery.get("status"));
        result.put("allowedActions",context.userId().equals(item.creatorId)?controlActions(task.status).stream()
            .filter(action->!recovering || !"RETRY".equals(action)).toList():List.of());
        result.put("outputs","SUCCEEDED".equals(task.status)?(batch==null?media.items(item.id,"OUTPUT"):
            batch.outputs().getOrDefault(item.id,List.of())).stream().map(mediaPresenter).toList():List.of());
        result.put("errorMessage",Set.of("FAILED","TIMED_OUT").contains(task.status)?errorMessage(item,task):null);
        if(recovery!=null) {
            result.put("originalExecutionId",item.executionId);result.put("originalStatus",status(task,item));
            if(Set.of("PENDING","RUNNING").contains(recovery.get("status"))) {
                result.put("status","RUNNING");result.put("phase","AVATAR_PREPARING");
                result.put("errorMessage",null);result.put("allowedActions",List.of());
            } else if("SUCCEEDED".equals(recovery.get("status"))) {
                var linked=linkedCreation(context,item,recovery);
                if(linked==null || depth>=FreeCreationAvatarRecoveryService.HARD_MAX_ATTEMPTS) {
                    result.put("status","FAILED");result.put("errorMessage","关联视频不可用，请查看任务记录。");result.put("allowedActions",List.of());
                } else {
                    var current=present(context,linked,depth+1,mediaPresenter,null);
                    for(String key:List.of("executionId","phase","taskKey","allowedActions","outputs","errorMessage"))result.put(key,current.get(key));
                    if(current.get("avatarRecovery")!=null)result.put("avatarRecovery",current.get("avatarRecovery"));
                    result.put("status","QUEUED".equals(current.get("status"))?"RUNNING":current.get("status"));
                }
            } else if("FAILED".equals(recovery.get("status"))) {
                result.put("status","FAILED");result.put("errorMessage","虚拟人像处理失败："+safeError((String)recovery.get("errorMessage")));
            }
        }
        return result;
    }
    private FreeCreationEntity linkedCreation(TenantContext context,FreeCreationEntity source,Map<String,Object> recovery) {
        if(!(recovery.get("retryCreationId") instanceof Number id))return null;
        var linked=creations.selectForPresentation(id.longValue());
        return linked!=null && context.tenantId().equals(linked.tenantId) && source.creatorId.equals(linked.creatorId)
            && source.id.equals(linked.avatarRecoverySourceCreationId) && "VIDEO".equals(linked.mediaType)?linked:null;
    }
    private String errorMessage(FreeCreationEntity item,AiExecutionTaskEntity task) {
        // Older executions persisted only the generic message. Resolve their known cause without rewriting history.
        if ("FAILED".equals(task.status) && FreeCreationErrorMessages.UNAVAILABLE.equals(task.errorMessage)
            && item.billingCallLogId != null) {
            var errors=jdbc.queryForList(
                "select error_message from ai_call_log where id=? and tenant_id=? and execution_id=?",
                String.class,item.billingCallLogId,item.tenantId,item.executionId);
            if (!errors.isEmpty()) {
                String recognized=FreeCreationErrorMessages.recognized(errors.get(0));
                if (recognized != null) return recognized;
            }
        }
        return safeError(task.errorMessage);
    }

    private static String safeError(String message) {
        if(message==null) return "生成失败，请重新提交。";
        String redacted=com.antshorttv.storage.SensitiveValueRedactor.redact(message).replaceAll("https?://[^\\s]+","[供应商地址]");
        return redacted.substring(0,Math.min(redacted.length(),300));
    }

    static String status(AiExecutionTaskEntity task,FreeCreationEntity item) {
        if("PENDING".equals(task.status)) return item.providerStartedAt==null?"QUEUED":"RUNNING";
        return "TIMED_OUT".equals(task.status)?"FAILED":task.status;
    }
    private static final String RECOVERY_JOINS=recoveryJoins();
    private static final String STATUS_SQL=logicalStatusSql(0);
    private static String recoveryJoins() {
        var sql=new StringBuilder();
        for(int depth=0;depth<FreeCreationAvatarRecoveryService.HARD_MAX_ATTEMPTS;depth++) {
            String source=depth==0?"f":"rf"+depth;String recovery="ar"+depth;String child="rf"+(depth+1);String execution="re"+(depth+1);
            sql.append(" left join seedance_avatar_recovery ").append(recovery).append(" on ").append(recovery).append(".source_creation_id=").append(source).append(".id and ").append(recovery).append(".tenant_id=f.tenant_id");
            sql.append(" left join free_creation ").append(child).append(" on ").append(child).append(".id=").append(recovery).append(".retry_creation_id and ").append(child).append(".tenant_id=f.tenant_id and ").append(child).append(".creator_id=f.creator_id and ").append(child).append(".avatar_recovery_source_creation_id=").append(source).append(".id and ").append(child).append(".media_type='VIDEO'");
            sql.append(" left join ai_execution_task ").append(execution).append(" on ").append(execution).append(".id=").append(child).append(".execution_id and ").append(execution).append(".tenant_id=f.tenant_id");
        }
        return sql.toString();
    }
    private static String logicalStatusSql(int depth) {
        String creation=depth==0?"f":"rf"+depth;String execution=depth==0?"e":"re"+depth;
        String pending=depth==0?"case when "+creation+".provider_started_at is null then 'QUEUED' else 'RUNNING' end":"'RUNNING'";
        String base="case when "+execution+".status='PENDING' then "+pending+" when "+execution+".status='TIMED_OUT' then 'FAILED' else "+execution+".status end";
        if(depth>=FreeCreationAvatarRecoveryService.HARD_MAX_ATTEMPTS)return base;
        String recovery="ar"+depth;String childExecution="re"+(depth+1);
        return "case when "+recovery+".status in ('PENDING','RUNNING') then 'RUNNING' when "+recovery+".status='FAILED' then 'FAILED'"
            +" when "+recovery+".status='SUCCEEDED' then case when "+childExecution+".id is null then 'FAILED' else "+logicalStatusSql(depth+1)+" end else "+base+" end";
    }
    public JsonNode read(String value) { try {return value==null?json.createObjectNode():json.readTree(value);}catch(Exception ex){throw invalid("模型或任务参数无法读取。");} }
    private void defaultValue(ObjectNode node,String key,Object value) { if(!node.hasNonNull(key)) node.set(key,json.valueToTree(value)); }
    private void allow(ObjectNode params,Set<String> allowed) { params.fieldNames().forEachRemaining(key->{if(!allowed.contains(key))throw invalid("不支持的生成参数："+key);}); }
    private void requireInteger(ObjectNode node,String key,int min,int max) { if(!node.path(key).isIntegralNumber() || !node.path(key).canConvertToInt() || node.path(key).asInt()<min || node.path(key).asInt()>max)throw invalid("生成参数超出范围："+key); }
    private String requestHash(FreeCreationRequest request) {
        try {ObjectNode data=json.valueToTree(request);data.remove("requestId");
            Object canonical=json.convertValue(data,Object.class);
            String body=json.copy().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS,true).writeValueAsString(canonical);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
        }catch(Exception ex){throw invalid("生成参数格式不正确。");}
    }
    private static BusinessException invalid(String message) {return new BusinessException(ErrorCode.VALIDATION_ERROR,message);}
    record Prepared(AiModelRoute route,ObjectNode parameters,List<FreeCreationMediaEntity> references,Map<AiUsageMetric,BigDecimal> usage,Map<String,String> dimensions,List<ReferenceAudioPlan.Change> audioChanges) {}
}
