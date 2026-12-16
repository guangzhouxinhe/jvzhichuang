package com.antshorttv.avatar;

import com.antshorttv.storage.ObjectStorageKeyFactory;
import com.antshorttv.storage.ObjectStorageProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ArkImageSourceIdentity {
    public static class SourceChanged extends IllegalStateException {
        public SourceChanged() {super("冻结的图片来源或存储配置已变化，停止提交。");}
    }
    public record Source(String identity,String storageProfile,String objectKey,
                         String version,String rendition,String purpose,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         String ownerDomain) {}
    private final JdbcTemplate jdbc;
    private final ObjectStorageKeyFactory keys;
    private final ObjectStorageProperties properties;
    private final ObjectMapper json;

    public ArkImageSourceIdentity(JdbcTemplate jdbc,ObjectStorageKeyFactory keys,
                                 ObjectStorageProperties properties,ObjectMapper json) {
        this.jdbc=jdbc;this.keys=keys;this.properties=properties;this.json=json;
    }

    public Optional<Source> resolve(long tenant,Long project,String ownerDomain,String objectKey,String purpose) {
        if(tenant<=0 || project!=null && project<=0 || purpose==null || purpose.isBlank())
            throw new IllegalArgumentException("图片来源身份不完整。");
        Long creation=null;
        if(project!=null) {
            if(!("PROJECT:"+project).equals(ownerDomain))throw new IllegalArgumentException("图片来源项目不一致。");
        } else {
            if(ownerDomain==null || !ownerDomain.startsWith("FREE_CREATION:"))throw new IllegalArgumentException("自由创作来源归属不完整。");
            try {creation=Long.valueOf(ownerDomain.substring("FREE_CREATION:".length()));}
            catch(NumberFormatException e) {throw new IllegalArgumentException("自由创作来源归属无效。");}
            if(creation<=0)throw new IllegalArgumentException("自由创作来源归属无效。");
        }
        if(objectKey==null || objectKey.isBlank())return Optional.empty();
        String key=keys.objectKey(objectKey);
        var matches=jdbc.queryForList("select * from media_object where object_key=?",key);
        if(matches.isEmpty())return Optional.empty();
        if(matches.size()!=1)throw new IllegalArgumentException("图片来源归属无法唯一确认。");
        var row=matches.get(0);
        if(!Objects.equals(row.get("tenant_id"),tenant) || !Objects.equals(row.get("project_id"),project)
            || creation!=null && (!"FREE_CREATION_OUTPUT".equals(text(row,"asset_type")) || !Objects.equals(row.get("asset_id"),creation)))
            throw new IllegalArgumentException("图片来源与当前归属不一致。");
        String profile=text(row,"storage_profile"),version=text(row,"version_id");
        if(profile.isBlank())return Optional.empty();
        if(!profile.equals(properties.profileIdentity()))throw new IllegalStateException("图片来源存储配置已变化，禁止解释旧对象键。");
        if(!"READY".equals(text(row,"status")) || !"ORIGINAL".equals(text(row,"rendition_type"))
            || !text(row,"mime_type").startsWith("image/") || !(row.get("file_size") instanceof Number size) || size.longValue()<=0
            || version.isBlank() || text(row,"etag").isBlank() && text(row,"checksum").isBlank())return Optional.empty();
        var evidence=json.createObjectNode().put("tenant",tenant).put("owner",ownerDomain)
            .put("profile",profile).put("key",key).put("version",version)
            .put("rendition","ORIGINAL").put("purpose",purpose).put("assetType",text(row,"asset_type"))
            .put("assetId",text(row,"asset_id")).put("size",size.longValue()).put("mime",text(row,"mime_type"))
            .put("etag",text(row,"etag")).put("checksum",text(row,"checksum"));
        try {
            String identity="image-source:"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(evidence)));
            return Optional.of(new Source(identity,profile,key,version,"ORIGINAL",purpose,project==null?ownerDomain:null));
        } catch(java.security.NoSuchAlgorithmException | com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Cannot identify registered image source",e);
        }
    }

    public void requireCurrent(long tenant,Long project,String ownerDomain,String key,String descriptor) {
        try {
            var current=resolve(tenant,project,ownerDomain,key,"IMAGE_REFERENCE");
            if(current.isPresent() && json.readTree(descriptor).equals(json.valueToTree(current.get())))return;
        } catch(java.io.IOException | IllegalArgumentException | IllegalStateException changed) {
            throw new SourceChanged();
        }
        throw new SourceChanged();
    }

    public void requireDescriptor(long tenant,Long project,String key,String descriptor) {
        if(project!=null) {requireCurrent(tenant,project,"PROJECT:"+project,key,descriptor);return;}
        try {
            String owner=json.readTree(descriptor).path("ownerDomain").asText("");
            if(!owner.startsWith("FREE_CREATION:"))throw new SourceChanged();
            long creation=Long.parseLong(owner.substring("FREE_CREATION:".length()));
            if(jdbc.queryForObject("select count(*) from free_creation_media m join free_creation f on f.id=m.creation_id and f.tenant_id=m.tenant_id join ai_execution_task e on e.id=f.execution_id and e.tenant_id=f.tenant_id where m.tenant_id=? and m.creation_id=? and m.role='OUTPUT' and m.kind='IMAGE' and m.object_key=? and f.media_type='IMAGE' and e.business_type='FREE_CREATION' and e.business_id=f.id and e.status='SUCCEEDED'",
                Long.class,tenant,creation,key)!=1L)throw new SourceChanged();
            requireCurrent(tenant,null,owner,key,descriptor);
        } catch(java.io.IOException | IllegalArgumentException invalid) {throw new SourceChanged();}
    }

    public void requireFreeCreationInput(long tenant,long creation,com.fasterxml.jackson.databind.JsonNode item) {
        String path=item.path("objectStoragePath").asText("");
        var ref=item.path("reference");
        if(!item.hasNonNull("sourceDescriptor")) {
            int index=ref.path("mediaIndex").asInt(0);
            Long trusted=jdbc.queryForObject("select count(*) from free_creation_media where tenant_id=? and creation_id=? and role='REFERENCE' and (source_creation_id is not null or source_descriptor_json is not null) and (?<=0 or position=?)",
                Long.class,tenant,creation,index,index-1);
            if(trusted!=null && trusted>0)throw new SourceChanged();
            return;
        }
        if(!"FREE_CREATION".equals(ref.path("sourceType").asText()) || !"IMAGE".equals(ref.path("mediaType").asText())
            || ref.path("mediaIndex").asInt(0)<=0)throw new SourceChanged();
        var matches=jdbc.queryForList("select m.source_creation_id,m.source_descriptor_json from free_creation_media m join free_creation f on f.id=m.creation_id and f.tenant_id=m.tenant_id where m.tenant_id=? and m.creation_id=? and m.role='REFERENCE' and m.kind='IMAGE' and m.position=? and m.object_key=?",
            tenant,creation,ref.path("mediaIndex").asInt()-1,path);
        if(matches.size()!=1 || !(matches.get(0).get("source_creation_id") instanceof Number owner)
            || !Objects.equals("FREE_CREATION:"+owner.longValue(),item.path("sourceDescriptor").path("ownerDomain").asText()))throw new SourceChanged();
        try {
            if(!item.path("sourceDescriptor").equals(json.readTree(text(matches.get(0),"source_descriptor_json"))))throw new SourceChanged();
        } catch(java.io.IOException invalid) {throw new SourceChanged();}
        requireDescriptor(tenant,null,path,item.path("sourceDescriptor").toString());
    }

    private static String text(Map<String,Object> row,String key) {
        return row.get(key)==null?"":row.get(key).toString();
    }
}
