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
    private final ObjectStorageService storage;
    private final ObjectMapper json;
    public ProductLibraryService(JdbcTemplate jdbc, TenantContextResolver tenants, MediaUploadSessionService uploads, ObjectStorageService storage, ObjectMapper json) {
        this.jdbc=jdbc; this.tenants=tenants; this.uploads=uploads; this.storage=storage; this.json=json;
    }
    private long insert(String sql, Object... values) {
        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            return statement;
        }, key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> list(Long tenantId) {
        tenants.requireActiveMember(tenantId);
        var rows=jdbc.queryForList("select id,name,description,status,created_at,updated_at from product_catalog where tenant_id=? and deleted_at is null order by updated_at desc,id desc",tenantId);
        rows.forEach(p -> p.put("skus", skus(tenantId, ((Number)p.get("id")).longValue()))); return rows;
    }
    @Transactional public Map<String,Object> create(Long tenantId, ProductLibraryRequests.CreateProduct b) {
        var c=tenants.requireActiveMember(tenantId); var now=LocalDateTime.now(ZoneOffset.UTC);
        var id=insert("insert into product_catalog(tenant_id,name,description,status,created_by,created_at,updated_at) values(?,?,?,?,?,?,?)", tenantId,b.name().trim(),b.description(),"ACTIVE",c.userId(),now,now);
        createSku(tenantId,id,new ProductLibraryRequests.CreateSku("MAIN","主款",null));
        return list(tenantId).stream().filter(x -> Objects.equals(((Number)x.get("id")).longValue(),id)).findFirst().orElseThrow();
    }
    @Transactional public Map<String,Object> createSku(Long tenantId, Long productId, ProductLibraryRequests.CreateSku b) {
        tenants.requireActiveMember(tenantId); requireProduct(tenantId,productId); var now=LocalDateTime.now(ZoneOffset.UTC);
        var id=insert("insert into product_catalog_sku(tenant_id,product_id,sku_code,name,description,version,created_at,updated_at) values(?,?,?,?,?,?,?,?)",tenantId,productId,b.skuCode().trim(),b.name().trim(),b.description(),1,now,now);
        return skus(tenantId,productId).stream().filter(x -> Objects.equals(((Number)x.get("id")).longValue(),id)).findFirst().orElseThrow();
    }
    @Transactional public Map<String,Object> saveView(Long tenantId, Long productId, Long skuId, ProductLibraryRequests.SaveView b) {
        var c=tenants.requireActiveMember(tenantId); var type=b.viewType().trim().toUpperCase(Locale.ROOT);
        if(!VIEWS.contains(type)) throw new IllegalArgumentException("视图类型必须是 FRONT、SIDE 或 BACK。");
        requireProduct(tenantId,productId);
        lockVersion(tenantId,productId,skuId);
        var up=uploads.requireCompleted(c.userId(),tenantId,null,b.sessionToken());
        var stored=storage.copyProductView(tenantId,productId,skuId,type,up);
        var now=LocalDateTime.now(ZoneOffset.UTC);
        var version=jdbc.queryForList("select version from product_catalog_view where tenant_id=? and sku_id=? and view_type=? order by version desc limit 1 for update",
            Long.class,tenantId,skuId,type).stream().findFirst().orElse(0L)+1;
        jdbc.update("insert into product_catalog_view(tenant_id,product_id,sku_id,view_type,object_key,mime_type,file_size,etag,version,created_by,created_at) values(?,?,?,?,?,?,?,?,?,?,?)",tenantId,productId,skuId,type,stored.key(),stored.contentType(),stored.size(),stored.eTag(),version,c.userId(),now);
        jdbc.update("update product_catalog_sku set version=version+1,updated_at=? where tenant_id=? and product_id=? and id=?",now,tenantId,productId,skuId);
        return skus(tenantId,productId).stream().filter(x -> Objects.equals(((Number)x.get("id")).longValue(),skuId)).findFirst().orElseThrow();
    }
    private long lockVersion(long tenant, long product, long sku) {
        return jdbc.queryForList("select version from product_catalog_sku where tenant_id=? and product_id=? and id=? and deleted_at is null for update",
            Long.class,tenant,product,sku).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("SKU 不存在。"));
    }
    private List<Map<String,Object>> views(long tenant,long product,long sku,boolean lock) {
        var rows=jdbc.query("""
            select v.id,v.view_type,v.object_key,v.mime_type,v.file_size,v.version
            from product_catalog_view v where v.tenant_id=? and v.product_id=? and v.sku_id=? and v.deleted_at is null
            and not exists (select 1 from product_catalog_view newer where newer.tenant_id=v.tenant_id
              and newer.sku_id=v.sku_id and newer.view_type=v.view_type and newer.deleted_at is null
              and newer.version>v.version)
            """ + (lock ? " for update" : ""), (rs,n) -> {
                Map<String,Object> view=new LinkedHashMap<>();
                view.put("id",rs.getLong(1));
                view.put("viewType",rs.getString(2));
                view.put("objectKey",rs.getString(3));
                view.put("mimeType",rs.getString(4));
                view.put("fileSize",rs.getLong(5));
                view.put("version",rs.getLong(6));
                return view;
            },tenant,product,sku);
        return VIEWS.stream().flatMap(type -> rows.stream().filter(row -> type.equals(row.get("viewType"))).limit(1)).toList();
    }
    @Transactional
    public String snapshot(Long tenant,Long product,Long sku,long expected) {
        tenants.requireActiveMember(tenant);
        requireProduct(tenant,product);
        if(lockVersion(tenant,product,sku)!=expected) throw new IllegalArgumentException("SKU 版本已更新，请重新选择。");
        var rows=views(tenant,product,sku,true);
        if(rows.size()!=3) throw new IllegalArgumentException("当前 SKU 缺少完整三视图。");
        try { return json.writeValueAsString(rows); }
        catch(JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private List<Map<String,Object>> skus(Long t,Long p){
        var rows=jdbc.queryForList("select id,sku_code as skuCode,name,description,version from product_catalog_sku where tenant_id=? and product_id=? and deleted_at is null order by case when sku_code='MAIN' then 0 else 1 end,id",t,p);
        for(var row:rows) {
            var images=views(t,p,((Number)row.get("id")).longValue(),false);
            for(var image:images) image.put("imageUrl",storage.deliveryUrl((String)image.get("objectKey"),Instant.now().plusSeconds(1800)).url());
            row.put("views",images);
        }
        return rows;
    }
    private void requireProduct(Long t,Long p){if(jdbc.queryForObject("select count(*) from product_catalog where tenant_id=? and id=? and deleted_at is null",Integer.class,t,p)==0)throw new IllegalArgumentException("产品不存在。");}
}
