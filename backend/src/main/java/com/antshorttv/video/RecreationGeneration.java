package com.antshorttv.video;

import com.antshorttv.common.*;
import com.antshorttv.rbac.RbacPermissionService;
import com.antshorttv.script.StoryboardPromptCompiler;
import com.antshorttv.security.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class RecreationGeneration {
    private final JdbcTemplate db;
    private final AiVideoTaskService videos;
    private final ModelAccessibleVideoUrlResolver urls;
    private final RbacPermissionService permissions;
    private final ObjectMapper json;

    RecreationGeneration(JdbcTemplate db,AiVideoTaskService videos,ModelAccessibleVideoUrlResolver urls,
        RbacPermissionService permissions,ObjectMapper json) {
        this.db=db; this.videos=videos; this.urls=urls; this.permissions=permissions; this.json=json;
    }

    void submit(TenantContext c,long project,long id,int no,RecreationController.Generate request,HttpServletRequest req) {
        var t=c.tenantId();
        var shot=db.queryForList("""
            select s.*,v.status as previous_status from viral_recreation_shot s
            join storyboard b on b.id=s.storyboard_id and b.tenant_id=s.tenant_id and b.project_id=s.project_id and b.deleted_at is null
            left join ai_video_task v on v.id=s.video_task_id and v.tenant_id=s.tenant_id and v.project_id=s.project_id
            where s.tenant_id=? and s.project_id=? and s.task_id=? and s.shot_no=? for update
            """,t,project,id,no).stream().findFirst().orElseThrow(()->new BusinessException(ErrorCode.NOT_FOUND,"分镜不存在。"));
        if(Set.of("PENDING","SUBMITTING","GENERATING","RUNNING","SETTLING").contains(String.valueOf(shot.get("previous_status"))))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,"镜头正在生成中。");
        Long board=(Long)shot.get("storyboard_id");
        List<VideoTaskReferenceResolver.ResolvedReference> views=List.of();
        String prompt=request.prompt();
        if(!RecreationAnalysis.valid(prompt,3500) || (shot.get("sku_id")==null && prompt.contains("{{product}}")))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,"视频提示词或商品引用无效。");
        if(shot.get("sku_id")!=null) {
            if(!permissions.hasPermission(c,"MENU:ASSET_LIBRARY")) throw new BusinessException(ErrorCode.FORBIDDEN,"无产品库权限。");
            views=references(t,shot);
            prompt="图片1、图片2、图片3分别是同一商品的正面、侧面和背面，保持外观一致。\n"+prompt.replace("{{product}}","该商品");
        }
        if(!shot.get("dialogue").toString().isBlank()) prompt+="\n台词："+shot.get("dialogue");
        var body=new CreateAiVideoTaskRequest(board,request.modelId(),prompt,null,null,null,null,null,
            request.seconds(),null,null,true,false,null,null,null,false,false);
        var task=videos.createWithReferences(t,project,body,req,views);
        if(!views.isEmpty()) db.update("""
            insert into viral_recreation_product_binding
             (tenant_id,project_id,task_id,storyboard_id,product_id,sku_id,sku_version,views_snapshot_json,created_by,created_at)
            values(?,?,?,?,?,?,?,?,?,current_timestamp)
            """,t,project,task.id(),board,shot.get("product_id"),shot.get("sku_id"),shot.get("sku_version"),
            shot.get("views_snapshot_json"),c.userId());
        db.update("""
            update viral_recreation_shot set video_task_id=? where tenant_id=? and project_id=? and task_id=? and shot_no=?
            """,task.id(),t,project,id,no);
        db.update("update viral_recreation_task set video_model_id=?,export_key=null,export_status=null,export_error=null where tenant_id=? and project_id=? and id=?",
            request.modelId(),t,project,id);
    }

    private List<VideoTaskReferenceResolver.ResolvedReference> references(long tenant,Map<String,Object> shot) {
        var refs=new ArrayList<VideoTaskReferenceResolver.ResolvedReference>();
        var sides=List.of("FRONT","SIDE","BACK");
        try {
            var frozen=json.readTree((String)shot.get("views_snapshot_json"));
            if(!frozen.isArray() || frozen.size()!=3) throw new IllegalArgumentException();
            for(var view:frozen) {
                int index=refs.size()+1;
                String side=sides.get(index-1);
                String key=view.path("objectKey").asText();
                long viewId=view.path("id").asLong();
                if(!key.startsWith("products/"+tenant+"/"+shot.get("product_id")+"/"+shot.get("sku_id")+"/")
                    || db.queryForObject("""
                        select count(*) from product_catalog_view where tenant_id=? and product_id=? and sku_id=?
                          and id=? and view_type=? and version=? and object_key=? and deleted_at is null
                        """,Integer.class,tenant,shot.get("product_id"),shot.get("sku_id"),viewId,side,
                        view.path("version").asLong(),key)!=1) throw new IllegalArgumentException();
                var ref=new StoryboardPromptCompiler.Reference("IMAGE",index,"图片"+index,"reference_image",
                    "PRODUCT_VIEW",viewId,null,null,null,side,index);
                refs.add(new VideoTaskReferenceResolver.ResolvedReference(ref,side,key,urls.resolve(key),
                    key.substring(key.lastIndexOf('.')+1),view.path("fileSize").asLong(),null,null,null,null));
            }
        } catch(com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,"商品三视图快照不可用。");
        }
        return List.copyOf(refs);
    }
}
