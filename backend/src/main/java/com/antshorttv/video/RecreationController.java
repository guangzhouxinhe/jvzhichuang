package com.antshorttv.video;

import com.antshorttv.ai.AiModelRouter;
import com.antshorttv.common.*;
import com.antshorttv.product.ProductLibraryService;
import com.antshorttv.project.ProjectProductionAdmission;
import com.antshorttv.rbac.*;
import com.antshorttv.security.TenantContext;
import com.antshorttv.storage.ObjectStorageService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequirePermission("MENU:VIDEO_DECOMPOSITION")
@RequestMapping("/api/projects/{project}/recreations")
public class RecreationController {
    private final JdbcTemplate db;
    private final ProjectPermissionGuard guard;
    private final RbacPermissionService permissions;
    private final VideoDecompositionService analysis;
    private final VideoDecompositionEpisodeMapper episodes;
    private final ObjectStorageService storage;
    private final ProductLibraryService products;
    private final AiModelRouter models;
    private final RecreationGeneration generation;

    public RecreationController(JdbcTemplate db,ProjectPermissionGuard guard,RbacPermissionService permissions,
        VideoDecompositionService analysis,VideoDecompositionEpisodeMapper episodes,ObjectStorageService storage,
        ProductLibraryService products,AiModelRouter models,RecreationGeneration generation) {
        this.db=db; this.guard=guard; this.permissions=permissions; this.analysis=analysis;
        this.episodes=episodes; this.storage=storage; this.products=products; this.models=models; this.generation=generation;
    }

    record Create(@NotBlank @Size(max=200) String name,@NotBlank @Size(max=64) String requestId,
        @NotNull Long analysisModelId,@NotNull Long textModelId,@NotNull Long imageModelId,
        @NotNull Long videoModelId,@NotNull @Valid VideoUploadMetadataRequest video) {}
    record Edit(@Positive int version,@NotBlank @Size(max=3500) String prompt,@NotNull @Size(max=1000) String dialogue,
        Long productId, Long skuId, Long skuVersion) {}
    record Version(@Positive int version) {}
    record Generate(@Positive int version,@Min(4) @Max(15) int seconds,@NotNull Long modelId,@NotBlank @Size(max=3500) String prompt) {}

    private TenantContext access(HttpServletRequest req,long project,String permission) {
        return guard.require(TenantRequestSupport.tenantId(req),project,permission);
    }
    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR,message);
    }
    private static final String HEAD="""
        select t.id,t.project_id as projectId,t.text_model_id as textModelId,t.image_model_id as imageModelId,
          t.video_model_id as videoModelId,t.imported_episode_no as episodeNo,b.name,b.model_id as analysisModelId,
          e.status,e.draft_version as version,e.error_message as errorMessage,e.retryable,e.created_at as createdAt,
          e.duration_seconds as durationSeconds,e.storage_path as sourceKey,t.export_status as exportStatus,
          t.export_error as exportError,t.export_key as exportKey
        from viral_recreation_task t join video_decomposition_episode e
          on e.id=t.id and e.tenant_id=t.tenant_id and e.project_id=t.project_id and e.recreation=true
        join video_decomposition_batch b on b.id=e.batch_id and b.tenant_id=t.tenant_id and b.deleted_at is null
        where t.tenant_id=? and t.project_id=?
        """;
    @GetMapping
    public ApiResponse<?> list(@PathVariable long project,HttpServletRequest req) {
        var c=access(req,project,"PROJECT:VIEW");
        var rows=db.queryForList(HEAD+" order by t.id desc limit 100",c.tenantId(),project);
        rows.forEach(row -> {row.remove("sourceKey");row.remove("exportKey");});
        return ApiResponse.success(rows);
    }

    private Map<String,Object> head(long tenant,long project,long id,boolean lock) {
        return db.queryForList(HEAD+" and t.id=?"+(lock?" for update":""),tenant,project,id)
            .stream().findFirst().orElseThrow(()->new BusinessException(ErrorCode.NOT_FOUND,"复刻任务不存在。"));
    }
    private String signed(Object key) {
        return key==null?null:storage.deliveryUrl(key.toString(),Instant.now().plusSeconds(1800)).url();
    }
    @GetMapping("/{id}")
    public ApiResponse<?> detail(@PathVariable long project,@PathVariable long id,HttpServletRequest req) {
        var c=access(req,project,"PROJECT:VIEW");
        var task=head(c.tenantId(),project,id,false);
        task.put("sourceUrl",signed(task.remove("sourceKey")));
        var exportKey=task.remove("exportKey");
        if(exportKey!=null && permissions.hasPermission(c,"EPISODE_VERSION:DOWNLOAD",project))
            task.put("downloadUrl",storage.downloadUrl(exportKey.toString(),"recreation-"+id+".mp4",Instant.now().plusSeconds(1800)));
        var shots=db.queryForList("""
            select s.shot_no as shotNo,s.start_ms as startMs,s.end_ms as endMs,s.observation,s.prompt,s.dialogue,
              s.product_id as productId,s.sku_id as skuId,s.sku_version as skuVersion,s.storyboard_id as storyboardId,
              s.video_task_id as videoTaskId,v.status as videoStatus,v.error_message as videoError,
              (select r.storage_path from ai_video_result r where r.task_id=v.id and r.tenant_id=s.tenant_id
                and r.project_id=s.project_id and r.status='ACTIVE' order by r.id desc limit 1) as videoKey
            from viral_recreation_shot s left join ai_video_task v on v.id=s.video_task_id
                and v.project_id=s.project_id and v.tenant_id=s.tenant_id and v.deleted_at is null
            where s.tenant_id=? and s.project_id=? and s.task_id=? order by s.shot_no
            """,c.tenantId(),project,id);
        shots.forEach(row -> row.put("videoUrl",signed(row.remove("videoKey"))));
        task.put("shots",shots);
        return ApiResponse.success(task);
    }

    @PostMapping
    @Transactional
    public ApiResponse<?> create(@PathVariable long project,@Valid @RequestBody Create b,HttpServletRequest req) {
        var c=access(req,project,"AI_SERVICE:USE");
        ProjectProductionAdmission.lockWritable(db,c.tenantId(),project);
        var duplicate=db.queryForList("""
            select id from viral_recreation_task where tenant_id=? and project_id=? and created_by=? and request_id=? for update
            """,Long.class,c.tenantId(),project,c.userId(),b.requestId());
        if(!duplicate.isEmpty()) return ApiResponse.success(duplicate.get(0));
        if(b.video().durationSeconds()==null || b.video().mimeType()==null || b.video().mimeType().isBlank())
            throw invalid("无法读取视频时长或类型。");
        models.route(b.analysisModelId(),"VIDEO_UNDERSTANDING");
        models.route(b.textModelId(),"TEXT");
        models.route(b.imageModelId(),"IMAGE");
        models.route(b.videoModelId(),"VIDEO");
        var episode=analysis.enqueue(c,new CreateVideoDecompositionBatchRequest(b.name(),b.analysisModelId(),List.of(b.video())),project);
        db.update("""
            insert into viral_recreation_task(id,tenant_id,project_id,created_by,request_id,text_model_id,image_model_id,video_model_id)
            values(?,?,?,?,?,?,?,?)
            """,episode.getId(),c.tenantId(),project,c.userId(),b.requestId(),b.textModelId(),b.imageModelId(),b.videoModelId());
        return ApiResponse.success(episode.getId());
    }

    @PostMapping("/{id}/retry")
    @Transactional
    public ApiResponse<?> retry(@PathVariable long project,@PathVariable long id,HttpServletRequest req) {
        var c=access(req,project,"AI_SERVICE:USE");
        ProjectProductionAdmission.lockWritable(db,c.tenantId(),project);
        var task=head(c.tenantId(),project,id,true);
        if(!"FAILED".equals(task.get("status")) || task.get("episodeNo")!=null) throw invalid("当前任务不可重试。");
        var episode=episodes.selectById(id);
        if(!c.userId().equals(episode.getCreatedBy())) throw new BusinessException(ErrorCode.FORBIDDEN,"仅创建人可重试。");
        analysis.retryAnalysis(episode,"VIDEO_ANALYSIS");
        return ApiResponse.success(id);
    }

    private void check(long tenant,long project,long id,int version,boolean imported) {
        ProjectProductionAdmission.lockWritable(db,tenant,project);
        var row=head(tenant,project,id,true);
        if(Set.of("PENDING","RUNNING").contains(String.valueOf(row.get("exportStatus")))) throw invalid("正在合成成片。");
        if(!"SUCCEEDED".equals(row.get("status")) || ((Number)row.get("version")).intValue()!=version
            || (row.get("episodeNo")!=null)!=imported) throw invalid("任务状态或版本已变化，请刷新后再操作。");
    }
    private ApiResponse<?> advance(long tenant,long project,long id,int version) {
        if(db.update("""
            update video_decomposition_episode set draft_version=draft_version+1,updated_at=current_timestamp
            where tenant_id=? and project_id=? and id=? and draft_version=? and recreation=true
            """,tenant,project,id,version)!=1) throw invalid("草稿已变化。");
        return ApiResponse.success(version+1);
    }
    private String snapshot(TenantContext c,Long product,Long sku,Long version,String prompt) {
        if(product==null && sku==null && version==null && !prompt.contains("{{product}}")) return null;
        if(product==null || sku==null || version==null) throw invalid("请选择完整商品三视图或移除商品占位符。");
        if(!permissions.hasPermission(c,"MENU:ASSET_LIBRARY")) throw new BusinessException(ErrorCode.FORBIDDEN,"无产品库权限。");
        return products.snapshot(c.tenantId(),product,sku,version);
    }

    @PutMapping("/{id}/shots/{no}")
    @Transactional
    public ApiResponse<?> edit(@PathVariable long project,@PathVariable long id,@PathVariable int no,
        @Valid @RequestBody Edit b,HttpServletRequest req) {
        var c=access(req,project,"STORYBOARD:EDIT");
        check(c.tenantId(),project,id,b.version(),false);
        if(!RecreationAnalysis.valid(b.prompt(),3500) || !RecreationAnalysis.valid(b.dialogue(),1000))
            throw invalid("请检查提示词和台词。");
        var frozen=snapshot(c,b.productId(),b.skuId(),b.skuVersion(),b.prompt());
        if(db.update("""
            update viral_recreation_shot set prompt=?,dialogue=?,product_id=?,sku_id=?,sku_version=?,views_snapshot_json=?
            where tenant_id=? and project_id=? and task_id=? and shot_no=?
            """,b.prompt(),b.dialogue(),b.productId(),b.skuId(),b.skuVersion(),frozen,c.tenantId(),project,id,no)!=1)
            throw invalid("镜头不存在。");
        return advance(c.tenantId(),project,id,b.version());
    }

    @PostMapping("/{id}/import")
    @Transactional
    public ApiResponse<?> confirm(@PathVariable long project,@PathVariable long id,@Valid @RequestBody Version b,HttpServletRequest req) {
        var c=access(req,project,"STORYBOARD:EDIT");
        var t=c.tenantId();
        check(t,project,id,b.version(),false);
        int next=1;
        for(String table:List.of("storyboard","script_episode")) {
            var numbers=db.queryForList("select episode_no from "+table+
                " where tenant_id=? and project_id=? order by episode_no desc limit 1 for update",Integer.class,t,project);
            if(!numbers.isEmpty()) next=Math.max(next,numbers.get(0)+1);
        }
        var shots=db.queryForList("""
            select * from viral_recreation_shot where tenant_id=? and project_id=? and task_id=? order by shot_no for update
            """,t,project,id);
        if(shots.isEmpty()) throw invalid("没有可导入的镜头。");
        for(var shot:shots) {
            String prompt=(String)shot.get("prompt");
            String frozen=snapshot(c,(Long)shot.get("product_id"),(Long)shot.get("sku_id"),(Long)shot.get("sku_version"),prompt);
            if(!Objects.equals(frozen,shot.get("views_snapshot_json"))) throw invalid("商品三视图已变化。");
            var keys=new GeneratedKeyHolder();
            int episode=next;
            db.update(conn -> {
                var stmt=conn.prepareStatement("""
                    insert into storyboard(tenant_id,project_id,episode_no,shot_no,storyboard_no,visual_description,
                      dialogue,duration_seconds,video_prompt,status,created_by,created_at,updated_at)
                    values(?,?,?,?,?,?,?,?,?,'DRAFT',?,current_timestamp,current_timestamp)
                    """,java.sql.Statement.RETURN_GENERATED_KEYS);
                stmt.setLong(1,t); stmt.setLong(2,project); stmt.setInt(3,episode);
                stmt.setObject(4,shot.get("shot_no")); stmt.setObject(5,shot.get("shot_no"));
                stmt.setObject(6,shot.get("observation")); stmt.setObject(7,shot.get("dialogue"));
                stmt.setInt(8,Math.max(1,((int)shot.get("end_ms")-(int)shot.get("start_ms")+999)/1000));
                stmt.setString(9,prompt.replace("{{product}}","商品")); stmt.setLong(10,c.userId());
                return stmt;
            },keys);
            db.update("update viral_recreation_shot set storyboard_id=? where tenant_id=? and project_id=? and task_id=? and shot_no=?",
                keys.getKey(),t,project,id,shot.get("shot_no"));
        }
        db.update("update viral_recreation_task set imported_episode_no=? where tenant_id=? and project_id=? and id=?",next,t,project,id);
        return advance(t,project,id,b.version());
    }

    @PostMapping("/{id}/shots/{no}/generate")
    @Transactional
    public ApiResponse<?> generate(@PathVariable long project,@PathVariable long id,@PathVariable int no,
        @Valid @RequestBody Generate b,HttpServletRequest req) {
        var c=access(req,project,"AI_VIDEO_TASK:CREATE");
        guard.require(c.tenantId(),project,"AI_SERVICE:USE");
        check(c.tenantId(),project,id,b.version(),true);
        generation.submit(c,project,id,no,b,req);
        return advance(c.tenantId(),project,id,b.version());
    }

    @PostMapping("/{id}/export")
    @Transactional
    public ApiResponse<?> export(@PathVariable long project,@PathVariable long id,@Valid @RequestBody Version b,HttpServletRequest req) {
        var c=access(req,project,"EPISODE_COMPOSE:CREATE");
        check(c.tenantId(),project,id,b.version(),true);
        RecreationExport.sources(db,c.tenantId(),project,id);
        db.update("""
            update viral_recreation_task set export_status='PENDING',export_updated_at=current_timestamp,
              export_token=?,export_error=null where tenant_id=? and project_id=? and id=?
            """,UUID.randomUUID().toString(),c.tenantId(),project,id);
        return advance(c.tenantId(),project,id,b.version());
    }
}
