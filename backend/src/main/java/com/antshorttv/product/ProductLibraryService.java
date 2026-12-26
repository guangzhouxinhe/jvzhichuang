package com.antshorttv.product;

import com.antshorttv.security.TenantContextResolver;
import com.antshorttv.storage.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductLibraryService {
    private static final List<String> VIEWS = List.of("FRONT", "SIDE", "BACK");
    private final JdbcTemplate jdbc; private final TenantContextResolver tenants; private final MediaUploadSessionService uploads;
    private final ObjectStorageService storage; private final ObjectStorageKeyFactory keys; private final ObjectMapper json;
    public ProductLibraryService(JdbcTemplate jdbc, TenantContextResolver tenants, MediaUploadSessionService uploads, ObjectStorageService storage, ObjectStorageKeyFactory keys, ObjectMapper json) {
        this.jdbc=jdbc; this.tenants=tenants; this.uploads=uploads; this.storage=storage; this.keys=keys; this.json=json;
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> list(Long tenantId) {
        tenants.requireActiveMember(tenantId);
        var rows=jdbc.queryForList("select id,name,description,status,created_at,updated_at from product_catalog where tenant_id=? and deleted_at is null order by updated_at desc,id desc",tenantId);
        rows.forEach(p -> p.put("skus", skus(tenantId, ((Number)p.get("id")).longValue()))); return rows;
    }
    @Transactional public Map<String,Object> create(Long tenantId, ProductLibraryRequests.CreateProduct b) {
        var c=tenants.requireActiveMember(tenantId); var now=LocalDateTime.now(ZoneOffset.UTC);
        var id=jdbc.queryForObject("insert into product_catalog(tenant_id,name,description,status,created_by,created_at,updated_at) values(?,?,?,?,?,?,?)", Long.class, tenantId,b.name().trim(),b.description(),"ACTIVE",c.userId(),now,now);
        return list(tenantId).stream().filter(x -> Objects.equals(((Number)x.get("id")).longValue(),id)).findFirst().orElseThrow();
    }
    @Transactional public Map<String,Object> createSku(Long tenantId, Long productId, ProductLibraryRequests.CreateSku b) {
        var c=tenants.requireActiveMember(tenantId); requireProduct(tenantId,productId); var now=LocalDateTime.now(ZoneOffset.UTC);
        var id=jdbc.queryForObject("insert into product_catalog_sku(tenant_id,product_id,sku_code,name,description,version,created_at,updated_at) values(?,?,?,?,?,?,?,?)",Long.class,tenantId,productId,b.skuCode().trim(),b.name().trim(),b.description(),1,now,now);
        return skus(tenantId,productId).stream().filter(x -> Objects.equals(((Number)x.get("id")).longValue(),id)).findFirst().orElseThrow();
    }
    @Transactional public Map<String,Object> saveView(Long tenantId, Long productId, Long skuId, ProductLibraryRequests.SaveView b) {
        var c=tenants.requireActiveMember(tenantId); var type=b.viewType().trim().toUpperCase(Locale.ROOT);
        if(!VIEWS.contains(type)) throw new IllegalArgumentException("视图类型必须是 FRONT、SIDE 或 BACK。"); requireSku(tenantId,productId,skuId);
        var up=uploads.requireCompleted(c.userId(),tenantId,b.sessionToken());
        if(up.contentType()==null || !up.contentType().toLowerCase(Locale.ROOT).startsWith("image/")) throw new IllegalArgumentException("产品三视图只能上传图片文件。");
        var key=keys.productViewOriginal(tenantId,productId,skuId,type,UUID.randomUUID().toString().replace("-",""),extension(up.contentType()));
        var stored=storage.promoteVerifiedUpload(storage.metadata(up.objectKey()),key); var now=LocalDateTime.now(ZoneOffset.UTC);
        var version=jdbc.queryForObject("select coalesce(max(version),0)+1 from product_catalog_view where tenant_id=? and sku_id=? and view_type=? and deleted_at is null",Long.class,tenantId,skuId,type);
        jdbc.update("insert into product_catalog_view(tenant_id,product_id,sku_id,view_type,object_key,mime_type,file_size,etag,version,created_by,created_at) values(?,?,?,?,?,?,?,?,?,?,?)",tenantId,productId,skuId,type,stored.key(),up.contentType(),up.size(),up.eTag(),version,c.userId(),now);
        return skus(tenantId,productId).stream().filter(x -> Objects.equals(((Number)x.get("id")).longValue(),skuId)).findFirst().orElseThrow();
    }
    @Transactional public Map<String,Object> bindVideoTask(Long tenantId, ProductLibraryRequests.BindVideoTask b) {
        var c=tenants.requireActiveMember(tenantId); requireProduct(tenantId,b.productId()); requireSku(tenantId,b.productId(),b.skuId());
        if(jdbc.queryForObject("select count(*) from ai_video_task where tenant_id=? and project_id=? and id=? and storyboard_id=? and deleted_at is null",Integer.class,tenantId,b.projectId(),b.taskId(),b.storyboardId())==0) throw new IllegalArgumentException("视频任务不属于当前团队或镜头。");
        var views=jdbc.queryForList("select v.view_type as viewType,v.object_key as objectKey,v.version from product_catalog_view v where v.tenant_id=? and v.product_id=? and v.sku_id=? and v.deleted_at is null and v.version=(select max(v2.version) from product_catalog_view v2 where v2.tenant_id=v.tenant_id and v2.sku_id=v.sku_id and v2.view_type=v.view_type and v2.deleted_at is null)",tenantId,b.productId(),b.skuId());
        if(views.size()!=3) throw new IllegalArgumentException("当前 SKU 缺少完整三视图。");
        var sku=jdbc.queryForMap("select version from product_catalog_sku where tenant_id=? and product_id=? and id=? and deleted_at is null",tenantId,b.productId(),b.skuId());
        try { jdbc.update("insert into viral_recreation_product_binding(tenant_id,project_id,task_id,storyboard_id,product_id,sku_id,sku_version,views_snapshot_json,created_by,created_at) values(?,?,?,?,?,?,?,?,?,?) on duplicate key update storyboard_id=values(storyboard_id),product_id=values(product_id),sku_id=values(sku_id),sku_version=values(sku_version),views_snapshot_json=values(views_snapshot_json),created_by=values(created_by),created_at=values(created_at)",tenantId,b.projectId(),b.taskId(),b.storyboardId(),b.productId(),b.skuId(),sku.get("version"),json.writeValueAsString(views),c.userId(),LocalDateTime.now(ZoneOffset.UTC)); } catch(JsonProcessingException e){ throw new IllegalStateException(e); }
        return Map.of("taskId",b.taskId(),"productId",b.productId(),"skuId",b.skuId(),"skuVersion",sku.get("version"),"views",views);
    }
    private List<Map<String,Object>> skus(Long t,Long p){ var rows=jdbc.queryForList("select id,sku_code as skuCode,name,description,version from product_catalog_sku where tenant_id=? and product_id=? and deleted_at is null order by id",t,p); rows.forEach(r -> { var v=jdbc.queryForList("select view_type as viewType,object_key as objectKey,mime_type as mimeType,file_size as fileSize,etag,version from product_catalog_view where tenant_id=? and sku_id=? and deleted_at is null order by view_type,version desc",t,r.get("id")); r.put("views",v); }); return rows; }
    private void requireProduct(Long t,Long p){if(jdbc.queryForObject("select count(*) from product_catalog where tenant_id=? and id=? and deleted_at is null",Integer.class,t,p)==0)throw new IllegalArgumentException("产品不存在。");}
    private void requireSku(Long t,Long p,Long s){if(jdbc.queryForObject("select count(*) from product_catalog_sku where tenant_id=? and product_id=? and id=? and deleted_at is null",Integer.class,t,p,s)==0)throw new IllegalArgumentException("SKU 不存在。");}
    private String extension(String type){return type.contains("png")?"png":type.contains("webp")?"webp":type.contains("jpeg")?"jpg":"bin";}
}
