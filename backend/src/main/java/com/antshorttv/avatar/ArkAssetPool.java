package com.antshorttv.avatar;

import com.antshorttv.video.VideoSnapshots;

import com.fasterxml.jackson.databind.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Shared account admission, managed-resource ownership and safe remote cache eviction. */
@Service
public class ArkAssetPool {
    private ArkImageSourceIdentity imageSources;
    @org.springframework.beans.factory.annotation.Autowired
    void setImageSources(ArkImageSourceIdentity sources) {this.imageSources=sources;}
    public enum WaitReason { RECHECK, ACCOUNT_BUSY, BATCH_ADMISSION, ASSET_CAPACITY, GROUP_CAPACITY, CREATE_COOLDOWN, PROVIDER_PROCESSING }
    public static class Waiting extends RuntimeException {
        private final WaitReason reason;
        public Waiting(String message) { this(WaitReason.RECHECK,message); }
        public Waiting(WaitReason reason,String message) { super(message);this.reason=reason; }
        public WaitReason reason() { return reason; }
    }
    public record PreparedAsset(Long resourceId,String assetId,String status,Long resourceGeneration,String providerProject,String providerScope) {
        public PreparedAsset(Long resourceId,String assetId,String status) {this(resourceId,assetId,status,null,null,null);}
    }
    private PreparedAsset prepared(long recovery,Map<String,Object> captured,String asset,String status,RecoveryClaim claim) {
        var before=version(captured);
        String currentStatus="Active".equals(status)?"ACTIVE":before.expectedStatus();
        var expected=new ResourceVersion(before.id(),before.scope(),before.providerProject(),before.generation(),before.operationToken(),asset,currentStatus);
        pinRecovery(expected,recovery,claim);
        return new PreparedAsset(before.id(),asset,status,before.generation(),before.providerProject(),before.scope());
    }
    public record ResourceVersion(long id,String scope,String providerProject,long generation,
        String operationToken,String providerId,String expectedStatus) {}
    private record RecoveryClaim(long id,String token,long tenant,Long project,Long creation) {}
    private RecoveryClaim recoveryClaim(long id,String token) {
        return tx.execute(s -> {
            var job=jdbc.queryForMap("select * from seedance_avatar_recovery where id=? for update",id);
            var claim=new RecoveryClaim(id,token,((Number)job.get("tenant_id")).longValue(),
                job.get("project_id") instanceof Number n?n.longValue():null,
                job.get("source_creation_id") instanceof Number n?n.longValue():null);
            lockRecoveryClaim(claim);
            return claim;
        });
    }
    private void lockRecoveryClaim(RecoveryClaim claim) {
        if(claim==null)return;
        var matches=jdbc.queryForList("select prepared_snapshot_json from seedance_avatar_recovery where id=? and claim_token=? and status='RUNNING' and claim_until>now() and tenant_id=? and (project_id=? or (project_id is null and ? is null)) and (source_creation_id=? or (source_creation_id is null and ? is null)) for update",
            claim.id(),claim.token(),claim.tenant(),claim.project(),claim.project(),claim.creation(),claim.creation());
        if(claim.token()==null || matches.size()!=1)
            throw new Waiting("恢复任务领取已变化，禁止继续准备素材。");
        if(claim.creation()!=null && matches.get(0).get("prepared_snapshot_json") instanceof String snapshot)try {
            for(var ref:json.readTree(snapshot).path("references"))requireRecoveryInput(claim,ref);
        } catch(java.io.IOException invalid) {throw new ArkImageSourceIdentity.SourceChanged();}
    }
    private void pinRecovery(ResourceVersion resource,long recovery,RecoveryClaim claim) {
        tx.executeWithoutResult(s -> {
            lockRecoveryClaim(claim);
            pin(resource,"recovery:"+recovery,null,recovery,null);
        });
    }
    private static ResourceVersion version(Map<String,Object> row) {
        return new ResourceVersion(((Number)row.get("id")).longValue(),text(row,"scope_key"),
            text(row,"provider_project"),((Number)row.get("generation")).longValue(),
            nullable(row,"operation_token"),nullable(row,"provider_id"),text(row,"status"));
    }
    private int updateVersion(ResourceVersion expected,String assignments,Object... values) {
        List<Object> args=new ArrayList<>(Arrays.asList(values));
        Collections.addAll(args,expected.id(),expected.scope(),expected.providerProject(),expected.generation(),
            expected.operationToken(),expected.providerId(),expected.expectedStatus());
        return jdbc.update("update ark_managed_resource set "+assignments+",updated_at=now() where id=? and scope_key=? and provider_project=? and generation=? and coalesce(operation_token,'')=coalesce(?,'') and coalesce(provider_id,'')=coalesce(?,'') and status=?",args.toArray());
    }
    private void declareOperation(String token,Map<String,Object> row,String action) {
        jdbc.update("insert into ark_resource_operation(operation_token,resource_id,resource_generation,action,scope_key,provider_project,provider_id,provider_name,status) values(?,?,?,?,?,?,?,?,'DECLARED')",
            token,row.get("id"),row.get("generation"),action,row.get("scope_key"),row.get("provider_project"),row.get("provider_id"),row.get("provider_name"));
    }
    private void evidence(String token,String providerId,String outcome,boolean applied,String error) {
        if(token==null)return;
        jdbc.update("update ark_resource_operation set provider_id=coalesce(?,provider_id),status=?,error_code=?,updated_at=now() where operation_token=? and status not in ('SUCCEEDED','LATE_SUCCEEDED')",
            providerId,applied?outcome:"LATE_"+outcome,error,token);
    }
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ArkAssetClient client;
    private final ObjectMapper json;
    private final VirtualAvatarStorage storage;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.project.ProjectMediaReferenceGuard projectMediaReferences;
    private final String scope;
    private final Set<String> configuredProjects;
    private final boolean cleanupEnabled;
    private int maintenanceRequestLimit;
    @org.springframework.beans.factory.annotation.Autowired
    void configureMaintenanceRequestLimit(@Value("${ark.avatar.maintenance-request-limit:0}") int limit) {
        if (limit<0) throw new IllegalArgumentException("Invalid Ark maintenance request limit");
        maintenanceRequestLimit=limit;
    }
    private String archiveCleanupMode="disabled";
    private List<Long> archiveCleanupProjects=List.of();
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private io.micrometer.core.instrument.MeterRegistry metrics;
    @org.springframework.beans.factory.annotation.Autowired
    void configureArchiveCleanup(@Value("${ark.avatar.archive-cleanup.mode:disabled}") String mode,
        @Value("${ark.avatar.archive-cleanup.projects:}") String projects) {
        if (!Set.of("disabled","dry-run","controlled").contains(mode))
            throw new IllegalArgumentException("Invalid archive cleanup mode");
        archiveCleanupMode=mode;
        archiveCleanupProjects=Arrays.stream(projects.split(",")).map(String::trim).filter(s->!s.isEmpty())
            .map(Long::valueOf).filter(id->id>0).distinct().toList();
    }
    private com.antshorttv.querycache.QueryResultCache cache=com.antshorttv.querycache.QueryResultCache.disabled();
    @org.springframework.beans.factory.annotation.Autowired
    void setCache(com.antshorttv.querycache.QueryResultCache cache) {this.cache=cache;}
    private static final ScheduledExecutorService HEARTBEATS = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "ark-asset-lease"); thread.setDaemon(true); return thread;
    });

    public ArkAssetPool(JdbcTemplate jdbc, PlatformTransactionManager manager, ArkAssetClient client,
        ObjectMapper json, VirtualAvatarStorage storage,
        @Value("${ARK_ASSET_QUOTA_SCOPE:default}") String scope,
        @Value("${ARK_ASSET_PROJECT_NAMES:}") String projectNames,
        @Value("${ark.avatar.cleanup-enabled:true}") boolean cleanupEnabled) {
        this.jdbc=jdbc; this.tx=new TransactionTemplate(manager); this.client=client; this.json=json;
        this.storage=storage; this.scope=scope; this.cleanupEnabled=cleanupEnabled;
        this.configuredProjects=new LinkedHashSet<>();
        for (String name : projectNames.split(",")) if (!name.isBlank()) configuredProjects.add(name.trim());
    }

    public boolean configured() { return client.configured(); }
    public ResourceVersion activeImage(long tenant,Long project,ArkImageSourceIdentity.Source source) {
        if(source==null || !client.configured())return null;
        var matches=jdbc.queryForList("select * from ark_managed_resource where scope_key=? and provider_project=? and tenant_id=? and (project_id=? or (project_id is null and ? is null)) and resource_type='ASSET' and owner_key=? and status='ACTIVE' and provider_id is not null and provider_id<>'' and source_descriptor_json is not null",
            scope,client.project(),tenant,project,project,source.identity());
        if(matches.isEmpty())return null;
        if(matches.size()!=1)throw new Waiting("图片来源映射无法唯一确认。");
        String identity=client.configurationIdentity();
        var accounts=jdbc.queryForList("select configuration_identity from ark_asset_scope where scope_key=?",String.class,scope);
        if(identity==null || identity.isBlank() || accounts.size()!=1 || !identity.equals(accounts.get(0)))
            throw new Waiting("素材账号配置已变化或尚未核实，禁止复用旧映射。");
        String descriptor=json.valueToTree(source).toString();
        requireRecoverySource(tenant,project,source.objectKey(),descriptor);
        try {
            if(!json.readTree(text(matches.get(0),"source_descriptor_json")).equals(json.valueToTree(source)))
                throw new ArkImageSourceIdentity.SourceChanged();
        } catch(java.io.IOException invalid) {throw new ArkImageSourceIdentity.SourceChanged();}
        return version(matches.get(0));
    }
    public void requireAccountIdentity() {
        String identity=client.configurationIdentity();
        if(identity==null || identity.isBlank())throw new Waiting("素材账号配置身份无法确认。");
        var stored=jdbc.queryForList("select configuration_identity from ark_asset_scope where scope_key=?",String.class,scope);
        if(stored.size()==1 && identity.equals(stored.get(0)))return;
        if(!stored.isEmpty() || jdbc.queryForObject("select count(*) from ark_managed_resource where scope_key=?",Long.class,scope)>0
            || jdbc.queryForObject("select count(*) from virtual_avatar_task where provider_asset_id is not null or provider_group_id is not null or phase in ('提交素材','创建素材组')",Long.class)>0)
            throw new Waiting("素材账号配置已变化或历史账号尚未核实，请先确认原账号身份。");
        try {jdbc.update("insert into ark_asset_scope(scope_key,configuration_identity) values(?,?)",scope,identity);}
        catch(DuplicateKeyException concurrent) {
            if(!identity.equals(jdbc.queryForObject("select configuration_identity from ark_asset_scope where scope_key=?",String.class,scope)))
                throw new Waiting("素材账号配置存在冲突，禁止接管旧资源。");
        }
    }
    /** Admit a whole storyboard before pinning partial inputs; serialize preparation to prevent quota deadlocks. */
    public void reserveRecovery(long recoveryId,int missingImages) throws Exception {
        reserveRecovery(recoveryId,() -> missingImages);
    }
    public void reserveRecovery(long recoveryId,String claimToken,List<JsonNode> images) throws Exception {
        var claim=recoveryClaim(recoveryId,claimToken);
        reserveRecoveryImages(recoveryId,claim.tenant(),claim.project(),images,claim);
    }
    public void reserveRecovery(long recoveryId,long tenant,long project,List<JsonNode> images) throws Exception {
        reserveRecoveryImages(recoveryId,tenant,project,images);
    }
    public void reserveFreeCreationRecovery(long recoveryId,long tenant,List<JsonNode> images) throws Exception {
        reserveRecoveryImages(recoveryId,tenant,null,images);
    }
    private void reserveRecoveryImages(long recoveryId,long tenant,Long project,List<JsonNode> images) throws Exception {
        reserveRecoveryImages(recoveryId,tenant,project,images,null);
    }
    private void reserveRecoveryImages(long recoveryId,long tenant,Long project,List<JsonNode> images,RecoveryClaim claim) throws Exception {
        List<ResourceVersion> ready=new ArrayList<>();
        reserveRecovery(recoveryId,() -> {
            Set<String> needed=new HashSet<>();
            for(JsonNode image:images) {
                requireRecoveryInput(claim,image);
                if(claim!=null && image instanceof com.fasterxml.jackson.databind.node.ObjectNode item
                    && image.path("avatarPrepared").asBoolean() && image.path("resourceId").canConvertToLong()) {
                    var current=row(image.path("resourceId").asLong());
                    var version=version(current);
                    long old=image.path("resourceGeneration").asLong(-1);
                    String oldId=image.path("providerAssetId").asText().replaceFirst("^asset://", "");
                    if(!scope.equals(image.path("providerScope").asText()) || !client.project().equals(image.path("providerProject").asText())
                        || version.generation()<old || (version.generation()==old && !Objects.equals(version.providerId(),oldId)))
                        throw new Waiting("原恢复素材代次待核实。");
                    if(version.generation()!=old || !"ACTIVE".equals(version.expectedStatus())) {
                        if((version.generation()==old && !"EVICTED".equals(version.expectedStatus()))
                            || !image.hasNonNull("sourceDescriptor") || !provenFrozenImage(tenant,project,image,current))
                            throw new Waiting("原恢复素材状态待核实，暂不重新入库。");
                        item.put("avatarPrepared",false);
                        item.remove(List.of("providerAssetId","resourceId","resourceGeneration","providerProject","providerScope"));
                    }
                }
                String existing=image.path("providerAssetId").asText("").replaceFirst("^asset://", "");
                if(!existing.isBlank()) {
                    Long owned=ownedId(existing,tenant,project);
                    requireFreeMappingSource(project,sourceDescriptor(image),owned);
                    if(owned==null)continue;
                    var found=row(owned);
                    if(!Set.of("EVICTED","FAILED").contains(text(found,"status"))) {
                        ready.add(version(found));continue;
                    }
                }
                requireRecoverySource(tenant,project,image.path("objectStoragePath").asText(null),sourceDescriptor(image));
                String owner=recoveryImageKey(recoveryId,tenant,project,image.path("objectStoragePath").asText(null),image.path("providerUrl").asText(null),sourceDescriptor(image),claim);
                var matches=jdbc.queryForList("select * from ark_managed_resource where scope_key=? and provider_project=? and resource_type='ASSET' and owner_key=?",scope,client.project(),owner);
                if(!matches.isEmpty() && !Set.of("EVICTED","FAILED","NEW").contains(text(matches.get(0),"status"))) {
                    ready.add(version(matches.get(0)));
                } else needed.add(owner);
            }
            return needed.size();
        },claim,() -> ready.stream().distinct().sorted(Comparator.comparingLong(ResourceVersion::id))
            .forEach(resource -> pin(resource,"recovery:"+recoveryId,null,recoveryId,null)));
    }
    private void reserveRecovery(long recoveryId,java.util.function.IntSupplier required) throws Exception {
        reserveRecovery(recoveryId,required,null,() -> {});
    }
    private void reserveRecovery(long recoveryId,java.util.function.IntSupplier required,RecoveryClaim claim,Runnable pinReady) throws Exception {
        requireAccountIdentity();
        int missingImages=required.getAsInt();
        if(claim!=null && missingImages==0) {
            tx.executeWithoutResult(s -> {lockRecoveryClaim(claim);pinReady.run();});
            return;
        }
        try(Lease lease=lock()) {
            tx.executeWithoutResult(s -> lockRecoveryClaim(claim));
            Long current=admittedRecovery();
            if(current!=null) {
                if(current==recoveryId) {
                    tx.executeWithoutResult(s -> {lockRecoveryClaim(claim);pinReady.run();});
                    return;
                }
                throw new Waiting(WaitReason.BATCH_ADMISSION,"正在准备其他视频的素材，请排队等待容量。");
            }
            Inventory inventory=inventory(lease);reconcile(inventory);
            int target=Math.min(40,50-missingImages);
            if(cleanupEnabled && occupied(inventory,true)+missingImages>45) {
                reclaim(inventory,true,target,lease);inventory=inventory(lease,false);
            }
            if(occupied(inventory,true)+missingImages>50)
                throw new Waiting(WaitReason.ASSET_CAPACITY,"火山素材容量不足以准备当前视频，等待安全清理或其他任务完成。");
            tx.executeWithoutResult(s -> {
                lockRecoveryClaim(claim);
                pinReady.run();
                jdbc.update("update ark_asset_scope set admitted_recovery_id=? where scope_key=? and lease_token=?",recoveryId,scope,lease.token);
            });
        }
    }
    public void releaseRecovery(long recoveryId) {
        jdbc.update("update ark_asset_scope set admitted_recovery_id=null where scope_key=? and admitted_recovery_id=?",scope,recoveryId);
    }
    private Long admittedRecovery() {
        Long owner=jdbc.queryForObject("select admitted_recovery_id from ark_asset_scope where scope_key=?",Long.class,scope);
        if(owner!=null && jdbc.queryForObject("select count(*) from seedance_avatar_recovery where id=? and status in ('PENDING','RUNNING')",Long.class,owner)==0) {
            releaseRecovery(owner);return null;
        }
        return owner;
    }
    public String createManualGroup(long taskId, String name) throws Exception {
        return createResource(resource("GROUP", "manual-group:"+taskId, null, null, null, null, name), null);
    }
    public String createManualGroup(long taskId,String name,String claimToken) throws Exception {
        var tasks=jdbc.queryForList("select * from virtual_avatar_task where id=?",taskId);
        if(claimToken==null || tasks.size()!=1 || !Objects.equals(claimToken,tasks.get(0).get("claim_token"))
            || !client.project().equals(text(tasks.get(0),"provider_project")))
            throw new Waiting("手动素材任务领取或供应商项目已变化。");
        var task=tasks.get(0);
        return createResource(resource("GROUP","manual-group:"+taskId,((Number)task.get("tenant_id")).longValue(),
            ((Number)task.get("project_id")).longValue(),null,null,name),null,null,task);
    }
    public String createManualAsset(long taskId, String group, String name, String url) throws Exception {
        return createManualAsset(taskId,0,group,name,url);
    }
    public String createManualAsset(long taskId,int attempt,String group,String name,String url) throws Exception {
        return createManualAsset(taskId,attempt,group,name,url,null);
    }
    public String reuseManualAsset(long taskId,String claimToken) {
        requireAccountIdentity();
        var task=jdbc.queryForMap("select * from virtual_avatar_task where id=?",taskId);
        if(!Objects.equals(claimToken,task.get("claim_token")) || !client.project().equals(text(task,"provider_project")))
            throw new Waiting("手动素材任务领取或供应商项目已变化。");
        String descriptor=text(task,"source_descriptor_json");
        if(descriptor.isBlank())return null;
        requireFrozenSource(task);
        var matches=jdbc.queryForList("select * from ark_managed_resource where scope_key=? and provider_project=? and resource_type='ASSET' and owner_key=?",
            scope,client.project(),descriptorIdentity(descriptor));
        if(matches.isEmpty())return null;
        var resource=matches.get(0);
        if(!descriptor.equals(text(resource,"source_descriptor_json")))throw new ArkImageSourceIdentity.SourceChanged();
        if(Set.of("ACTIVE","PROCESSING","UNKNOWN","SUBMITTING").contains(text(resource,"status"))) {
            String asset=reuseResource(resource,task,null);
            if(asset.isBlank())throw new Waiting("上次素材提交结果待确认，已保留原素材关联。");
            return asset;
        }
        return null;
    }
    public String createManualAsset(long taskId,int attempt,String group,String name,String url,String claimToken) throws Exception {
        var tasks=jdbc.queryForList("select * from virtual_avatar_task where id=?",taskId);
        var task=tasks.isEmpty()?null:tasks.get(0);
        if(claimToken!=null && (task==null || !claimToken.equals(task.get("claim_token"))))
            throw new Waiting("手动素材任务领取已变化，禁止继续提交。");
        if(task!=null && (((Number)task.get("ingestion_attempt")).intValue()!=attempt || !client.project().equals(text(task,"provider_project"))))
            throw new Waiting("手动素材任务或供应商项目已变化。");
        Long tenant=task==null?null:((Number)task.get("tenant_id")).longValue();
        Long project=task==null?null:((Number)task.get("project_id")).longValue();
        String owner="manual-asset:"+taskId+":"+attempt;
        if(task!=null && !text(task,"source_descriptor_json").isBlank()) {
            requireFrozenSource(task);
            owner=descriptorIdentity(text(task,"source_descriptor_json"));
        }
        long resource=resource("ASSET",owner,tenant,project,task==null?null:nullable(task,"source_storage_path"),url,name);
        if(task!=null && !text(task,"source_descriptor_json").isBlank())tx.executeWithoutResult(s -> {
            lockManualTask(task,null);
            var current=jdbc.queryForMap("select * from ark_managed_resource where id=? for update",resource);
            String frozen=text(task,"source_descriptor_json"),stored=text(current,"source_descriptor_json");
            if(!stored.isBlank() && !stored.equals(frozen))throw new ArkImageSourceIdentity.SourceChanged();
            requireFrozenSource(task);
            if(stored.isBlank())jdbc.update("update ark_managed_resource set source_descriptor_json=? where id=?",frozen,resource);
            if(Set.of("SUBMITTING","UNKNOWN","PROCESSING","ACTIVE").contains(text(current,"status"))) {
                lockManualTask(task,version(current));
                linkManualTask(task,current);
            }
        });
        return createResource(resource,group,null,task);
    }
    private void requireFrozenSource(Map<String,Object> row) {
        String descriptor=text(row,"source_descriptor_json");
        if(descriptor.isBlank())return;
        if(imageSources==null)throw new ArkImageSourceIdentity.SourceChanged();
        Long tenant=row.get("tenant_id") instanceof Number n?n.longValue():null;
        Long project=row.get("project_id") instanceof Number n?n.longValue():null;
        if(tenant==null)throw new ArkImageSourceIdentity.SourceChanged();
        requireRecoverySource(tenant,project,text(row,"source_storage_path"),descriptor);
    }
    private String sourceDescriptor(JsonNode reference) {
        return reference.hasNonNull("sourceDescriptor")?reference.path("sourceDescriptor").toString():null;
    }
    private String descriptorIdentity(String descriptor) {
        try {
            String identity=json.readTree(descriptor).path("identity").asText("");
            if(!identity.startsWith("image-source:"))throw new ArkImageSourceIdentity.SourceChanged();
            return identity;
        } catch(com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new ArkImageSourceIdentity.SourceChanged();
        }
    }
    private String recoveryImageKey(long recovery,long tenant,Long project,String path,String url,String descriptor,RecoveryClaim claim) {
        String legacy=imageKey(tenant,project,path,url);
        if(claim!=null) {
            var linked=jdbc.queryForList("select r.*,c.resource_generation consumer_generation from ark_managed_resource r join ark_asset_consumer c on c.resource_id=r.id where c.recovery_id=? and r.scope_key=? and r.provider_project=? and r.resource_type='ASSET' and r.owner_key=?",
                recovery,scope,client.project(),legacy);
            if(!linked.isEmpty()) {
                var previous=linked.get(0);
                if(linked.size()!=1 || descriptor!=null || !Objects.equals(previous.get("generation"),previous.get("consumer_generation"))
                    || !Objects.equals(previous.get("tenant_id"),tenant) || !Objects.equals(previous.get("project_id"),project))
                    throw new Waiting("原恢复素材关联待核实，禁止另建素材。");
                return legacy;
            }
        }
        if(descriptor!=null && !descriptor.isBlank())return descriptorIdentity(descriptor);
        // Historical path-only mappings are not evidence for a new recovery's source.
        return claim==null?legacy:"recovery-image:"+recovery+":"+digest(legacy);
    }
    private void requireRecoverySource(long tenant,Long project,String path,String descriptor) {
        if(descriptor==null || descriptor.isBlank())return;
        if(imageSources==null || path==null)throw new ArkImageSourceIdentity.SourceChanged();
        imageSources.requireDescriptor(tenant,project,path.startsWith("/")?path.substring(1):path,descriptor);
    }
    private void requireRecoveryInput(RecoveryClaim claim,JsonNode image) {
        if(claim==null || claim.project()!=null)return;
        if(imageSources==null && !image.hasNonNull("sourceDescriptor"))return;
        if(imageSources==null || claim.creation()==null)throw new ArkImageSourceIdentity.SourceChanged();
        imageSources.requireFreeCreationInput(claim.tenant(),claim.creation(),image);
    }
    private void requireFreeMappingSource(Long project,String descriptor,Long resource) {
        if(project!=null || descriptor==null)return;
        if(resource==null)throw new ArkImageSourceIdentity.SourceChanged();
        try {
            if(!json.readTree(descriptor).equals(json.readTree(text(row(resource),"source_descriptor_json"))))throw new ArkImageSourceIdentity.SourceChanged();
        } catch(java.io.IOException invalid) {throw new ArkImageSourceIdentity.SourceChanged();}
    }
    public boolean groupUsable(String group) {
        requireAccountIdentity();
        return jdbc.queryForObject("select count(*) from ark_managed_resource where scope_key=? and resource_type='GROUP' and provider_id=? and status in ('EVICTED','DELETING')",Long.class,scope,group)==0;
    }
    public boolean manualGroupUsable(long taskId,String claimToken,String group) {
        requireAccountIdentity();
        return Boolean.TRUE.equals(tx.execute(s -> {
            var task=jdbc.queryForMap("select * from virtual_avatar_task where id=? for update",taskId);
            if(claimToken==null || !claimToken.equals(task.get("claim_token")) || !client.project().equals(text(task,"provider_project")))
                throw new Waiting("手动素材任务领取或供应商项目已变化。");
            lockManualTask(task,null);
            boolean linked=task.get("group_resource_id")!=null;
            var resources=linked
                ?jdbc.queryForList("select * from ark_managed_resource where id=? for update",task.get("group_resource_id"))
                :jdbc.queryForList("select * from ark_managed_resource where resource_type='GROUP' and provider_project=? and provider_id=? order by id for update",task.get("provider_project"),group);
            if(resources.isEmpty() && !linked)return true; // Legacy ID-only group remains unclaimed.
            if(resources.size()!=1)throw new Waiting("手动素材组归属无法唯一确认。");
            var resource=resources.get(0);
            if(!"GROUP".equals(text(resource,"resource_type")) || !scope.equals(text(resource,"scope_key"))
                || !Objects.equals(resource.get("provider_project"),task.get("provider_project"))
                || !group.equals(text(resource,"provider_id")))throw new Waiting("手动素材组作用域或句柄已变化。");
            if(linked)lockManualGroup(task,version(resource));
            boolean legacy= !linked && resource.get("tenant_id")==null && resource.get("project_id")==null;
            if(!legacy && (!Objects.equals(resource.get("tenant_id"),task.get("tenant_id"))
                || !Objects.equals(resource.get("project_id"),task.get("project_id"))))throw new Waiting("手动素材组归属与任务不一致。");
            if("EVICTED".equals(text(resource,"status"))) {
                if(linked)jdbc.update("update virtual_avatar_task set group_resource_id=null,group_resource_generation=null,group_resource_scope=null where id=?",taskId);
                return false;
            }
            if(!"ACTIVE".equals(text(resource,"status")))throw new Waiting("素材组尚未就绪，等待原操作核实。");
            if(!legacy)linkManualGroup(task,resource);
            return true;
        }));
    }
    public ResourceVersion manualVersion(long taskId) {
        requireAccountIdentity();
        return tx.execute(s -> {
            var task=jdbc.queryForMap("select * from virtual_avatar_task where id=? for update",taskId);
            String asset=text(task,"provider_asset_id");
            if(asset.isBlank())throw new Waiting("素材提交结果尚待确认。");
            if(task.get("resource_id")!=null) {
                var linked=jdbc.queryForList("select * from ark_managed_resource where id=? for update",task.get("resource_id"));
                if(linked.size()!=1)throw new Waiting("手动素材关联已失效，等待核实。");
                var resource=linked.get(0);
                if(!Objects.equals(resource.get("generation"),task.get("resource_generation"))
                    || !Objects.equals(resource.get("scope_key"),task.get("resource_scope"))
                    || !scope.equals(text(task,"resource_scope"))
                    || !Objects.equals(resource.get("provider_project"),task.get("provider_project"))
                    || !asset.equals(text(resource,"provider_id"))
                    || !Objects.equals(resource.get("tenant_id"),task.get("tenant_id"))
                    || !Objects.equals(resource.get("project_id"),task.get("project_id")))
                    throw new Waiting("手动素材代次或归属已变化，禁止接管新代素材。");
                return version(resource);
            }
            adopt(task,"ASSET","provider_asset_id",text(task,"provider_group_id"));
            var matches=jdbc.queryForList("select * from ark_managed_resource where scope_key=? and provider_project=? and resource_type='ASSET' and provider_id=? for update",scope,task.get("provider_project"),asset);
            if(matches.size()!=1)throw new Waiting("手动素材归属无法唯一确认。");
            var resource=matches.get(0);
            if(resource.get("tenant_id")==null && resource.get("project_id")==null
                && ("manual-asset:"+taskId+":"+task.get("ingestion_attempt")).equals(text(resource,"owner_key"))) {
                jdbc.update("update ark_managed_resource set tenant_id=?,project_id=? where id=?",task.get("tenant_id"),task.get("project_id"),resource.get("id"));
                resource=row(((Number)resource.get("id")).longValue());
            }
            if(!Objects.equals(resource.get("tenant_id"),task.get("tenant_id")) || !Objects.equals(resource.get("project_id"),task.get("project_id")))
                throw new Waiting("手动素材归属与任务不一致。");
            jdbc.update("update virtual_avatar_task set resource_id=?,resource_generation=?,resource_scope=? where id=?",
                resource.get("id"),resource.get("generation"),scope,taskId);
            return version(resource);
        });
    }
    public ArkAssetClient.Asset query(ResourceVersion expected) throws Exception {
        requireAccountIdentity();
        if(!scope.equals(expected.scope()))throw new Waiting("素材账号作用域与当前配置不一致。");
        var captured=row(expected.id());
        if(!version(captured).equals(expected))throw new Waiting("素材代次已变化，等待重新确认。");
        return queryResource(captured,expected.providerId());
    }
    public void lockActive(ResourceVersion expected) {
        requireAccountIdentity();
        if(!scope.equals(expected.scope()))throw new Waiting("素材账号作用域与当前配置不一致。");
        var captured=jdbc.queryForMap("select * from ark_managed_resource where id=? for update",expected.id());
        var active=new ResourceVersion(expected.id(),expected.scope(),expected.providerProject(),expected.generation(),expected.operationToken(),expected.providerId(),"ACTIVE");
        if(!version(captured).equals(active))throw new Waiting("素材代次已变化，结果未绑定。");
    }

    public PreparedAsset prepareRecoveryImage(long recoveryId,String claimToken,JsonNode reference) throws Exception {
        var claim=recoveryClaim(recoveryId,claimToken);
        requireRecoveryInput(claim,reference);
        return prepareImageInScope(recoveryId,claim.tenant(),claim.project(),
            reference.path("displayName").asText("参考图片"),reference.path("objectStoragePath").asText(null),
            reference.path("providerUrl").asText(reference.path("rawUrl").asText(null)),reference.path("providerAssetId").asText(null),claim,sourceDescriptor(reference));
    }

    public PreparedAsset prepareImage(long recoveryId, long tenant, long project, String label,
        String path, String url, String existingAssetId) throws Exception {
        return prepareImageInScope(recoveryId,tenant,project,label,path,url,existingAssetId,null,null);
    }
    public PreparedAsset prepareFreeCreationImage(long recoveryId,long tenant,String label,
        String path,String url,String existingAssetId) throws Exception {
        return prepareImageInScope(recoveryId,tenant,null,label,path,url,existingAssetId,null,null);
    }
    private PreparedAsset prepareImageInScope(long recoveryId,long tenant,Long project,String label,
        String path,String url,String existingAssetId,RecoveryClaim claim,String descriptor) throws Exception {
        requireAccountIdentity();
        if (existingAssetId!=null && !existingAssetId.isBlank()) {
            String id=existingAssetId.replaceFirst("^asset://", "");
            Long owned=ownedId(id,tenant,project);
            requireFreeMappingSource(project,descriptor,owned);
            var queried=owned==null?null:row(owned);
            if(queried==null || !"EVICTED".equals(text(queried,"status"))) {
                try {
                    var existing=queried==null?client.getAsset(client.project(),id):queryResource(queried,id);
                    tx.executeWithoutResult(s -> lockRecoveryClaim(claim));
                    if ("Active".equals(existing.status())) {
                        if (owned==null || !"EVICTED".equals(text(row(owned),"status"))) {
                            return owned==null?new PreparedAsset(null,id,"Active"):prepared(recoveryId,queried,id,"Active",claim);
                        }
                    }
                    if ("Processing".equals(existing.status())) {
                        return owned==null?new PreparedAsset(null,id,"Processing"):prepared(recoveryId,queried,id,"Processing",claim);
                    }
                    if ("Failed".equals(existing.status())) throw new IllegalStateException("参考图片素材处理失败："+ArkAssetClient.safeCode(existing.errorCode()));
                } catch (ArkAssetClient.ProviderException e) {
                    if (!notFound(e)) throw e;
                }
            }
        }
        if ((path==null || path.isBlank()) && (url==null || url.isBlank() || url.startsWith("asset://")))
            throw new IllegalStateException("参考图片原文件不可用，无法重新入库。");
        requireRecoverySource(tenant,project,path,descriptor);
        String key=recoveryImageKey(recoveryId,tenant,project,path,url,descriptor,claim);
        long resource=resource("ASSET",key,tenant,project,path,url,label);
        if(descriptor!=null)tx.executeWithoutResult(s -> {
            lockRecoveryClaim(claim);
            var current=jdbc.queryForMap("select * from ark_managed_resource where id=? for update",resource);
            String stored=text(current,"source_descriptor_json");
            if(!stored.isBlank() && !stored.equals(descriptor))throw new ArkImageSourceIdentity.SourceChanged();
            requireRecoverySource(tenant,project,path,descriptor);
            if(stored.isBlank())jdbc.update("update ark_managed_resource set source_descriptor_json=? where id=?",descriptor,resource);
        });
        pinRecovery(version(row(resource)),recoveryId,claim);
        var row=row(resource);
        String id=text(row,"provider_id");
        if (id.isBlank() || "EVICTED".equals(text(row,"status"))) {
            long group=resource("GROUP","shared-group",null,null,null,null,"分镜虚拟人像");
            id=createResource(resource,createResource(group,null,recoveryId,null,claim,null,tenant,project),recoveryId,null,claim);
        }
        var queried=row(resource);
        ArkAssetClient.Asset result;
        try {result=queryResource(queried,id);}
        catch(ArkAssetClient.ProviderException missing) {
            if(notFound(missing)) throw new Waiting("旧素材已失效，正在重新入库。");
            throw missing;
        }
        if ("Failed".equals(result.status())) {
            throw new IllegalStateException("参考图片素材处理失败："+ArkAssetClient.safeCode(result.errorCode()));
        }
        return prepared(recoveryId,queried,id,result.status(),claim);
    }

    /** Called inside the video creation transaction; deletion claims lock the same rows. */
    public void pinVideo(long taskId, JsonNode snapshot) { pinVideo(taskId,snapshot,true); }
    public void pinVideo(long taskId, JsonNode snapshot,boolean consumeSingleShotTail) {
        pinMedia(taskId,null,snapshot,false,consumeSingleShotTail);
    }
    public void pinFreeCreation(long creationId, JsonNode snapshot) { pinMedia(null,creationId,snapshot,false,false); }
    public void requireVideoPins(long taskId, JsonNode snapshot) { pinMedia(taskId,null,snapshot,true,false); }
    private Map<String,Object> lockQueuedVideo(long taskId,String claimToken,JsonNode snapshot) {
        var tasks=jdbc.queryForList("select tenant_id,project_id,"+VideoSnapshots.BODY+" request_snapshot_json from ai_video_task t where id=? and execution_token=? and execution_timeout_at>now() and status='PENDING' and execution_phase='VIDEO_SUBMIT' and external_task_id is null and deleted_at is null for update",taskId,claimToken);
        if(tasks.size()!=1)throw new Waiting("原视频任务已失去提交执行权。");
        var task=tasks.get(0);
        try {
            if(!snapshot.equals(json.readTree(VideoSnapshots.require(taskId,text(task,"request_snapshot_json")))))throw new Waiting("原视频任务快照已变化。");
        } catch(java.io.IOException invalid) {throw new Waiting("原视频任务快照无法确认。");}
        return task;
    }
    private boolean frozenVideoImage(JsonNode ref) {
        return ref.hasNonNull("sourceDescriptor") && "IMAGE".equals(ref.path("reference").path("mediaType").asText())
            && !"CONTINUATION".equals(ref.path("reference").path("bindingRole").asText())
            && ref.path("resourceId").canConvertToLong() && ref.path("resourceGeneration").canConvertToLong()
            && scope.equals(ref.path("providerScope").asText()) && client.project().equals(ref.path("providerProject").asText());
    }
    private boolean provenVideoImage(long taskId,Map<String,Object> task,JsonNode image,Map<String,Object> resource) {
        return provenFrozenImage(((Number)task.get("tenant_id")).longValue(),((Number)task.get("project_id")).longValue(),image,resource)
            && jdbc.queryForObject("select count(*) from ark_asset_consumer where resource_id=? and resource_generation=? and consumer_key=? and video_task_id=? and recovery_id is null and free_creation_id is null",
                Long.class,image.path("resourceId").asLong(),image.path("resourceGeneration").asLong(),"video:"+taskId,taskId)==1L;
    }
    private boolean provenFrozenImage(long tenant,Long project,JsonNode image,Map<String,Object> resource) {
        long id=image.path("resourceId").asLong(), old=image.path("resourceGeneration").asLong();
        String previous=image.path("providerAssetId").asText().replaceFirst("^asset://", "");
        String descriptor=sourceDescriptor(image);
        if(previous.isBlank() || !scope.equals(text(resource,"scope_key")) || !client.project().equals(text(resource,"provider_project"))
            || !"ASSET".equals(text(resource,"resource_type")) || !Objects.equals(tenant,resource.get("tenant_id"))
            || !Objects.equals(project,resource.get("project_id"))
            || !descriptorIdentity(descriptor).equals(text(resource,"owner_key")) || !descriptor.equals(text(resource,"source_descriptor_json")))return false;
        if(jdbc.queryForObject("select count(*) from ark_resource_operation where resource_id=? and resource_generation=? and action='CREATE' and scope_key=? and provider_project=? and provider_id=? and status='SUCCEEDED'",
            Long.class,id,old,scope,client.project(),previous)!=1L)return false;
        requireAccountIdentity();
        requireRecoverySource(tenant,project,image.path("objectStoragePath").asText(null),descriptor);
        requireFrozenSource(resource);
        return true;
    }

    /** Returns null while the current step is waiting; only the execution copy may change. */
    public JsonNode prepareRunImages(long tenant,long project,long run,long shot,JsonNode snapshot,Runnable guard) {
        JsonNode execution=snapshot.deepCopy();
        var resources=new TreeMap<Long,List<com.fasterxml.jackson.databind.node.ObjectNode>>();
        for(var ref:execution.path("references")) {
            if(frozenVideoImage(ref)) resources.computeIfAbsent(ref.path("resourceId").asLong(),key->new ArrayList<>())
                .add((com.fasterxml.jackson.databind.node.ObjectNode)ref);
        }
        boolean pending=false;
        for(var entry:resources.entrySet()) {
            long id=entry.getKey();
            var before=tx.execute(s -> {
                guard.run();
                var rows=jdbc.queryForList("select * from ark_managed_resource where id=? for update",id);
                if(rows.size()!=1)throw new ArkImageSourceIdentity.SourceChanged();
                var current=rows.get(0);
                var v=version(current);
                for(var image:entry.getValue()) {
                    long old=image.path("resourceGeneration").asLong();
                    if(v.generation()<old || !provenFrozenImage(tenant,project,image,current)
                        || (v.generation()==old && !Objects.equals(v.providerId(),image.path("providerAssetId").asText().replaceFirst("^asset://",""))))
                        throw new ArkImageSourceIdentity.SourceChanged();
                }
                if(jdbc.queryForObject("select count(*) from video_continuation_image_waiter where run_id=? and storyboard_id=? and resource_id=?",Long.class,run,shot,id)==0L)
                    jdbc.update("insert into video_continuation_image_waiter(run_id,storyboard_id,resource_id) values(?,?,?)",run,shot,id);
                return v;
            });
            if("ACTIVE".equals(before.expectedStatus()) && before.providerId()!=null && !before.providerId().isBlank()) {
                for(var image:entry.getValue()) {
                    if(before.generation()>image.path("resourceGeneration").asLong())
                        image.put("providerAssetId",before.providerId()).put("resourceGeneration",before.generation());
                }
            } else {
                prepareRunImage(tenant,project,id,before,guard);
                pending=true;
            }
        }
        return pending?null:execution;
    }

    private void prepareRunImage(long tenant,long project,long id,ResourceVersion before,Runnable guard) {
        if("FAILED".equals(before.expectedStatus())) throw new com.antshorttv.common.BusinessException(
            com.antshorttv.common.ErrorCode.VALIDATION_ERROR,"原参考图片入库处理失败，未提交视频。");
        try {
            if(Set.of("EVICTED","NEW").contains(before.expectedStatus())) {
                Runnable declaration=() -> {
                    guard.run();
                    var current=jdbc.queryForMap("select * from ark_managed_resource where id=? for update",id);
                    if(!before.equals(version(current)))throw new Waiting("原参考图片代次已变化。");
                };
                long group=resource("GROUP","shared-group",null,null,null,null,"分镜虚拟人像");
                String groupId=createResource(group,null,null,null,null,declaration,tenant,project);
                createResource(id,groupId,null,null,null,declaration);
            }
            var current=row(id);
            if("PROCESSING".equals(text(current,"status")))queryResource(current,text(current,"provider_id"));
        } catch(ArkImageSourceIdentity.SourceChanged | com.antshorttv.common.BusinessException blocked) {throw blocked;}
        catch(ArkAssetClient.ProviderException provider) {
            if(provider.definitive() && !notFound(provider))throw new com.antshorttv.common.BusinessException(
                com.antshorttv.common.ErrorCode.VALIDATION_ERROR,"原参考图片入库被拒绝，未提交视频。");
        } catch(InterruptedException interrupted) {Thread.currentThread().interrupt();}
        catch(Exception unresolved) { /* Persisted pool operations decide when another attempt is safe. */ }
    }
    public boolean prepareQueuedVideoImages(long taskId,String claimToken,JsonNode snapshot) {
        var seen=new HashSet<Long>();
        boolean preparing=false;
        for(var image:snapshot.path("references")) {
            if(!frozenVideoImage(image))continue;
            long id=image.path("resourceId").asLong(), old=image.path("resourceGeneration").asLong();
            if(!seen.add(id))continue;
            var candidate=tx.execute(s -> {
                var task=lockQueuedVideo(taskId,claimToken,snapshot);
                var rows=jdbc.queryForList("select * from ark_managed_resource where id=? for update",id);
                if(rows.size()!=1)return null;
                var current=rows.get(0);
                var v=version(current);
                if((v.generation()==old && "EVICTED".equals(v.expectedStatus())
                    && Objects.equals(v.providerId(),image.path("providerAssetId").asText().replaceFirst("^asset://","")))
                    || (v.generation()>old && Set.of("ACTIVE","PROCESSING","UNKNOWN","SUBMITTING").contains(v.expectedStatus()))) {
                    if(provenVideoImage(taskId,task,image,current))return current;
                }
                return null;
            });
            if(candidate==null)continue;
            preparing=true;
            var before=version(candidate);
            Runnable guard=() -> {
                com.antshorttv.project.ProjectProductionAdmission.lockWritable(jdbc,
                    ((Number)candidate.get("tenant_id")).longValue(),((Number)candidate.get("project_id")).longValue());
                var task=lockQueuedVideo(taskId,claimToken,snapshot);
                var current=jdbc.queryForMap("select * from ark_managed_resource where id=? for update",id);
                if(!before.equals(version(current)) || !provenVideoImage(taskId,task,image,current))
                    throw new Waiting("素材准备条件已变化，等待重新确认。");
            };
            try {
                if("EVICTED".equals(before.expectedStatus())) {
                    tx.executeWithoutResult(s -> guard.run());
                    long group=resource("GROUP","shared-group",null,null,null,null,"分镜虚拟人像");
                    String groupId=createResource(group,null,null,null,null,guard);
                    createResource(id,groupId,null,null,null,guard);
                } else if(!"PROCESSING".equals(before.expectedStatus()))continue;
                var current=row(id);
                if("PROCESSING".equals(text(current,"status")))queryResource(current,text(current,"provider_id"));
                if("FAILED".equals(text(row(id),"status")))return false;
            } catch(ArkImageSourceIdentity.SourceChanged | com.antshorttv.common.BusinessException blocked) {throw blocked;}
            catch(ArkAssetClient.ProviderException provider) {
                String code=provider.code().toLowerCase(Locale.ROOT);
                if(provider.definitive() && !notFound(provider) && !code.contains("429") && !code.contains("quota")
                    && !code.contains("limit") && !code.contains("exceed"))return false;
            } catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new Waiting("素材准备已中断。");
            } catch(Exception unresolved) { /* The persisted operation, not a transport failure, decides whether creation can resume. */ }
        }
        return preparing;
    }
    public JsonNode adoptReadyVideoImages(long taskId,String claimToken,JsonNode snapshot) {
        return tx.execute(s -> {
            var task=lockQueuedVideo(taskId,claimToken,snapshot);
            // Take all explicitly frozen resource locks in the same order as pin verification.
            var frozenIds=new TreeSet<Long>();
            for(var ref:snapshot.path("references"))if(ref.path("resourceId").canConvertToLong())frozenIds.add(ref.path("resourceId").asLong());
            for(long id:frozenIds)jdbc.queryForList("select id from ark_managed_resource where id=? for update",id);
            JsonNode updated=snapshot.deepCopy();
            var images=new ArrayList<com.fasterxml.jackson.databind.node.ObjectNode>();
            for(var ref:updated.path("references")) {
                if(ref instanceof com.fasterxml.jackson.databind.node.ObjectNode item && frozenVideoImage(ref))images.add(item);
            }
            images.sort(Comparator.comparingLong(ref -> ref.path("resourceId").asLong()));
            var moves=new LinkedHashMap<Long,Long>();
            var generations=new HashMap<Long,Long>();
            for(var image:images) {
                long id=image.path("resourceId").asLong(), old=image.path("resourceGeneration").asLong();
                String previous=image.path("providerAssetId").asText().replaceFirst("^asset://", "");
                if(previous.isBlank())continue;
                var rows=jdbc.queryForList("select * from ark_managed_resource where id=? and scope_key=? and provider_project=? and tenant_id=? and project_id=? and resource_type='ASSET' for update",
                    id,scope,client.project(),task.get("tenant_id"),task.get("project_id"));
                if(rows.size()!=1)continue;
                var resource=rows.get(0);
                var ready=version(resource);
                if(ready.generation()<=old || !"ACTIVE".equals(ready.expectedStatus()) || text(resource,"provider_id").isBlank() || previous.equals(ready.providerId()))continue;
                if(!provenVideoImage(taskId,task,image,resource))continue;
                moves.put(id,ready.generation());
                generations.put(id,old);
                image.put("providerAssetId",ready.providerId()).put("resourceGeneration",ready.generation());
            }
            if(moves.isEmpty())return snapshot;
            for(var move:moves.entrySet()) {
                long id=move.getKey();
                if(jdbc.update("update ark_asset_consumer set resource_generation=? where resource_id=? and resource_generation=? and consumer_key=? and video_task_id=? and recovery_id is null and free_creation_id is null",
                    move.getValue(),id,generations.get(id),"video:"+taskId,taskId)!=1)throw new Waiting("视频的原素材占用已失效，请重新准备。");
            }
            requireVideoPins(taskId,updated);
            lockQueuedVideo(taskId,claimToken,snapshot);
            VideoSnapshots.replaceLocked(jdbc,taskId,text(task,"request_snapshot_json"),updated.toString());
            return updated;
        });
    }
    public void releaseFreeCreation(long creationId) {
        jdbc.update("delete from ark_asset_consumer where free_creation_id=?",creationId);
    }
    private record MediaPin(ResourceVersion version,String tailOwner) {}
    private void pinMedia(Long taskId,Long creationId,JsonNode snapshot,boolean verifyOnly,boolean consumeSingleShotTail) {
        var owners=taskId!=null
            ?jdbc.queryForList("select tenant_id,project_id from ai_video_task where id=?",taskId)
            :jdbc.queryForList("select tenant_id,null as project_id from free_creation where id=?",creationId);
        if(owners.size()!=1)throw new Waiting("视频任务归属无法确认。");
        var owner=owners.get(0);
        List<MediaPin> selectedPins=new ArrayList<>();
        for (JsonNode ref : snapshot.path("references")) {
            if(creationId!=null) {
                if(imageSources!=null)imageSources.requireFreeCreationInput(((Number)owner.get("tenant_id")).longValue(),creationId,ref);
                else if(ref.hasNonNull("sourceDescriptor"))throw new ArkImageSourceIdentity.SourceChanged();
            }
            String id=ref.path("providerAssetId").asText("").replaceFirst("^asset://", "");
            if (id.isBlank()) continue;
            if(!ref.path("providerScope").asText("").isBlank() && !scope.equals(ref.path("providerScope").asText()))
                throw new Waiting("素材账号作用域已变化，请恢复原配置或重新准备。");
            var known=jdbc.queryForList("select * from ark_managed_resource where scope_key=? and resource_type='ASSET' and provider_id=?",scope,id);
            if(known.isEmpty() && jdbc.queryForObject("select count(*) from ark_managed_resource where resource_type='ASSET' and provider_id=?",Long.class,id)>0)
                throw new Waiting("素材属于其他账号作用域，禁止作为外部素材引用。");
            if(known.isEmpty() && taskId!=null) {
                var manual=jdbc.queryForList("select * from virtual_avatar_task where provider_asset_id=? and tenant_id=? and project_id=?",id,owner.get("tenant_id"),owner.get("project_id"));
                if(!manual.isEmpty()) {
                    if(verifyOnly)throw new Waiting("历史受管素材缺少原占用，请重新准备。");
                    requireAccountIdentity();
                    for(var task:manual)adopt(task,"ASSET","provider_asset_id",text(task,"provider_group_id"));
                }
                known=jdbc.queryForList("select * from ark_managed_resource where scope_key=? and resource_type='ASSET' and provider_id=?",scope,id);
            }
            boolean tail=taskId!=null && "CONTINUATION".equals(ref.path("reference").path("bindingRole").asText());
            if(known.isEmpty()) {
                if(tail)throw new Waiting("参考视频副本已失效，请重新确认承接。");
                if(ref.hasNonNull("resourceId") || ref.hasNonNull("resourceGeneration"))
                    throw new Waiting("受管素材已失效，请重新准备。");
                continue;
            }
            requireAccountIdentity();
            String project=ref.path("providerProject").asText("");
            var candidates=known.stream().filter(r -> Objects.equals(r.get("tenant_id"),owner.get("tenant_id")) && Objects.equals(r.get("project_id"),owner.get("project_id")))
                .filter(r -> project.isBlank() || project.equals(text(r,"provider_project"))).toList();
            if(candidates.size()!=1)throw new Waiting("素材归属或供应商项目无法唯一确认。");
            var selected=candidates.get(0);
            if(creationId!=null && ref.hasNonNull("sourceDescriptor") && !ref.path("sourceDescriptor").toString().equals(text(selected,"source_descriptor_json")))
                throw new ArkImageSourceIdentity.SourceChanged();
            var expected=version(selected);
            if(ref.hasNonNull("resourceGeneration") && ref.path("resourceGeneration").asLong(-1)!=expected.generation()
                || ref.hasNonNull("resourceId") && ref.path("resourceId").asLong(-1)!=expected.id())
                throw new Waiting("素材代次已变化，请重新准备。");
            if(tail && !text(selected,"owner_key").startsWith("tail-video:"))throw new Waiting("参考视频归属无效。");
            selectedPins.add(new MediaPin(expected,tail?text(selected,"owner_key"):null));
        }
        selectedPins.sort(Comparator.comparingLong(p -> p.version().id()));
        tx.executeWithoutResult(s -> {
            for(var selected:selectedPins) {
                if(verifyOnly) {
                    var expected=selected.version();
                    var rows=jdbc.queryForList("select * from ark_managed_resource where id=? for update",expected.id());
                    if(rows.size()!=1 || !version(rows.get(0)).equals(expected) || !"ACTIVE".equals(expected.expectedStatus())
                        || jdbc.queryForList("select resource_generation from ark_asset_consumer where resource_id=? and consumer_key=? and video_task_id=? and resource_generation=? for update",
                            expected.id(),"video:"+taskId,taskId,expected.generation()).isEmpty())
                        throw new Waiting("视频的原素材占用已失效，请重新准备。");
                    continue;
                }
                pin(selected.version(),creationId==null?"video:"+taskId:"free-creation:"+creationId,taskId,null,creationId);
                if(consumeSingleShotTail && selected.tailOwner()!=null)jdbc.update("delete from continuation_tail_reservation where owner_key=? and storyboard_id=(select storyboard_id from ai_video_task where id=?)",selected.tailOwner(),taskId);
            }
        });
    }
    private Long ownedId(String id,long tenant,Long project) {
        var rows=jdbc.queryForList("select id,tenant_id,project_id from ark_managed_resource where scope_key=? and resource_type='ASSET' and provider_id=?",scope,id);
        if(rows.size()>1)throw new Waiting("素材供应商项目无法唯一确认。");
        if(!rows.isEmpty() && (!Objects.equals(rows.get(0).get("tenant_id"),tenant) || !Objects.equals(rows.get(0).get("project_id"),project)))
            throw new Waiting("素材归属与当前任务不一致。");
        return rows.isEmpty()?null:((Number)rows.get(0).get("id")).longValue();
    }
    private void pin(long resource, String key, Long video, Long recovery) { pin(resource,key,video,recovery,null); }
    private void pin(long resource, String key, Long video, Long recovery,Long creation) {
        pin(version(row(resource)),key,video,recovery,creation);
    }
    private void pin(ResourceVersion expected,String key,Long video,Long recovery,Long creation) {
        tx.executeWithoutResult(s -> {
            long resource=expected.id();
            var rows=jdbc.queryForList("select * from ark_managed_resource where id=? for update",resource);
            boolean consumer=video!=null || creation!=null;
            if (rows.isEmpty() || !version(rows.get(0)).equals(expected) || "DELETING".equals(expected.expectedStatus())
                || consumer && !"ACTIVE".equals(expected.expectedStatus()))
                throw new Waiting("素材已被回收，正在等待重新入库。");
            var existing=jdbc.queryForList("select resource_generation from ark_asset_consumer where resource_id=? and consumer_key=?",resource,key);
            if(existing.isEmpty())
                jdbc.update("insert into ark_asset_consumer(resource_id,consumer_key,video_task_id,recovery_id,free_creation_id,resource_generation) values(?,?,?,?,?,?)",resource,key,video,recovery,creation,expected.generation());
            else if(((Number)existing.get(0).get("resource_generation")).longValue()!=expected.generation())
                throw new Waiting("占用的素材代次已变化，禁止覆盖原占用。");
            jdbc.update("update ark_managed_resource set last_used_at=now() where id=?",resource);
        });
    }

    private long resource(String type,String owner,Long tenant,Long project,String path,String url,String name) {
        requireAccountIdentity();
        return tx.execute(s -> {
            if (projectMediaReferences != null && "ASSET".equals(type)) projectMediaReferences.requireAvailable(path,url);
            // Do not gap-lock a missing owner before competing for its unique key.
            var old=jdbc.queryForList("select id,status from ark_managed_resource where scope_key=? and provider_project=? and resource_type=? and owner_key=?",scope,client.project(),type,owner);
            if (!old.isEmpty()) {
                if(!"FAILED".equals(text(old.get(0),"status")))return ((Number)old.get(0).get("id")).longValue();
                Object id=old.get(0).get("id");
                var failed=jdbc.queryForList("select status,owner_key from ark_managed_resource where id=? for update",id);
                if(!failed.isEmpty() && owner.equals(text(failed.get(0),"owner_key"))) {
                    if(!"FAILED".equals(text(failed.get(0),"status")))return ((Number)id).longValue();
                    jdbc.update("update ark_managed_resource set owner_key=? where id=?",owner+":failed:"+id,id);
                }
            }
            String title=name==null?"素材":name;
            jdbc.update("""
                insert into ark_managed_resource(scope_key,provider_project,resource_type,owner_key,provider_name,tenant_id,project_id,source_storage_path,source_url)
                values(?,?,?,?,?,?,?,?,?) on duplicate key update id=id
                """,scope,client.project(),type,owner,title.substring(0,Math.min(35,title.length()))+"-av-"+digest(owner).substring(0,16),tenant,project,path,url);
            return jdbc.queryForObject("select id from ark_managed_resource where scope_key=? and provider_project=? and resource_type=? and owner_key=? for update",Long.class,scope,client.project(),type,owner);
        });
    }
    private String createResource(long id,String group) throws Exception {return createResource(id,group,null);}
    private String createResource(long id,String group,Long recoveryId) throws Exception {
        return createResource(id,group,recoveryId,null);
    }
    private void lockManualTask(Map<String,Object> task,ResourceVersion expected) {
        if(task==null)return;
        var current=jdbc.queryForMap("select * from virtual_avatar_task where id=? for update",task.get("id"));
        if(!Objects.equals(current.get("claim_token"),task.get("claim_token"))
            || !Objects.equals(current.get("ingestion_attempt"),task.get("ingestion_attempt"))
            || !Objects.equals(current.get("tenant_id"),task.get("tenant_id"))
            || !Objects.equals(current.get("project_id"),task.get("project_id"))
            || !Objects.equals(current.get("provider_project"),task.get("provider_project"))
            || !Set.of("QUEUED","RUNNING").contains(text(current,"status")))
            throw new Waiting("手动素材任务领取已变化，禁止继续提交。");
        if(expected!=null && current.get("resource_id")!=null && (!Objects.equals(current.get("resource_id"),expected.id())
            || !Objects.equals(current.get("resource_generation"),expected.generation()) || !expected.scope().equals(text(current,"resource_scope"))))
            throw new Waiting("手动素材代次已变化，禁止接管新代素材。");
    }
    private void linkManualTask(Map<String,Object> task,Map<String,Object> resource) {
        if(task==null)return;
        if(resource.get("tenant_id")==null && resource.get("project_id")==null
            && ("manual-asset:"+task.get("id")+":"+task.get("ingestion_attempt")).equals(text(resource,"owner_key"))) {
            jdbc.update("update ark_managed_resource set tenant_id=?,project_id=? where id=? and tenant_id is null and project_id is null",
                task.get("tenant_id"),task.get("project_id"),resource.get("id"));
            resource.put("tenant_id",task.get("tenant_id"));resource.put("project_id",task.get("project_id"));
        }
        if(!Objects.equals(resource.get("tenant_id"),task.get("tenant_id")) || !Objects.equals(resource.get("project_id"),task.get("project_id")))
            throw new Waiting("手动素材归属与任务不一致。");
        jdbc.update("update virtual_avatar_task set resource_id=?,resource_generation=?,resource_scope=? where id=?",
            resource.get("id"),resource.get("generation"),resource.get("scope_key"),task.get("id"));
    }
    private void lockManualGroup(Map<String,Object> task,ResourceVersion expected) {
        if(task==null)return;
        var current=jdbc.queryForMap("select * from virtual_avatar_task where id=? for update",task.get("id"));
        if(current.get("group_resource_id")!=null && (!Objects.equals(current.get("group_resource_id"),expected.id())
            || !Objects.equals(current.get("group_resource_generation"),expected.generation())
            || !expected.scope().equals(text(current,"group_resource_scope"))))
            throw new Waiting("手动素材组代次已变化，禁止接管新代素材组。");
    }
    private void linkManualGroup(Map<String,Object> task,Map<String,Object> resource) {
        if(task==null)return;
        if(!Objects.equals(resource.get("tenant_id"),task.get("tenant_id")) || !Objects.equals(resource.get("project_id"),task.get("project_id"))
            || !Objects.equals(resource.get("provider_project"),task.get("provider_project")))
            throw new Waiting("手动素材组归属与任务不一致。");
        jdbc.update("update virtual_avatar_task set group_resource_id=?,group_resource_generation=?,group_resource_scope=? where id=?",
            resource.get("id"),resource.get("generation"),resource.get("scope_key"),task.get("id"));
    }
    private String reuseResource(Map<String,Object> resource,Map<String,Object> task,RecoveryClaim claim) {
        if(task!=null || claim!=null)tx.executeWithoutResult(s -> {
            lockRecoveryClaim(claim);
            lockManualTask(task,"ASSET".equals(text(resource,"resource_type"))?version(resource):null);
            if("GROUP".equals(text(resource,"resource_type")))lockManualGroup(task,version(resource));
            var current=jdbc.queryForMap("select * from ark_managed_resource where id=? for update",resource.get("id"));
            if(!version(current).equals(version(resource)))throw new Waiting("素材代次已变化，等待重新确认。");
            if("ASSET".equals(text(current,"resource_type")))linkManualTask(task,current);
            else linkManualGroup(task,current);
        });
        return text(resource,"provider_id");
    }
    private String createResource(long id,String group,Long recoveryId,Map<String,Object> manualTask) throws Exception {
        return createResource(id,group,recoveryId,manualTask,null);
    }
    private String createResource(long id,String group,Long recoveryId,Map<String,Object> manualTask,RecoveryClaim claim) throws Exception {
        return createResource(id,group,recoveryId,manualTask,claim,null);
    }
    private String createResource(long id,String group,Long recoveryId,Map<String,Object> manualTask,RecoveryClaim claim,Runnable videoGuard) throws Exception {
        return createResource(id,group,recoveryId,manualTask,claim,videoGuard,null,null);
    }
    private String createResource(long id,String group,Long recoveryId,Map<String,Object> manualTask,RecoveryClaim claim,
        Runnable videoGuard,Long sharedTenant,Long sharedProject) throws Exception {
        requireAccountIdentity();
        var ready=row(id);
        if(!text(ready,"provider_id").isBlank() && Set.of("ACTIVE","PROCESSING").contains(text(ready,"status")))
            return reuseResource(ready,manualTask,claim);
        try (Lease lease=lock()) {
            Long admitted=admittedRecovery();
            if(admitted!=null && !Objects.equals(admitted,recoveryId))
                throw new Waiting("正在为当前视频保留素材余量，其他入库任务排队中。");
            var row=row(id);
            if (!text(row,"provider_id").isBlank() && !Set.of("EVICTED","DELETING","FAILED").contains(text(row,"status"))) return reuseResource(row,manualTask,claim);
            if ("DELETING".equals(text(row,"status"))) throw new Waiting("素材正在回收，等待回收确认。");
            Inventory inventory=inventory(lease);
            reconcile(inventory);
            row=row(id);
            if (!text(row,"provider_id").isBlank() && !Set.of("EVICTED","FAILED").contains(text(row,"status"))) return reuseResource(row,manualTask,claim);
            if (Set.of("UNKNOWN","SUBMITTING").contains(text(row,"status"))) throw new Waiting("上次素材提交结果待确认，已保留额度。");
            boolean asset="ASSET".equals(text(row,"resource_type"));
            var owner=manualTask==null?row:manualTask;
            Long project=sharedProject!=null?sharedProject:owner.get("project_id") instanceof Number n?n.longValue():null;
            Long tenant=sharedProject!=null?sharedTenant:owner.get("tenant_id") instanceof Number n?n.longValue():null;
            if(project!=null)tx.executeWithoutResult(s -> com.antshorttv.project.ProjectProductionAdmission.lockWritable(jdbc,tenant,project));
            if(asset)requireFrozenSource(row);
            if (videoGuard==null && cleanupEnabled && occupied(inventory,asset)>=45) { reclaim(inventory,asset,40,lease); inventory=inventory(lease,false); }
            if (occupied(inventory,asset)+1>50) throw new Waiting(asset?WaitReason.ASSET_CAPACITY:WaitReason.GROUP_CAPACITY,
                asset?"火山素材容量不足，等待安全清理或其他任务完成。":"火山素材组容量不足，等待空组回收。");
            if (asset) {
                if(!groupUsable(group))throw new Waiting("素材组已被回收，等待重新建立。");
                int rateAdmitted=jdbc.update("update ark_asset_scope set next_create_at=?,updated_at=now() where scope_key=? and lease_token=? and (next_create_at is null or next_create_at<=now())",LocalDateTime.now().plusSeconds(21),scope,lease.token);
                if (rateAdmitted!=1) throw new Waiting(WaitReason.CREATE_COOLDOWN,"素材入库排队中，请稍候。");
            }
            String source=asset?storage.sourceUrl(nullable(row,"source_storage_path"),text(row,"source_url")):null;
            if(asset)requireFrozenSource(row);
            lease.require();
            var before=version(row);
            String title=text(row,"provider_name").split("-av-",2)[0];
            String token=UUID.randomUUID().toString().replace("-","");
            String name=title.substring(0,Math.min(20,title.length()))+"-av-"+token;
            var submitted=tx.execute(s -> {
                if(project!=null)com.antshorttv.project.ProjectProductionAdmission.lockWritable(jdbc,tenant,project);
                if(videoGuard!=null)videoGuard.run();
                lockRecoveryClaim(claim);
                lockManualTask(manualTask,asset?before:null);
                if(!asset)lockManualGroup(manualTask,before);
                if(asset && manualTask!=null && manualTask.get("group_resource_id")!=null) {
                    // Acquire both resources in the same order as multi-resource consumer pins.
                    jdbc.queryForList("select id from ark_managed_resource where id in (?,?) order by id for update",id,manualTask.get("group_resource_id"));
                    if(!manualGroupUsable(((Number)manualTask.get("id")).longValue(),text(manualTask,"claim_token"),group))
                        throw new Waiting("原素材组已回收，停止本次图片提交。");
                }
                if(!Set.of("NEW","EVICTED").contains(before.expectedStatus()) || updateVersion(before,
                    "generation=generation+1,operation_token=?,provider_name=?,status='SUBMITTING',provider_id=null,provider_group_id=?,error_message=null,delete_retry_after=null",token,name,group)!=1)
                    throw new Waiting("素材状态已变化，等待重新确认。");
                var claimed=row(id);
                declareOperation(token,claimed,"CREATE");
                if(asset)linkManualTask(manualTask,claimed);
                else linkManualGroup(manualTask,claimed);
                jdbc.update("update ark_asset_consumer set resource_generation=? where resource_id=? and resource_generation=? and recovery_id is not null and video_task_id is null and free_creation_id is null",
                    claimed.get("generation"),id,before.generation());
                return claimed;
            });
            String remote;
            try {
                remote=!asset ? client.createGroup(name) : text(submitted,"owner_key").startsWith("tail-video:")
                    ? client.createTailVideo(group,name,source) : client.createAsset(group,name,source);
            } catch (Exception e) {
                boolean definitive=e instanceof ArkAssetClient.ProviderException p && p.definitive();
                tx.executeWithoutResult(s -> {
                    int changed=updateVersion(version(submitted),"status=?,error_message=?",definitive?"NEW":"UNKNOWN",safe(e.getMessage()));
                    evidence(token,null,definitive?"REJECTED":"UNKNOWN",changed==1,e instanceof ArkAssetClient.ProviderException p?ArkAssetClient.safeCode(p.code()):e.getClass().getSimpleName());
                });
                if(e instanceof ArkAssetClient.ProviderException p) {
                    String code=p.code().toLowerCase(Locale.ROOT);
                    if(code.contains("limit") || code.contains("quota") || code.contains("exceed") || code.contains("429"))
                        throw new Waiting("素材库容量或请求频率受限，等待重新盘点后继续。");
                }
                throw e;
            }
            boolean applied=Boolean.TRUE.equals(tx.execute(s -> {
                int changed=updateVersion(version(submitted),"provider_id=?,status=?,last_used_at=now()",remote,asset?"PROCESSING":"ACTIVE");
                evidence(token,remote,"SUCCEEDED",changed==1,null);
                return changed==1;
            }));
            if(!applied)throw new Waiting("素材状态已变化，迟到的提交结果已记录待核实。");
            return remote;
        }
    }

    public void maintain() throws Exception {
        if (!client.configured()) return;
        try (Lease lease=lock(); var budget=maintenanceRequestLimit==0?null:
            client.limitMaintenanceRequests(maintenanceRequestLimit,lease::require)) {
            // Tail eligibility uses local ownership and pins; it does not depend on inventory.
            if (budget!=null && cleanupEnabled) {
                queueUnusedTails(lease);
                retryDeletions(lease,true);
                if(budget.canFit(3)) retryDeclaredGroup(lease);
                processArchiveCleanup(lease,false);
            }
            Inventory inventory=inventory(lease,true,maintenanceRequestLimit>0);
            adoptManualResources(inventory);
            reconcile(inventory);
            reconcileMissingAssets(inventory,lease);
            reconcileMissingGroups(inventory,lease);
            if (cleanupEnabled) {
                if (budget==null) queueUnusedTails(lease);
                boolean retried=retryDeletions(lease,false);
                if (budget==null) processArchiveCleanup(lease,true);
                // Reconciliation changes local rows, not the complete remote inventory.
                if (budget==null || retried) inventory=inventory(lease,false);
                if (occupied(inventory,true)>=45) {
                    reclaim(inventory,true,40,lease);
                    inventory=inventory(lease,false);
                }
                if (occupied(inventory,false)>=45) reclaim(inventory,false,40,lease);
            }
        } catch (ArkAssetClient.MaintenanceBudgetExhausted deferred) {
            if(metrics!=null)metrics.counter("antv.ark.maintenance.budget.exhausted").increment();
        }
        reconnectManualSubmissions(false);
        reconnectManualSubmissions(true);
    }

    private record CleanupIntent(long tenant,long project,long version,String reason) {}
    private record CleanupPage(List<Map<String,Object>> claimed,int eligible,int examined,
        int inUse,int awaitingVerification,int coolingDown,int unproven) {}

    private void processArchiveCleanup(Lease lease,boolean dispatch) throws Exception {
        if ("disabled".equals(archiveCleanupMode) || archiveCleanupProjects.isEmpty()) return;
        boolean dryRun="dry-run".equals(archiveCleanupMode);
        String placeholders=String.join(",",Collections.nCopies(archiveCleanupProjects.size(),"?"));
        var due=jdbc.query("""
            select tenant_id,project_id,lifecycle_version,reason from project_asset_cleanup_intent
            where status='PENDING' and (next_scan_at is null or next_scan_at<=now()) and project_id in (%s)
            order by next_scan_at,created_at,project_id limit 4
            """.formatted(placeholders),(rs,i)->new CleanupIntent(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getString(4)),
            archiveCleanupProjects.toArray());
        for (var intent:due) {
            lease.require();
            var page=tx.execute(s->scanArchiveCleanup(intent,dryRun));
            if (page==null) continue;
            if (metrics!=null) {
                metrics.counter("antv.ark.archive.scan.resources","mode",archiveCleanupMode,"outcome","examined").increment(page.examined());
                metrics.counter("antv.ark.archive.scan.resources","mode",archiveCleanupMode,"outcome","eligible").increment(page.eligible());
                metrics.counter("antv.ark.archive.scan.resources","mode",archiveCleanupMode,"outcome","declared").increment(page.claimed().size());
                metrics.counter("antv.ark.archive.scan.resources","mode",archiveCleanupMode,"outcome","inUse").increment(page.inUse());
                metrics.counter("antv.ark.archive.scan.resources","mode",archiveCleanupMode,"outcome","awaitingVerification").increment(page.awaitingVerification());
                metrics.counter("antv.ark.archive.scan.resources","mode",archiveCleanupMode,"outcome","coolingDown").increment(page.coolingDown());
                metrics.counter("antv.ark.archive.scan.resources","mode",archiveCleanupMode,"outcome","unproven").increment(page.unproven());
            }
            org.slf4j.LoggerFactory.getLogger(ArkAssetPool.class).info(
                "Ark archive cleanup mode={} project={} version={} examined={} eligible={} declared={}",
                archiveCleanupMode,intent.project(),intent.version(),page.examined(),page.eligible(),page.claimed().size());
            if (dispatch) for (var resource:page.claimed()) deleteClaimed(resource,lease);
        }
    }

    private CleanupPage scanArchiveCleanup(CleanupIntent intent,boolean dryRun) {
        var projects=jdbc.queryForList("select status,deleted_at,lifecycle_version from project where tenant_id=? and id=? for update",
            intent.tenant(),intent.project());
        var cursors=jdbc.queryForList("""
            select scan_cursor from project_asset_cleanup_intent where tenant_id=? and project_id=? and lifecycle_version=?
              and status='PENDING' and (next_scan_at is null or next_scan_at<=now()) for update
            """,Long.class,intent.tenant(),intent.project(),intent.version());
        if (cursors.isEmpty()) return null;
        boolean current=projects.size()==1 && ((Number)projects.get(0).get("lifecycle_version")).longValue()==intent.version()
            && ("SOFT_DELETE".equals(intent.reason()) && projects.get(0).get("deleted_at")!=null
                || "ARCHIVE".equals(intent.reason()) && projects.get(0).get("deleted_at")==null && "ARCHIVED".equals(projects.get(0).get("status")));
        if (!current) {
            updateCleanupScan(intent,"SUPERSEDED",0,LocalDateTime.now());
            return null;
        }
        var rows=jdbc.queryForList("""
            select * from ark_managed_resource where scope_key=? and tenant_id=? and project_id=?
                and id>? and resource_type='ASSET' and status not in ('NEW','EVICTED') order by id limit 8 for update
            """,scope,intent.tenant(),intent.project(),cursors.get(0));
        var claimed=new ArrayList<Map<String,Object>>();
        int eligible=0,inUse=0,awaitingVerification=0,coolingDown=0,unproven=0;
        for (var row:rows) {
            if (!Set.of("ACTIVE","FAILED").contains(text(row,"status")) || text(row,"provider_id").isBlank()) {
                awaitingVerification++;
                continue;
            }
            if (text(row,"source_descriptor_json").isBlank()) { unproven++; continue; }
            if (deleteCoolingDown(row)) { coolingDown++; continue; }
            if (inUse(row)) { inUse++; continue; }
            if (!provenArchiveSource(row)) { unproven++; continue; }
            eligible++;
            if (!dryRun) {
                var deletion=claimDeletion(row);
                if (deletion!=null) {
                    jdbc.update("update ark_resource_operation set archive_lifecycle_version=? where operation_token=?",
                        intent.version(),deletion.get("operation_token"));
                    claimed.add(deletion);
                }
            }
        }
        boolean exhausted=rows.size()<8;
        // A nonempty terminal page may contain protected or newly declared work; revisit it next sweep.
        boolean done=!dryRun && exhausted && jdbc.queryForObject("""
            select count(*) from ark_managed_resource where tenant_id=? and project_id=?
                and resource_type='ASSET' and status not in ('NEW','EVICTED')
            """,Long.class,intent.tenant(),intent.project())==0;
        updateCleanupScan(intent,done?"COMPLETED":"PENDING",
            exhausted?0:((Number)rows.get(rows.size()-1).get("id")).longValue(),
            LocalDateTime.now().plusSeconds(exhausted?300:15));
        return new CleanupPage(claimed,eligible,rows.size(),inUse,awaitingVerification,coolingDown,unproven);
    }

    private boolean provenArchiveSource(Map<String,Object> row) {
        String descriptor=text(row,"source_descriptor_json");
        if (descriptor.isBlank() || !"ASSET".equals(text(row,"resource_type")) || text(row,"provider_id").isBlank()) return false;
        if (jdbc.queryForObject("""
            select count(*) from ark_managed_resource where scope_key=? and provider_project=?
                and resource_type='ASSET' and provider_id=? and status<>'EVICTED'
            """,Long.class,scope,row.get("provider_project"),row.get("provider_id"))!=1L) return false;
        try {
            if (!descriptorIdentity(descriptor).equals(text(row,"owner_key"))) return false;
            requireFrozenSource(row);
            return true;
        } catch (ArkImageSourceIdentity.SourceChanged changed) { return false; }
    }

    private void updateCleanupScan(CleanupIntent intent,String status,long cursor,LocalDateTime next) {
        jdbc.update("""
            update project_asset_cleanup_intent set status=?,scan_cursor=?,next_scan_at=?,updated_at=now()
            where tenant_id=? and project_id=? and lifecycle_version=? and status='PENDING'
            """,status,cursor,next,intent.tenant(),intent.project(),intent.version());
    }
    private void reconnectManualSubmissions(boolean group) {
        requireAccountIdentity();
        String prefix=group?"group_":"",field=group?"provider_group_id":"provider_asset_id";
        String states=group?"'ACTIVE'":"'PROCESSING','ACTIVE','FAILED'",type=group?"GROUP":"ASSET";
        var candidates=jdbc.queryForList("""
            select t.id from virtual_avatar_task t join ark_managed_resource r on r.id=t.%1$sresource_id
            where t.status='FAILED' and t.error_code='SUBMISSION_UNKNOWN' and t.provider_asset_id is null
                and t.%2$s is null
                and (t.claim_token is null or t.claimed_at<?)
                and t.%1$sresource_generation=r.generation and t.%1$sresource_scope=r.scope_key
                and t.provider_project=r.provider_project and t.tenant_id=r.tenant_id and t.project_id=r.project_id
                and r.scope_key=? and r.provider_project=? and r.resource_type='%3$s'
                and r.status in (%4$s) and r.provider_id is not null
            order by t.id limit 50
            """.formatted(prefix,field,type,states),Long.class,LocalDateTime.now().minusMinutes(5),scope,client.project());
        for(long id:candidates)tx.executeWithoutResult(s -> {
            // Task first, matching manual completion; never acquire task locks from reconcile's resource lock.
            var tasks=jdbc.queryForList("select * from virtual_avatar_task where id=? and status='FAILED' and error_code='SUBMISSION_UNKNOWN' and provider_asset_id is null and "+field+" is null and (claim_token is null or claimed_at<?) for update",
                id,LocalDateTime.now().minusMinutes(5));
            if(tasks.isEmpty())return;
            var task=tasks.get(0);
            if(!scope.equals(text(task,prefix+"resource_scope")) || !client.project().equals(text(task,"provider_project")))return;
            var resources=jdbc.queryForList("""
                select * from ark_managed_resource where id=? and generation=? and scope_key=? and provider_project=?
                    and tenant_id=? and project_id=? and resource_type='%s'
                    and status in (%s) and provider_id is not null for update
                """.formatted(type,states),task.get(prefix+"resource_id"),task.get(prefix+"resource_generation"),scope,client.project(),task.get("tenant_id"),task.get("project_id"));
            if(resources.size()!=1 || text(resources.get(0),"provider_id").isBlank())return;
            jdbc.update("""
                update virtual_avatar_task set %s=?,status='RUNNING',phase=?,progress=?,
                    error_code=null,error_message=null,retryable=false,completed_at=null,claim_token=null,claimed_at=null,
                    next_poll_at=now(),poll_deadline_at=?,updated_at=now() where id=?
                """.formatted(field),resources.get(0).get("provider_id"),group?"准备素材":"查询素材状态",group?15:40,LocalDateTime.now().plusDays(1),id);
            cache.invalidateAfterCommit(com.antshorttv.querycache.QueryResultCache.Scope.tenant(((Number)task.get("tenant_id")).longValue()),
                com.antshorttv.querycache.QueryResultCache.Region.TASKS);
        });
    }
    private record Inventory(Map<String,JsonNode> assets,Map<String,JsonNode> groups,List<Map<String,Object>> captured) {}
    private Inventory inventory(Lease lease) throws Exception { return inventory(lease,true); }
    private Inventory inventory(Lease lease,boolean captureForReconciliation) throws Exception {
        return inventory(lease,captureForReconciliation,false);
    }
    private Inventory inventory(Lease lease,boolean captureForReconciliation,boolean rotateProjects) throws Exception {
        var captured=captureForReconciliation
            ?jdbc.queryForList("select * from ark_managed_resource where scope_key=?",scope)
            :List.<Map<String,Object>>of();
        Set<String> projects=new LinkedHashSet<>(configuredProjects);projects.add(client.project());
        projects.addAll(jdbc.queryForList("select distinct provider_project from virtual_avatar_task",String.class));
        projects.addAll(jdbc.queryForList("select distinct provider_project from ark_managed_resource where scope_key=?",String.class,scope));
        var ordered=new ArrayList<>(projects);
        if(rotateProjects) {
            ordered.sort(Comparator.naturalOrder());
            String after=jdbc.queryForObject("select maintenance_after_project from ark_asset_scope where scope_key=?",String.class,scope);
            if(after!=null) {
                int next=Collections.binarySearch(ordered,after);
                Collections.rotate(ordered,-(next>=0?next+1:-next-1));
            }
        }
        var assets=new LinkedHashMap<String,JsonNode>();var groups=new LinkedHashMap<String,JsonNode>();
        boolean incomplete=false;
        for (String project:ordered) {
            if(rotateProjects) {
                client.requireMaintenanceCapacity();
                lease.require();
                jdbc.update("update ark_asset_scope set maintenance_after_project=? where scope_key=? and lease_token=? and lease_until>now()",
                    project,scope,lease.token);
            }
            lease.require();
            try {
                var listedAssets=rotateProjects?scanMaintenanceAssets(project,lease):Optional.of(client.listAssets(project));
                if(listedAssets.isEmpty()) {
                    incomplete=true;
                    continue;
                }
                for (JsonNode item:listedAssets.get()) {
                    if (item.path("Id").asText().isBlank()) throw new Waiting("素材库存返回不完整，暂缓提交。");
                    assets.put(project+"/"+item.path("Id").asText(),item);
                }
                lease.require();
                for (JsonNode item:client.listGroups(project)) {
                    if (item.path("Id").asText().isBlank()) throw new Waiting("素材组库存返回不完整，暂缓提交。");
                    groups.put(project+"/"+item.path("Id").asText(),item);
                }
            } catch(ArkAssetClient.ProviderException | java.io.IOException failure) {
                if(!rotateProjects)throw failure;
                incomplete=true;
            }
        }
        if(incomplete)throw new Waiting("素材库存未完整确认，暂缓维护。");
        lease.require();
        jdbc.update("update ark_asset_scope set last_inventory_at=now(),asset_count=?,group_count=?,updated_at=now() where scope_key=? and lease_token=?",assets.size(),groups.size(),scope,lease.token);
        return new Inventory(assets,groups,captured);
    }

    private Optional<List<JsonNode>> scanMaintenanceAssets(String project,Lease lease) throws Exception {
        var saved=jdbc.queryForList("""
            select checkpoint_json from ark_maintenance_inventory_checkpoint where scope_key=? and provider_project=?
            """,String.class,scope,project);
        var scan=client.assetInventory(project);
        boolean resumed=false;
        if(!saved.isEmpty()) {
            try {
                scan=client.resumeInventory(project,json.readValue(saved.get(0),ArkAssetClient.InventoryCheckpoint.class));
                resumed=true;
            } catch(java.io.IOException | IllegalArgumentException invalid) {
                saveMaintenanceCheckpoint(project,null,lease);
            }
        }
        try {
            if(!resumed)return Optional.of(scan.finish());
            var candidates=scan.finishCandidates();
            saveMaintenanceCheckpoint(project,null,lease);
            if(metrics!=null)metrics.counter("antv.ark.maintenance.resumed.assets").increment(candidates.observed().size());
        } catch(ArkAssetClient.MaintenanceBudgetExhausted pause) {
            saveMaintenanceCheckpoint(project,json.writeValueAsString(scan.checkpoint()),lease);
            throw pause;
        } catch(ArkAssetClient.ProviderException failure) {
            if(resumed)saveMaintenanceCheckpoint(project,null,lease);
            throw failure;
        }
        // Cross-round observations are not an authoritative inventory for reconciliation or cleanup.
        return Optional.empty();
    }

    private void saveMaintenanceCheckpoint(String project,String checkpoint,Lease lease) {
        tx.executeWithoutResult(status -> {
            jdbc.queryForObject("select scope_key from ark_asset_scope where scope_key=? for update",String.class,scope);
            lease.require();
            jdbc.update("delete from ark_maintenance_inventory_checkpoint where scope_key=? and provider_project=?",scope,project);
            if(checkpoint!=null)jdbc.update("""
                insert into ark_maintenance_inventory_checkpoint(scope_key,provider_project,checkpoint_json) values (?,?,?)
                """,scope,project,checkpoint);
        });
    }
    private int occupied(Inventory inventory,boolean asset) {
        var remote=asset?inventory.assets:inventory.groups;
        int count=remote.size();
        for(var row:jdbc.queryForList("select provider_project,provider_id from ark_managed_resource where scope_key=? and resource_type=? and status not in ('NEW','EVICTED')",scope,asset?"ASSET":"GROUP"))
            if(!remote.containsKey(text(row,"provider_project")+"/"+text(row,"provider_id"))) count++;
        return count;
    }
    private void reconcile(Inventory inventory) {
        for(var remote:inventory.assets.entrySet()) {
            String last=remote.getValue().path("LastInferenceTime").asText("");
            if(last.isBlank())continue;
            try {
                LocalDateTime used=LocalDateTime.ofInstant(OffsetDateTime.parse(last).toInstant(),ZoneId.systemDefault());
                String project=remote.getKey().substring(0,remote.getKey().lastIndexOf('/'));
                for(var captured:inventory.captured) {
                    if(project.equals(text(captured,"provider_project")) && "ASSET".equals(text(captured,"resource_type"))
                        && remote.getValue().path("Id").asText().equals(text(captured,"provider_id"))
                        && ((java.sql.Timestamp)captured.get("last_used_at")).toLocalDateTime().isBefore(used)) {
                        var expected=version(captured);
                        jdbc.update("""
                            update ark_managed_resource set last_used_at=?,updated_at=now()
                            where id=? and scope_key=? and provider_project=? and generation=?
                              and coalesce(operation_token,'')=coalesce(?,'') and provider_id=? and status=? and last_used_at<?
                            """,used,expected.id(),expected.scope(),expected.providerProject(),expected.generation(),
                            expected.operationToken(),expected.providerId(),expected.expectedStatus(),used);
                    }
                }
            } catch(java.time.format.DateTimeParseException invalid) {
                throw new Waiting("素材最近使用时间返回异常，暂缓清理。");
            }
        }
        for (var row:inventory.captured) {
            if(!Set.of("UNKNOWN","SUBMITTING","DELETING").contains(text(row,"status")))continue;
            var remote="ASSET".equals(text(row,"resource_type"))?inventory.assets:inventory.groups;
            String key=text(row,"provider_project")+"/"+text(row,"provider_id");
            if ("DELETING".equals(text(row,"status"))) {
                if (!remote.containsKey(key) && (!"GROUP".equals(text(row,"resource_type"))
                    || !hasPossibleGroupChildren(inventory,text(row,"provider_project"),text(row,"provider_id")))) evicted(row);
                continue;
            }
            var matches=remote.entrySet().stream().filter(e -> e.getKey().startsWith(text(row,"provider_project")+"/") && text(row,"provider_name").equals(e.getValue().path("Name").asText())).toList();
            if (matches.size()==1) tx.executeWithoutResult(s -> {
                String found=matches.get(0).getValue().path("Id").asText();
                int changed=updateVersion(version(row),"provider_id=?,status=?,error_message=null",found,"ASSET".equals(text(row,"resource_type"))?"PROCESSING":"ACTIVE");
                evidence(nullable(row,"operation_token"),found,"SUCCEEDED",changed==1,null);
            });
        }
    }
    private void reconcileMissingAssets(Inventory inventory,Lease lease) throws Exception {
        var candidates=jdbc.queryForList("""
            select r.id from ark_managed_resource r left join (
                select resource_id,resource_generation,max(created_at) last_query_at from ark_resource_operation
                where scope_key=? and action='QUERY' group by resource_id,resource_generation
            ) q on q.resource_id=r.id and q.resource_generation=r.generation
            where r.scope_key=? and r.resource_type='ASSET' and r.status in ('ACTIVE','PROCESSING')
                and r.provider_id is not null and r.updated_at<? and (q.last_query_at is null or q.last_query_at<?)
            order by case when q.last_query_at is null then 0 else 1 end,q.last_query_at,r.id
            """,Long.class,scope,scope,LocalDateTime.now().minusMinutes(10),LocalDateTime.now().minusMinutes(5));
        Map<Long,Map<String,Object>> captured=new HashMap<>();
        for(var row:inventory.captured)captured.put(((Number)row.get("id")).longValue(),row);
        int queried=0;
        for(long id:candidates) {
            if(queried>=10)break;
            var before=captured.get(id);
            if(before==null || text(before,"provider_id").isBlank()
                || inventory.assets.containsKey(text(before,"provider_project")+"/"+text(before,"provider_id"))
                || !version(before).equals(version(row(id))))continue;
            queried++;
            lease.require();
            requireAccountIdentity();
            client.requireMaintenanceCapacity();
            try {queryResource(before,text(before,"provider_id"));}
            catch(ArkAssetClient.MaintenanceBudgetExhausted deferred) {throw deferred;}
            catch(InterruptedException interrupted) {Thread.currentThread().interrupt();throw interrupted;}
            catch(Exception unresolved) { /* QUERY evidence keeps ambiguous failures protected for a later pass. */ }
        }
    }
    private void reconcileMissingGroups(Inventory inventory,Lease lease) {
        int examined=0;
        LocalDateTime cutoff=LocalDateTime.now().minusMinutes(10);
        for(var captured:inventory.captured) {
            if(!"GROUP".equals(text(captured,"resource_type")) || !"ACTIVE".equals(text(captured,"status"))
                || text(captured,"provider_id").isBlank()
                || !((java.sql.Timestamp)captured.get("updated_at")).toLocalDateTime().isBefore(cutoff))continue;
            String project=text(captured,"provider_project"),id=text(captured,"provider_id");
            if(inventory.groups.containsKey(project+"/"+id)
                || hasPossibleGroupChildren(inventory,project,id))continue;
            if(examined++>=10)break;
            lease.require();
            requireAccountIdentity();
            tx.executeWithoutResult(s->{
                var current=jdbc.queryForMap("select * from ark_managed_resource where id=? for update",captured.get("id"));
                if(!version(current).equals(version(captured)) || !Objects.equals(current.get("updated_at"),captured.get("updated_at")))return;
                String token=UUID.randomUUID().toString();
                declareOperation(token,captured,"QUERY");
                evidence(token,id,"SUCCEEDED",evicted(captured),"GROUP_ABSENT_FROM_COMPLETE_INVENTORY");
            });
        }
    }

    private static boolean hasPossibleGroupChildren(Inventory inventory,String project,String id) {
        return inventory.assets.entrySet().stream().anyMatch(entry -> {
            if(!entry.getKey().startsWith(project+"/"))return false;
            var group=entry.getValue().path("GroupId");
            return !knownGroup(group) || id.equals(group.textValue());
        });
    }

    private static boolean knownGroup(JsonNode group) {
        return group.isTextual() && !group.textValue().isBlank();
    }
    private static final int RECLAIM_PAGE_SIZE=16;

    private void saveReclaimCursor(boolean assets,Map<String,Object> last,Lease lease) {
        String prefix=assets?"asset_reclaim_":"group_reclaim_";
        jdbc.update("update ark_asset_scope set "+prefix+"id=?,"+prefix+"priority=?,"+prefix+"used_at=? where scope_key=? and lease_token=? and lease_until>now()",
            last==null?null:last.get("id"),last==null?null:last.get("reclaim_priority"),
            last==null?null:last.get("last_used_at"),scope,lease.token);
    }

    private void reclaim(Inventory inventory,boolean assets,int target,Lease lease) throws Exception {
        lease.require();
        String prefix=assets?"asset_reclaim_":"group_reclaim_";
        var cursor=jdbc.queryForMap("select "+prefix+"id as cursor_id,"+prefix+"priority as cursor_priority,"+prefix+"used_at as cursor_used_at from ark_asset_scope where scope_key=?",scope);
        LocalDateTime cutoff=LocalDateTime.now().minusMinutes(10);
        var rows=jdbc.queryForList("""
            select * from (
                select r.*,case when status='FAILED' then 0 else 1 end as reclaim_priority
                from ark_managed_resource r
                where scope_key=? and resource_type=? and provider_id is not null
                  and status in ('ACTIVE','PROCESSING','FAILED')
                  and (delete_retry_after is null or delete_retry_after<=now())
                  and ((created_at<? and last_used_at<?) or status='FAILED')
            ) candidates
            where ? is null or reclaim_priority>? or (reclaim_priority=? and
                (last_used_at>? or (last_used_at=? and id>?)))
            order by reclaim_priority,last_used_at,id limit ?
            """,scope,assets?"ASSET":"GROUP",cutoff,cutoff,cursor.get("cursor_id"),
            cursor.get("cursor_priority"),cursor.get("cursor_priority"),cursor.get("cursor_used_at"),
            cursor.get("cursor_used_at"),cursor.get("cursor_id"),RECLAIM_PAGE_SIZE);
        int remaining=occupied(inventory,assets);
        for (var row:rows) {
            if(remaining<=target) break;
            lease.require();
            if(!assets && inventory.assets.entrySet().stream().anyMatch(e -> e.getKey().startsWith(text(row,"provider_project")+"/") && text(row,"provider_id").equals(e.getValue().path("GroupId").asText()))) continue;
            var claimed=tx.execute(s -> {
                var current=jdbc.queryForList("select * from ark_managed_resource where id=? for update",row.get("id"));
                if(current.isEmpty() || !version(current.get(0)).equals(version(row)))return null;
                var candidate=current.get(0);
                if(!"FAILED".equals(text(candidate,"status"))) {
                    if(!((java.sql.Timestamp)candidate.get("created_at")).toLocalDateTime().isBefore(cutoff)
                        || !((java.sql.Timestamp)candidate.get("last_used_at")).toLocalDateTime().isBefore(cutoff))return null;
                }
                if(deleteCoolingDown(candidate) || inUse(candidate)) return null;
                return claimDeletion(candidate);
            });
            if(claimed==null) continue;
            if(deleteClaimed(claimed,lease))remaining--;
        }
        saveReclaimCursor(assets,remaining>target && rows.size()==RECLAIM_PAGE_SIZE?rows.get(rows.size()-1):null,lease);
    }
    // Tail copies are temporary even below the usual 45-item inventory threshold.
    private void queueUnusedTails(Lease lease) {
        lease.require();
        requireAccountIdentity();
        long cursor=jdbc.queryForObject("select tail_cleanup_id from ark_asset_scope where scope_key=?",Long.class,scope);
        var ids=jdbc.queryForList("""
            select id from ark_managed_resource where scope_key=? and resource_type='ASSET' and id>?
              and owner_key like 'tail-video:%' and provider_id is not null and status in ('ACTIVE','PROCESSING','FAILED')
              and (delete_retry_after is null or delete_retry_after<=now())
            order by id limit ?
            """,Long.class,scope,cursor,RECLAIM_PAGE_SIZE);
        for(long id:ids) {
            lease.require();
            tx.executeWithoutResult(s -> {
                var rows=jdbc.queryForList("select * from ark_managed_resource where id=? for update",id);
                if(rows.isEmpty())return;
                var resource=rows.get(0);
                if (text(resource,"owner_key").startsWith("tail-video:") && !text(resource,"provider_id").isBlank()
                    && Set.of("ACTIVE","PROCESSING","FAILED").contains(text(resource,"status"))
                    && !deleteCoolingDown(resource) && !inUse(resource)) claimDeletion(resource);
            });
        }
        jdbc.update("update ark_asset_scope set tail_cleanup_id=? where scope_key=? and lease_token=? and lease_until>now()",
            ids.size()==RECLAIM_PAGE_SIZE?ids.get(ids.size()-1):0L,scope,lease.token);
    }

    public String tailKey(long tenant,long project,long clip) { return "tail-video:"+tenant+":"+project+":"+clip; }
    public String activeTail(long tenant,long project,long clip) {
        var active=activeTailVersion(tenant,project,clip);
        return active==null?null:active.providerId();
    }
    public ResourceVersion activeTailVersion(long tenant,long project,long clip) {
        String identity=client.configurationIdentity();
        if(identity==null || jdbc.queryForObject("select count(*) from ark_asset_scope where scope_key=? and configuration_identity=?",Long.class,scope,identity)!=1)return null;
        var rows=jdbc.queryForList("select * from ark_managed_resource where scope_key=? and provider_project=? and owner_key=? and resource_type='ASSET' and status='ACTIVE' and tenant_id=? and project_id=?",scope,client.project(),tailKey(tenant,project,clip),tenant,project);
        return rows.isEmpty()?null:version(rows.get(0));
    }
    public boolean prepareTail(long tenant,long project,long clip,String path) throws Exception {
        return prepareTail(tenant,project,clip,path,null);
    }
    public boolean prepareRunTail(long tenant,long project,long clip,String path,Runnable declarationGuard) throws Exception {
        return prepareTail(tenant,project,clip,path,declarationGuard);
    }
    public static class TailRejected extends IllegalStateException { TailRejected(String message) { super(message); } }
    public boolean prepareTail(long tenant,long project,long clip,String path,Runnable declarationGuard) throws Exception {
        long resource=resource("ASSET",tailKey(tenant,project,clip),tenant,project,path,null,"承接参考视频");
        var current=row(resource);
        String id=text(current,"provider_id");
        if (declarationGuard!=null && "FAILED".equals(text(current,"status")))
            throw new TailRejected("参考视频入库失败，等待回收后重试。");
        if(id.isBlank() || !Set.of("ACTIVE","PROCESSING").contains(text(current,"status"))) {
            long group=resource("GROUP","shared-group",null,null,null,null,"分镜虚拟人像");
            id=createResource(resource,createResource(group,null,null,null,null,declarationGuard,tenant,project),
                null,null,null,declarationGuard);
        }
        try {
            var result=queryResource(row(resource),id);
            if ("Failed".equals(result.status())) throw new TailRejected("参考视频入库失败："+ArkAssetClient.safeCode(result.errorCode()));
            return "Active".equals(result.status());
        } catch(ArkAssetClient.ProviderException missing) {
            if (declarationGuard!=null && notFound(missing)) throw new Waiting("原参考视频已失效，等待重新入库。");
            throw missing;
        }
    }
    private ArkAssetClient.Asset queryResource(Map<String,Object> captured,String providerId) throws Exception {
        requireAccountIdentity();
        var expected=version(captured);
        if(!providerId.equals(expected.providerId()) || Set.of("DELETING","EVICTED").contains(expected.expectedStatus()))
            throw new Waiting("素材状态已变化，等待重新确认。");
        String queryToken=UUID.randomUUID().toString();
        tx.executeWithoutResult(s -> declareOperation(queryToken,captured,"QUERY"));
        ArkAssetClient.Asset result;
        try {result=client.getAsset(expected.providerProject(),providerId);}
        catch(Exception e) {
            tx.executeWithoutResult(s -> {
                boolean missing=e instanceof ArkAssetClient.ProviderException p && notFound(p);
                boolean current=missing?evicted(captured):version(row(expected.id())).equals(expected);
                evidence(queryToken,providerId,e instanceof ArkAssetClient.ProviderException p && p.definitive()?"REJECTED":"UNKNOWN",current,
                    e instanceof ArkAssetClient.ProviderException p?ArkAssetClient.safeCode(p.code()):e.getClass().getSimpleName());
            });
            throw e;
        }
        boolean applied=Boolean.TRUE.equals(tx.execute(s -> {
            String next=switch(result.status()) {case "Active" -> "ACTIVE";case "Failed" -> "FAILED";default -> expected.expectedStatus();};
            int changed=updateVersion(expected,"status=?,error_message=?,last_used_at=now()",next,"Failed".equals(result.status())?safe(result.errorMessage()):null);
            evidence(queryToken,providerId,"SUCCEEDED",changed==1,"Failed".equals(result.status())?ArkAssetClient.safeCode(result.errorCode()):null);
            return changed==1;
        }));
        if(!applied)throw new Waiting("素材状态已变化，迟到的查询结果已记录待核实。");
        return result;
    }
    private static boolean deleteCoolingDown(Map<String,Object> row) {
        return row.get("delete_retry_after") instanceof java.sql.Timestamp due
            && due.toLocalDateTime().isAfter(LocalDateTime.now());
    }

    private Map<String,Object> claimDeletion(Map<String,Object> resource) {
        String token=nullable(resource,"operation_token");
        if("DELETING".equals(text(resource,"status"))) return null;
        token=UUID.randomUUID().toString();
        if(updateVersion(version(resource),"deletion_previous_status=case when status='DELETING' then deletion_previous_status else status end,status='DELETING',operation_token=?",token)!=1)return null;
        var claimed=row(((Number)resource.get("id")).longValue());
        declareOperation(token,claimed,"DELETE");
        return claimed;
    }
    private boolean retryDeletions(Lease lease,boolean beforeInventory) throws Exception {
        var pending=jdbc.queryForList("""
            select r.* from ark_managed_resource r join ark_resource_operation o on o.operation_token=r.operation_token
            where r.scope_key=? and r.status='DELETING' and r.provider_id is not null
                and o.action='DELETE' and o.status='DECLARED'
                and (r.delete_retry_after is null or r.delete_retry_after<=now())
                and (?=false or (r.resource_type='ASSET' and (
                    o.archive_lifecycle_version is null or ?=true)))
            order by case when ?=true and o.archive_lifecycle_version is null
                and r.owner_key not like 'tail-video:%' then 1 else 0 end,r.updated_at,r.id limit ?
            """,scope,beforeInventory,"controlled".equals(archiveCleanupMode),beforeInventory,beforeInventory?1:RECLAIM_PAGE_SIZE);
        for(var row:pending) deleteClaimed(row,lease);
        return !pending.isEmpty();
    }
    private boolean deleteClaimed(Map<String,Object> row,Lease lease) throws Exception {
        return deleteClaimed(row,lease,false);
    }
    private void retryDeclaredGroup(Lease lease) throws Exception {
        var pending=jdbc.queryForList("""
            select r.* from ark_managed_resource r join ark_resource_operation o on o.operation_token=r.operation_token
            where r.scope_key=? and r.status='DELETING' and r.resource_type='GROUP' and r.provider_id is not null
                and o.action='DELETE' and o.status='DECLARED' and o.archive_lifecycle_version is null
                and (r.delete_retry_after is null or r.delete_retry_after<=now())
            order by r.updated_at,r.id limit 1
            """,scope);
        for(var row:pending) deleteClaimed(row,lease,true);
    }
    private boolean deleteClaimed(Map<String,Object> row,Lease lease,boolean scopedPreflight) throws Exception {
        lease.require();
        var archiveVersions=jdbc.queryForList("select archive_lifecycle_version from ark_resource_operation where operation_token=? and archive_lifecycle_version is not null",
            Long.class,row.get("operation_token"));
        boolean archive=!archiveVersions.isEmpty();
        boolean hasChildren=false;
        if("GROUP".equals(text(row,"resource_type"))) {
            try {
                if(scopedPreflight) {
                    hasChildren=client.groupHasAssets(text(row,"provider_project"),text(row,"provider_id"));
                } else {
                    boolean unknownMembership=false;
                    for(var asset:client.listAssets(text(row,"provider_project"))) {
                        var group=asset.path("GroupId");
                        if(!knownGroup(group)) unknownMembership=true;
                        else if(text(row,"provider_id").equals(group.textValue())) {
                            hasChildren=true;
                            break;
                        }
                    }
                    if(!hasChildren && unknownMembership)
                        throw new ArkAssetClient.ProviderException("INCOMPLETE_GROUP_MEMBERSHIP",false);
                }
            } catch(ArkAssetClient.MaintenanceBudgetExhausted deferred) {
                throw deferred;
            } catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch(Exception unresolved) {
                // No DELETE was sent; leave the declaration eligible for a later preflight.
                lease.require();
                updateVersion(version(row),"delete_retry_after=?",LocalDateTime.now().plusMinutes(5));
                return false;
            }
        }
        client.requireMaintenanceCapacity();
        if (!authorizeDelete(row,archive?archiveVersions.get(0):null,hasChildren,lease)) return false;
        try {
            if("ASSET".equals(text(row,"resource_type")))client.deleteAsset(text(row,"provider_project"),text(row,"provider_id"));
            else client.deleteGroup(text(row,"provider_project"),text(row,"provider_id"));
            boolean applied=evicted(row);
            recordArchiveDispatch(archive,applied?"confirmed":"stale");
            return true;
        } catch(Exception e) {
            if(e instanceof ArkAssetClient.ProviderException p && notFound(p)) {
                boolean applied=evicted(row);
                recordArchiveDispatch(archive,applied?"confirmed":"stale");
                return true;
            }
            boolean definitive=e instanceof ArkAssetClient.ProviderException p && p.definitive();
            tx.executeWithoutResult(s -> {
                int changed=definitive
                    ?updateVersion(version(row),"status=coalesce(deletion_previous_status,'ACTIVE'),deletion_previous_status=null,error_message=?,delete_retry_after=?",
                        "素材库拒绝删除。",LocalDateTime.now().plusMinutes(5))
                    :updateVersion(version(row),"error_message=?","素材删除结果待核实。");
                evidence(nullable(row,"operation_token"),text(row,"provider_id"),definitive?"REJECTED":"UNKNOWN",changed==1,
                    e instanceof ArkAssetClient.ProviderException p?ArkAssetClient.safeCode(p.code()):e.getClass().getSimpleName());
            });
            recordArchiveDispatch(archive,definitive?"rejected":"unknown");
            return false;
        }
    }

    private void recordArchiveDispatch(boolean archive,String outcome) {
        if (archive && metrics!=null) metrics.counter("antv.ark.archive.delete.dispatch","outcome",outcome).increment();
    }

    private boolean authorizeDelete(Map<String,Object> row,Long lifecycle,boolean hasChildren,Lease lease) {
        return Boolean.TRUE.equals(tx.execute(s -> {
            var projects=lifecycle==null?List.<Map<String,Object>>of():jdbc.queryForList("select status,deleted_at,lifecycle_version from project where tenant_id=? and id=? for update",
                row.get("tenant_id"),row.get("project_id"));
            var current=jdbc.queryForList("select * from ark_managed_resource where id=? for update",row.get("id"));
            if (current.size()!=1 || !version(current.get(0)).equals(version(row))) return false;
            String token=text(row,"operation_token");
            var operation=jdbc.queryForObject("select status from ark_resource_operation where operation_token=? for update",String.class,token);
            // SENDING survives a crash before the response; inventory can resolve it without replaying DELETE.
            if (!"DECLARED".equals(operation)) return false;
            boolean stillAllowed=cleanupEnabled && (lifecycle==null || "controlled".equals(archiveCleanupMode)
                && archiveCleanupProjects.contains(((Number)row.get("project_id")).longValue()) && projects.size()==1
                && ((Number)projects.get(0).get("lifecycle_version")).longValue()==lifecycle.longValue()
                && (projects.get(0).get("deleted_at")!=null || "ARCHIVED".equals(projects.get(0).get("status"))));
            boolean sourceUnproven=stillAllowed && lifecycle!=null && !provenArchiveSource(current.get(0));
            lease.require();
            if (!stillAllowed || hasChildren || sourceUnproven || inUse(current.get(0))) {
                int changed=updateVersion(version(row),"status=coalesce(deletion_previous_status,'ACTIVE'),deletion_previous_status=null"
                    +(hasChildren?",last_used_at=now()":""));
                evidence(token,text(row,"provider_id"),"REJECTED",changed==1,
                    hasChildren?"GROUP_IN_USE":sourceUnproven?"ARCHIVE_SOURCE_UNPROVEN":lifecycle==null?"DELETE_NOT_SENT":"ARCHIVE_DELETE_NOT_SENT");
                return false;
            }
            return jdbc.update("update ark_resource_operation set status='SENDING',updated_at=now() where operation_token=? and status='DECLARED'",token)==1;
        }));
    }
    private boolean inUse(Map<String,Object> row) {
        // A historical task reference can register inventory without proving deletion ownership.
        String owner=text(row,"owner_key");
        if(owner.startsWith("adopted:")) return true;
        if((owner.startsWith("manual-asset:") || owner.startsWith("manual-group:"))
            && (row.get("tenant_id")==null || row.get("project_id")==null)) return true;
        if(text(row,"owner_key").startsWith("tail-video:") && jdbc.queryForObject("select count(*) from continuation_tail_reservation where owner_key=? and expires_at>current_timestamp and failure is null",Long.class,row.get("owner_key"))>0) return true;
        if(text(row,"owner_key").startsWith("tail-video:") && jdbc.queryForObject("""
            select count(*) from video_continuation_step s join video_continuation_run r on r.id=s.run_id
            join project p on p.id=r.project_id and p.tenant_id=r.tenant_id
            where s.tail_owner_key=? and s.tail_failure is null and s.status in ('WAITING','PREPARING') and s.task_id is null
                and r.active_slot=1 and r.status in ('PENDING','RUNNING') and p.deleted_at is null and p.status<>'ARCHIVED'
            """,Long.class,row.get("owner_key"))>0) return true;
        Object id=row.get("id");String provider=text(row,"provider_id");
        if("ASSET".equals(text(row,"resource_type")) && jdbc.queryForObject("""
            select count(*) from video_continuation_image_waiter w
            join video_continuation_step s on s.run_id=w.run_id and s.storyboard_id=w.storyboard_id
            join video_continuation_run r on r.id=w.run_id
            join project p on p.id=r.project_id and p.tenant_id=r.tenant_id
            where w.resource_id=? and s.task_id is null and s.status in ('WAITING','PREPARING')
                and r.active_slot=1 and r.status in ('PENDING','RUNNING') and p.deleted_at is null and p.status<>'ARCHIVED'
            """,Long.class,id)>0)return true;
        // Start from protected tasks, not the potentially unbounded consumer history of this resource.
        if(jdbc.queryForObject("""
            select exists (
                select /*+ JOIN_ORDER(v,c) */ 1 from ai_video_task v
                join ark_asset_consumer c on c.video_task_id=v.id and c.resource_id=?
                where v.deleted_at is null and v.status in ('PENDING','SUBMITTING','GENERATING')
            ) or exists (
                select /*+ JOIN_ORDER(v,c) */ 1 from ai_video_task v
                join ark_asset_consumer c on c.video_task_id=v.id and c.resource_id=?
                where v.external_status in ('SUBMIT_UNKNOWN','QUERY_UNKNOWN')
            ) or exists (
                select /*+ JOIN_ORDER(r,c) */ 1 from seedance_avatar_recovery r
                join ark_asset_consumer c on c.recovery_id=r.id and c.resource_id=?
                where r.status in ('PENDING','RUNNING')
            ) or exists (
                select /*+ JOIN_ORDER(e,f,c) */ 1 from ai_execution_task e
                join free_creation f on f.execution_id=e.id
                join ark_asset_consumer c on c.free_creation_id=f.id and c.resource_id=?
                where e.status in ('PENDING','RUNNING')
            ) or exists (
                select /*+ JOIN_ORDER(f,e,c) */ 1 from free_creation f
                join ai_execution_task e on e.id=f.execution_id
                join ark_asset_consumer c on c.free_creation_id=f.id and c.resource_id=?
                where f.provider_result_pending=1
            )
            """,Boolean.class,id,id,id,id,id)) return true;
        if("ASSET".equals(text(row,"resource_type"))) {
            if(jdbc.queryForObject("select count(*) from virtual_avatar_task where resource_id=? and resource_generation=? and resource_scope=? and provider_project=? and tenant_id=? and project_id=? and (status in ('QUEUED','RUNNING') or error_code in ('SUBMISSION_UNKNOWN','STORAGE_FAILED','QUERY_FAILED','POLL_TIMEOUT'))",
                Long.class,id,row.get("generation"),row.get("scope_key"),row.get("provider_project"),row.get("tenant_id"),row.get("project_id"))>0)return true;
            if(jdbc.queryForObject("select count(*) from virtual_avatar_task where provider_project=? and provider_asset_id=? and status in ('QUEUED','RUNNING')",Long.class,row.get("provider_project"),provider)>0) return true;
            // Also protect legacy tasks created before consumers were introduced.
            return protectedByVideoSnapshot(provider);
        } else {
            if(jdbc.queryForObject("select count(*) from virtual_avatar_task where group_resource_id=? and group_resource_generation=? and group_resource_scope=? and provider_project=? and tenant_id=? and project_id=? and (status in ('QUEUED','RUNNING') or error_code='SUBMISSION_UNKNOWN')",
                Long.class,id,row.get("generation"),row.get("scope_key"),row.get("provider_project"),row.get("tenant_id"),row.get("project_id"))>0)return true;
            if(jdbc.queryForObject("select count(*) from ark_managed_resource where scope_key=? and provider_project=? and provider_group_id=? and status not in ('EVICTED','NEW')",Long.class,scope,row.get("provider_project"),provider)>0) return true;
            if(jdbc.queryForObject("select count(*) from virtual_avatar_task where provider_project=? and provider_group_id=? and status in ('QUEUED','RUNNING')",Long.class,row.get("provider_project"),provider)>0) return true;
        }
        return false;
    }
    boolean protectedByVideoSnapshot(String provider) {
        return Boolean.TRUE.equals(jdbc.query("""
            select t.id,%s from ai_video_task t
            where deleted_at is null and status in ('PENDING','SUBMITTING','GENERATING')
            union all
            select t.id,%s from ai_video_task t
            where external_status in ('SUBMIT_UNKNOWN','QUERY_UNKNOWN')
              and (deleted_at is not null or status not in ('PENDING','SUBMITTING','GENERATING'))
            """.formatted(VideoSnapshots.BODY,VideoSnapshots.BODY),rs -> {
            while (rs.next()) {
                var snapshot=rs.getString(2);
                try {
                    var body=json.readTree(VideoSnapshots.require(rs.getLong(1),snapshot));
                    if(!body.isObject() || body.isEmpty())return true;
                    for(JsonNode ref:body.path("references"))
                        if(provider.equals(ref.path("providerAssetId").asText().replaceFirst("^asset://","")))return true;
                } catch(java.io.IOException | IllegalStateException invalid) {return true;}
            }
            return false;
        }));
    }

    private boolean evicted(Map<String,Object> row) {
        return Boolean.TRUE.equals(tx.execute(s -> {
            int changed=updateVersion(version(row),"status='EVICTED',error_message=null");
            if("DELETING".equals(text(row,"status")))evidence(nullable(row,"operation_token"),text(row,"provider_id"),"SUCCEEDED",changed==1,null);
            if(changed!=1)return false;
            if("ASSET".equals(text(row,"resource_type")) && row.get("tenant_id")!=null && row.get("project_id")!=null) {
                int cleared=jdbc.update("update asset_visual_variant set virtual_avatar_asset_id=null,virtual_avatar_resource_id=null,virtual_avatar_generation=null,updated_at=now() where tenant_id=? and project_id=? and virtual_avatar_asset_id=? and ((virtual_avatar_resource_id=? and virtual_avatar_generation=?)"
                    +" or (virtual_avatar_resource_id is null and virtual_avatar_generation is null and exists (select 1 from virtual_avatar_task t where t.tenant_id=asset_visual_variant.tenant_id and t.project_id=asset_visual_variant.project_id and t.variant_id=asset_visual_variant.id and t.status='SUCCEEDED' and t.provider_asset_id=asset_visual_variant.virtual_avatar_asset_id and t.provider_project=? and t.resource_id=? and t.resource_generation=? and t.resource_scope=? and (t.source_image_result_id=asset_visual_variant.current_image_result_id or (t.source_image_result_id is null and asset_visual_variant.current_image_result_id is null)) and t.source_image_url=asset_visual_variant.current_image_url)))",
                    row.get("tenant_id"),row.get("project_id"),row.get("provider_id"),row.get("id"),row.get("generation"),row.get("provider_project"),row.get("id"),row.get("generation"),row.get("scope_key"));
                if(cleared>0)cache.invalidateProjectAfterCommit(((Number)row.get("tenant_id")).longValue(),((Number)row.get("project_id")).longValue(),com.antshorttv.querycache.QueryResultCache.Region.SCRIPT);
            }
            return true;
        }));
    }
    private void adoptManualResources(Inventory inventory) {
        for(var task:jdbc.queryForList("select * from virtual_avatar_task where provider_group_id is not null")) {
            String prefix=text(task,"provider_project")+"/";
            if(inventory.groups.containsKey(prefix+text(task,"provider_group_id")))adopt(task,"GROUP","provider_group_id",null);
            if(inventory.assets.containsKey(prefix+text(task,"provider_asset_id")))adopt(task,"ASSET","provider_asset_id",text(task,"provider_group_id"));
        }
    }
    private void adopt(Map<String,Object> task,String type,String field,String group) {
        String id=text(task,field);
        if(jdbc.queryForObject("select count(*) from ark_managed_resource where scope_key=? and provider_project=? and resource_type=? and provider_id=?",Long.class,scope,task.get("provider_project"),type,id)>0)return;
        try {jdbc.update("insert into ark_managed_resource(scope_key,provider_project,resource_type,owner_key,provider_id,provider_group_id,provider_name,tenant_id,project_id,status,created_at,last_used_at) values(?,?,?,?,?,?,?,?,?,'ACTIVE',?,?)",scope,task.get("provider_project"),type,"adopted:"+id,id,group,text(task,"title"),task.get("tenant_id"),task.get("project_id"),task.get("created_at"),task.get("updated_at"));}
        catch(DuplicateKeyException ignored) {}
    }
    private Lease lock() {
        requireAccountIdentity();
        String token=UUID.randomUUID().toString();
        if(jdbc.update("update ark_asset_scope set lease_token=?,lease_until=? where scope_key=? and (lease_until is null or lease_until<now())",token,LocalDateTime.now().plusMinutes(2),scope)!=1)
            throw new Waiting(WaitReason.ACCOUNT_BUSY,"素材库正在处理其他任务，请稍候。");
        return new Lease(token);
    }
    private class Lease implements AutoCloseable {
        final String token;final ScheduledFuture<?> heartbeat;
        Lease(String token) {this.token=token;heartbeat=HEARTBEATS.scheduleAtFixedRate(() -> {
            try {jdbc.update("update ark_asset_scope set lease_until=? where scope_key=? and lease_token=?",LocalDateTime.now().plusMinutes(2),scope,token);} catch(Exception ignored) {}
        },20,20,TimeUnit.SECONDS);}
        void require() {if(jdbc.queryForObject("select count(*) from ark_asset_scope where scope_key=? and lease_token=? and lease_until>now()",Long.class,scope,token)!=1)throw new Waiting("素材库处理租约已失效，等待重新确认状态。");}
        public void close() {heartbeat.cancel(false);jdbc.update("update ark_asset_scope set lease_token=null,lease_until=null where scope_key=? and lease_token=?",scope,token);}
    }
    private Map<String,Object> row(long id) {return jdbc.queryForMap("select * from ark_managed_resource where id=?",id);}
    private static boolean notFound(ArkAssetClient.ProviderException e) {return e.definitive() && (e.code().toLowerCase(Locale.ROOT).contains("notfound") || e.code().contains("NotFound") || e.code().equals("HTTP_404"));}
    private static String imageKey(long tenant,Long project,String path,String url) {return "image:"+tenant+":"+project+":"+digest(path!=null && !path.isBlank()?"path:"+path:"url:"+url);}
    private static String digest(String source) {try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private static String text(Map<String,Object> row,String key) {return row.get(key)==null?"":String.valueOf(row.get(key));}
    private static String nullable(Map<String,Object> row,String key) {String value=text(row,key);return value.isBlank()?null:value;}
    private static String safe(String value) {if(value==null)return "素材库请求失败。";return value.substring(0,Math.min(900,value.length())).replaceAll("([?&](?:token|signature|api_key|access_key|secret_key)=)[^&\\s]+","$1***");}
}
