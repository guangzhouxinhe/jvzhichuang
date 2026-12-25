package com.antshorttv.freecreation;

import com.antshorttv.common.*;
import com.antshorttv.security.TenantContext;
import com.antshorttv.storage.*;
import com.fasterxml.jackson.databind.*;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FreeCanvasService {
    public record Fields(@NotBlank @Size(max=150) String name, @Size(max=4000) String description,
        LocalDate startDate, LocalDate endDate, Long coverId, @PositiveOrZero long revision) {}
    public record Save(@PositiveOrZero long revision, @NotNull JsonNode data) {}
    public record Upload(@NotBlank @Size(max=200) String token, @NotBlank @Size(max=255) String name,
        @NotNull @Pattern(regexp="IMAGE|VIDEO|AUDIO") String kind) {}
    private final JdbcTemplate db;
    private final MediaUploadSessionService uploads;
    private final MediaDeliveryGrantService grants;
    private final ObjectMapper json;

    public FreeCanvasService(JdbcTemplate db, MediaUploadSessionService uploads, MediaDeliveryGrantService grants, ObjectMapper json) {
        this.db=db; this.uploads=uploads; this.grants=grants; this.json=json;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR,message);
    }

    private static BusinessException missing() {
        return new BusinessException(ErrorCode.NOT_FOUND,"画布或素材不存在");
    }

    private static BusinessException conflict() {
        return new BusinessException(ErrorCode.SCRIPT_VERSION_CONFLICT,"画布已在其他窗口修改，请刷新或保留副本");
    }

    private long lock(TenantContext c,long id) {
        return db.queryForList("select revision from free_canvas_project where id=? and tenant_id=? and owner_id=? and deleted_at is null for update",
            Long.class,id,c.tenantId(),c.userId()).stream().findFirst().orElseThrow(FreeCanvasService::missing);
    }

    public List<Map<String,Object>> list(TenantContext c,boolean trash) {
        return db.queryForList("""
            select id,name,description,start_date as startDate,end_date as endDate,cover_id as coverId,
            revision,node_count as nodeCount,created_at as createdAt,updated_at as updatedAt,deleted_at as deletedAt
            from free_canvas_project where tenant_id=? and owner_id=? and (deleted_at is not null)=?
            order by updated_at desc,id desc
            """,c.tenantId(),c.userId(),trash);
    }

    @Transactional
    public long create(TenantContext c,String name) {
        if(name==null || name.isBlank() || name.length()>150) throw invalid("请输入有效画布名");
        db.update("insert into free_canvas_project (tenant_id,owner_id,name,document) values(?,?,?,json_object())",
            c.tenantId(),c.userId(),name.trim());
        return db.queryForObject("select last_insert_id()",Long.class);
    }

    @Transactional
    public long edit(TenantContext c,long id,Fields f) {
        if(lock(c,id)!=f.revision()) throw conflict();
        if(f.startDate()!=null && f.endDate()!=null && f.endDate().isBefore(f.startDate())) throw invalid("结束日期不能早于开始日期");
        if(f.coverId()!=null && !"IMAGE".equals(asset(c,f.coverId()).get("kind"))) throw invalid("封面必须是图片");
        db.update("update free_canvas_project set name=?,description=?,start_date=?,end_date=?,cover_id=?,revision=revision+1 where id=?",
            f.name().trim(),f.description(),f.startDate(),f.endDate(),f.coverId(),id);
        return f.revision()+1;
    }

    public void trash(TenantContext c,long id,boolean deleted,long revision) {
        if(db.update("""
            update free_canvas_project set deleted_at=if(?,now(3),null),revision=revision+1
            where id=? and tenant_id=? and owner_id=? and revision=? and (deleted_at is null)=?
            """,deleted,id,c.tenantId(),c.userId(),revision,deleted)!=1) throw conflict();
    }

    @Transactional
    public long copy(TenantContext c,long id,JsonNode draft) {
        lock(c,id);
        db.update("""
            insert into free_canvas_project (tenant_id,owner_id,name,description,start_date,end_date,cover_id,node_count,document)
            select tenant_id,owner_id,concat(left(name,145),' 副本'),description,start_date,end_date,cover_id,node_count,document
            from free_canvas_project where id=?
            """,id);
        long copy=db.queryForObject("select last_insert_id()",Long.class);
        if(draft!=null) save(c,copy,new Save(0,draft));
        else db.update("update free_canvas_project set document=? where id=?",currentDocument(id).toString(),copy);
        return copy;
    }

    private JsonNode parse(String text) {
        try { return json.readTree(text); }
        catch(java.io.IOException e) { throw new IllegalStateException("画布数据不可读",e); }
    }

    private List<Map<String,Object>> recentRuns(long id) {
        return db.queryForList("""
            select node_id as nodeId,creation_id as creationId from
            (select node_id,creation_id,row_number() over(partition by node_id order by creation_id desc) rn
             from free_canvas_generation g join free_canvas_project p on p.id=g.canvas_id
             where g.canvas_id=? and g.creation_id>p.restored_through) recent where rn<=20 order by creation_id desc
            """,id);
    }

    // The browser may have closed after submission but before its next autosave.
    private JsonNode currentDocument(long id) {
        var document=parse(db.queryForObject("select document from free_canvas_project where id=?",String.class,id));
        mergeRuns(document,recentRuns(id));
        return document;
    }

    private void mergeRuns(JsonNode document,List<Map<String,Object>> runs) {
        var byNode=new HashMap<String,LinkedHashSet<Long>>();
        for(var run:runs) byNode.computeIfAbsent((String)run.get("nodeId"),k->new LinkedHashSet<>())
            .add(((Number)run.get("creationId")).longValue());
        for(var node:document.path("drafts")) {
            var ids=byNode.get(node.path("id").asText());
            if(ids==null || !(node.path("data") instanceof com.fasterxml.jackson.databind.node.ObjectNode data)) continue;
            for(var existing:data.path("runs")) ids.add(existing.asLong());
            data.set("runs",json.valueToTree(ids.stream().limit(20).toList()));
        }
    }

    @Transactional
    public Map<String,Object> open(TenantContext c,long id) {
        long revision=lock(c,id);
        var row=db.queryForMap("select name,document from free_canvas_project where id=?",id);
        return Map.of("name",row.get("name"),"revision",revision,"data",parse(row.get("document").toString()),"runs",recentRuns(id));
    }

    @Transactional
    public long save(TenantContext c,long id,Save save) {
        if(lock(c,id)!=save.revision()) throw conflict();
        JsonNode data=save.data();
        if(!data.isObject() || data.toString().length()>4_000_000) throw invalid("画布格式错误或过大");
        int count=0;
        for(String key:List.of("notes","drafts","assets","edges")) {
            if(data.has(key) && !data.get(key).isArray()) throw invalid("画布节点格式错误");
            if(!key.equals("edges")) count+=data.path(key).size();
        }
        Map<Long,String> ids=new HashMap<>();
        for(var node:data.path("assets")) {
            var ref=node.path("data").path("reference");
            if(!"FREE_CANVAS".equals(ref.path("resourceType").asText()) || !ref.path("id").canConvertToLong()
                || node.path("data").hasNonNull("url")) throw invalid("请等待素材上传完成");
            if(!ref.get("id").isIntegralNumber() || !Set.of("IMAGE","VIDEO","AUDIO").contains(ref.path("kind").asText()))
                throw invalid("素材格式错误");
            String previous=ids.put(ref.get("id").asLong(),ref.path("kind").asText());
            if(previous!=null && !previous.equals(ref.path("kind").asText())) throw invalid("素材类型不一致");
        }
        if(!ids.isEmpty()) {
            if(ids.size()>5000) throw invalid("画布素材过多");
            var args=new ArrayList<Object>(List.of(c.tenantId(),c.userId()));
            args.addAll(ids.keySet());
            var rows=db.queryForList("""
                select a.id,a.kind from free_canvas_asset a join free_canvas_project p on p.id=a.canvas_id
                where p.tenant_id=? and p.owner_id=? and a.id in (
                """+String.join(",",Collections.nCopies(ids.size(),"?"))+")",args.toArray());
            if(rows.size()!=ids.size() || rows.stream().anyMatch(a->!a.get("kind").equals(ids.get(a.get("id"))))) throw missing();
        }
        if(data.path("drafts").size()>0) mergeRuns(data,recentRuns(id));
        db.update("update free_canvas_project set document=?,node_count=?,revision=revision+1 where id=?",data.toString(),count,id);
        db.update("""
            insert into free_canvas_version(canvas_id,document)
            select id,document from free_canvas_project where id=? and not exists
            (select 1 from free_canvas_version where canvas_id=? and name is null and created_at>now()-interval 5 minute)
            """,id,id);
        db.update("""
            delete from free_canvas_version where canvas_id=? and name is null and id <
            (select cutoff.id from (select id from free_canvas_version where canvas_id=? and name is null order by id desc limit 1 offset 29) cutoff)
            """,id,id);
        return save.revision()+1;
    }

    @Transactional
    public List<Map<String,Object>> versions(TenantContext c,long id) {
        lock(c,id);
        return db.queryForList("select id,name,created_at as createdAt from free_canvas_version where canvas_id=? order by id desc",id);
    }

    @Transactional
    public void snapshot(TenantContext c,long id,String name) {
        lock(c,id);
        if(name==null || name.isBlank() || name.length()>150) throw invalid("请输入版本名");
        db.update("insert into free_canvas_version(canvas_id,name,document) values(?,?,?)",id,name,currentDocument(id).toString());
    }

    @Transactional
    public long restore(TenantContext c,long id,long version,long revision) {
        if(lock(c,id)!=revision) throw conflict();
        var text=db.queryForList("select document from free_canvas_version where id=? and canvas_id=?",String.class,version,id)
            .stream().findFirst().orElseThrow(FreeCanvasService::missing);
        snapshot(c,id,"恢复前备份");
        db.update("""
            update free_canvas_project set restored_through=
            (select coalesce(max(creation_id),0) from free_canvas_generation where canvas_id=?) where id=?
            """,id,id);
        return save(c,id,new Save(revision,parse(text)));
    }

    @Transactional
    public long bind(TenantContext c,long id,Upload input) {
        lock(c,id);
        var file=uploads.requireCompleted(c.userId(),c.tenantId(),null,input.token());
        String mime=file.contentType().toLowerCase(Locale.ROOT);
        if(!mime.startsWith(input.kind().toLowerCase(Locale.ROOT)+"/") ||
            !Set.of("image/jpeg","image/png","image/webp","image/gif","video/mp4","video/webm","video/quicktime",
                "audio/mpeg","audio/mp3","audio/wav","audio/x-wav","audio/mp4","audio/x-m4a").contains(mime)
            ||file.size()<=0 || file.size()>("VIDEO".equals(input.kind())?500L:50L)*1024*1024) throw invalid("素材格式或大小不符合要求");
        db.update("""
            insert into free_canvas_asset(canvas_id,upload_token,kind,name,object_key,content_type,verified_size,etag)
            values(?,?,?,?,?,?,?,?)
            on duplicate key update id=last_insert_id(id)
            """,id,input.token(),input.kind(),input.name(),file.objectKey(),file.contentType(),file.size(),file.eTag());
        return db.queryForObject("select last_insert_id()",Long.class);
    }

    @Transactional
    public long importOutput(TenantContext c,long id,long output) {
        lock(c,id);
        var source=db.queryForList("""
            select m.kind,m.file_name,m.object_key from free_creation_media m
            join free_creation f on f.id=m.creation_id and f.tenant_id=m.tenant_id
            join ai_execution_task t on t.id=f.execution_id and t.tenant_id=f.tenant_id
            where m.id=? and m.role='OUTPUT' and t.status='SUCCEEDED' and f.creator_id=? and f.tenant_id=?
            """,output,c.userId(),c.tenantId()).stream().findFirst().orElseThrow(FreeCanvasService::missing);
        db.update("""
            insert into free_canvas_asset(canvas_id,output_media_id,kind,name,object_key) values(?,?,?,?,?)
            on duplicate key update id=last_insert_id(id)
            """,id,output,source.get("kind"),source.get("file_name"),source.get("object_key"));
        return db.queryForObject("select last_insert_id()",Long.class);
    }

    public void favorite(TenantContext c,long id,boolean value) {
        asset(c,id);
        db.update("update free_canvas_asset set favorite=? where id=?",value,id);
    }

    public List<Map<String,Object>> assets(TenantContext c) {
        return db.queryForList("""
            select a.id,a.canvas_id as canvasId,a.name,a.kind,a.favorite,a.output_media_id as outputId from free_canvas_asset a
            join free_canvas_project p on p.id=a.canvas_id where p.tenant_id=? and p.owner_id=? order by a.id desc
            """,c.tenantId(),c.userId());
    }

    private Map<String,Object> asset(TenantContext c,long id) {
        return db.queryForList("""
            select a.kind,a.object_key from free_canvas_asset a join free_canvas_project p on p.id=a.canvas_id
            where a.id=? and p.tenant_id=? and p.owner_id=?
            """,id,c.tenantId(),c.userId()).stream().findFirst().orElseThrow(FreeCanvasService::missing);
    }

    public String preview(TenantContext c,long id) {
        var a=asset(c,id);
        return grants.issue(new DeliveryGrantRequest(c.tenantId(),null,c.userId(),"FREE_CANVAS",id,
            "v1","ORIGINAL",(String)a.get("object_key"),"VIDEO".equals(a.get("kind")))).url();
    }
}
