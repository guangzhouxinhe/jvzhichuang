package com.antshorttv.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.antshorttv.ai.AsyncImageSource;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class AsyncImageCopyEvidenceStore {
    public record CopyOwner(long executionId,int outputIndex,MediaObjectIdentity media) {}
    public record CopyIntent(CopyOwner owner,String taskId,String sourceBucket,String sourceRegion,String sourceKey,
                             String targetBucket,String targetRegion,String targetKey,String storageClass) {}
    public record SourceEvidence(String etag,String crc64,long size,String mime) {}
    public record CopyEvidence(CopyIntent intent,SourceEvidence source,String status) {}

    private record Receipt(String taskId,String bucket,String region,String key,String target) {}
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ObjectStorageKeyFactory keys;
    private final TransactionTemplate tx;

    public AsyncImageCopyEvidenceStore(JdbcTemplate jdbc,PlatformTransactionManager manager,ObjectMapper json,ObjectStorageKeyFactory keys) {
        this.jdbc=jdbc;this.json=json;this.keys=keys;
        tx=new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public CopyEvidence find(CopyOwner owner) {
        return tx.execute(status -> {
            var receipt=receipt(owner);
            var evidence=existing(owner,false);
            if(evidence!=null)validate(evidence.intent(),evidence.source(),receipt);
            return evidence;
        });
    }

    public CopyEvidence prepare(CopyIntent intent,SourceEvidence source) {
        return tx.execute(status -> {
            validate(intent,source,receipt(intent.owner()));
            var existing=existing(intent.owner(),false);
            if(existing!=null)return same(existing,intent,source);
            var owner=intent.owner();var media=owner.media();
            try {
                jdbc.update("""
                    insert into async_image_copy_evidence
                    (execution_id,output_index,tenant_id,project_id,asset_type,asset_id,version_id,
                     source_task_id,source_bucket,source_region,source_key,target_bucket,target_region,
                     target_key,target_identity,storage_class,source_etag,source_crc64,source_size,source_mime,status)
                    values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'PREPARED')
                    """,owner.executionId(),owner.outputIndex(),media.tenantId(),media.projectId(),media.assetType(),media.assetId(),media.versionId(),
                    intent.taskId(),intent.sourceBucket(),intent.sourceRegion(),intent.sourceKey(),intent.targetBucket(),intent.targetRegion(),
                    intent.targetKey(),targetIdentity(intent),intent.storageClass(),source.etag(),source.crc64(),source.size(),source.mime());
            } catch(DuplicateKeyException conflict) {
                // A locking read sees the committed winner under MySQL repeatable-read too.
                var winner=existing(owner,true);
                if(winner==null)throw invalid();
                return same(winner,intent,source);
            }
            return new CopyEvidence(intent,source,"PREPARED");
        });
    }

    public void verified(CopyEvidence expected) {
        tx.executeWithoutResult(status -> {
            var owner=expected.intent().owner();
            validate(expected.intent(),expected.source(),receipt(owner));
            var existing=existing(owner,true);
            if(existing==null)throw invalid();
            same(existing,expected.intent(),expected.source());
            jdbc.update("update async_image_copy_evidence set status='VERIFIED',updated_at=current_timestamp where execution_id=? and output_index=? and status in ('PREPARED','SENDING')",
                owner.executionId(),owner.outputIndex());
        });
    }

    public boolean declareDispatch(CopyEvidence expected) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            var owner=expected.intent().owner();
            validate(expected.intent(),expected.source(),receipt(owner));
            var existing=existing(owner,true);
            if(existing==null)throw invalid();
            same(existing,expected.intent(),expected.source());
            return jdbc.update("update async_image_copy_evidence set status='SENDING',updated_at=current_timestamp where execution_id=? and output_index=? and status='PREPARED'",
                owner.executionId(),owner.outputIndex())==1;
        }));
    }

    private CopyEvidence same(CopyEvidence existing,CopyIntent intent,SourceEvidence source) {
        if(!existing.intent().equals(intent)||!existing.source().equals(source))throw invalid();
        return existing;
    }

    private CopyEvidence existing(CopyOwner owner,boolean lock) {
        var rows=jdbc.queryForList("select * from async_image_copy_evidence where execution_id=? and output_index=?"+(lock?" for update":""),owner.executionId(),owner.outputIndex());
        if(rows.isEmpty())return null;
        var row=rows.get(0);
        var media=new MediaObjectIdentity(number(row,"tenant_id"),number(row,"project_id"),text(row,"asset_type"),number(row,"asset_id"),text(row,"version_id"));
        if(!media.equals(owner.media()))throw invalid();
        var intent=new CopyIntent(owner,text(row,"source_task_id"),text(row,"source_bucket"),text(row,"source_region"),text(row,"source_key"),
            text(row,"target_bucket"),text(row,"target_region"),text(row,"target_key"),text(row,"storage_class"));
        var source=new SourceEvidence(text(row,"source_etag"),text(row,"source_crc64"),number(row,"source_size"),text(row,"source_mime"));
        String state=text(row,"status");
        if(!List.of("PREPARED","SENDING","VERIFIED").contains(state)||!targetIdentity(intent).equals(text(row,"target_identity")))throw invalid();
        return new CopyEvidence(intent,source,state);
    }

    private Receipt receipt(CopyOwner owner) {
        if(owner==null||owner.executionId()<=0||owner.outputIndex()<0||owner.outputIndex()>3||owner.media()==null)throw invalid();
        var media=owner.media();
        var execution=one("select * from ai_execution_task where id=?",owner.executionId());
        if(!Objects.equals(number(execution,"tenant_id"),media.tenantId())||!Objects.equals(number(execution,"project_id"),media.projectId()))throw invalid();
        var upstream=one("select * from ai_async_image_task where execution_id=?",owner.executionId());
        if(!"COMPLETED".equals(text(upstream,"status")))throw invalid();
        String key;
        try {
            var urls=json.readTree(text(upstream,"result_json"));
            if(!urls.isArray()||owner.outputIndex()>=urls.size()||!urls.get(owner.outputIndex()).isTextual())throw invalid();
            key=new AsyncImageSource(text(upstream,"source_bucket"),text(upstream,"source_region"),text(upstream,"source_prefix"))
                .key(urls.get(owner.outputIndex()).asText(),text(upstream,"task_id"),owner.outputIndex());
        } catch(java.io.IOException|IllegalArgumentException ex) {throw invalid();}
        String extension=key.substring(key.lastIndexOf('.')+1);
        String target;
        if("AI_IMAGE_RESULT".equals(media.assetType())) {
            var result=one("select * from ai_image_result where id=?",media.assetId());
            var task=one("select * from ai_image_task where id=?",number(result,"task_id"));
            if(!"AI_IMAGE_TASK".equals(text(execution,"business_type"))||!Objects.equals(number(execution,"business_id"),number(task,"id"))
                ||!media.versionId().equals("result-"+media.assetId())||media.projectId()==null)throw invalid();
            for(var row:List.of(task,result)) {
                if(!Objects.equals(number(row,"execution_id"),owner.executionId())||!Objects.equals(number(row,"tenant_id"),media.tenantId())
                    ||!Objects.equals(number(row,"project_id"),media.projectId()))throw invalid();
            }
            var results=jdbc.queryForList("select id from ai_image_result where task_id=? and status<>'DELETED' order by id",Long.class,number(task,"id"));
            if(owner.outputIndex()>=results.size()||!media.assetId().equals(results.get(owner.outputIndex())))throw invalid();
            target=keys.projectOriginal(media.tenantId(),media.projectId(),"images",media.assetId(),
                "task-"+number(task,"id")+"-"+(owner.outputIndex()+1),date(task),extension);
        } else if("FREE_CREATION_OUTPUT".equals(media.assetType())) {
            var creation=one("select * from free_creation where id=?",media.assetId());
            if(media.projectId()!=null||!"FREE_CREATION".equals(text(execution,"business_type"))
                ||!Objects.equals(number(execution,"business_id"),media.assetId())||!Objects.equals(number(creation,"tenant_id"),media.tenantId())
                ||!Objects.equals(number(creation,"execution_id"),owner.executionId())||!"IMAGE".equals(text(creation,"media_type"))
                ||!media.versionId().equals("output-"+owner.outputIndex()))throw invalid();
            target=keys.tenantOriginal(media.tenantId(),"free-creations",media.assetId(),media.versionId(),date(creation),extension);
        } else throw invalid();
        return new Receipt(text(upstream,"task_id"),text(upstream,"source_bucket"),text(upstream,"source_region"),key,target);
    }

    private void validate(CopyIntent intent,SourceEvidence source,Receipt receipt) {
        if(!Objects.equals(intent.taskId(),receipt.taskId())||!Objects.equals(intent.sourceBucket(),receipt.bucket())
            ||!Objects.equals(intent.sourceRegion(),receipt.region())||!Objects.equals(intent.sourceKey(),receipt.key())
            ||!Objects.equals(intent.targetKey(),receipt.target())||!Objects.equals(intent.targetRegion(),receipt.region())
            ||intent.targetBucket()==null||!intent.targetBucket().matches("[a-z0-9][a-z0-9-]*-[0-9]+")
            ||source==null||source.etag()==null||source.etag().isBlank()||source.size()<=0||source.size()>64L*1024*1024)throw invalid();
        String extension=receipt.key().substring(receipt.key().lastIndexOf('.')+1);
        String mime="image/"+("jpg".equals(extension)?"jpeg":extension);
        if(!mime.equalsIgnoreCase(source.mime()))throw invalid();
        try {com.qcloud.cos.model.StorageClass.fromValue(intent.storageClass());}
        catch(IllegalArgumentException ex) {throw invalid();}
    }

    private String targetIdentity(CopyIntent intent) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(
                json.writeValueAsBytes(List.of(intent.targetBucket(),intent.targetRegion(),intent.targetKey()))));
        } catch(java.security.NoSuchAlgorithmException|java.io.IOException ex) {throw new IllegalStateException("Cannot identify copy target",ex);}
    }

    private Map<String,Object> one(String sql,Object id) {
        var rows=jdbc.queryForList(sql,id);
        if(rows.size()!=1)throw invalid();
        return rows.get(0);
    }
    private java.time.LocalDate date(Map<String,Object> row) {
        Object value=row.get("created_at");
        if(value instanceof java.time.LocalDateTime local)return local.toLocalDate();
        if(value instanceof java.sql.Timestamp timestamp)return timestamp.toLocalDateTime().toLocalDate();
        throw invalid();
    }
    private static Long number(Map<String,Object> row,String key) {return row.get(key) instanceof Number number?number.longValue():null;}
    private static String text(Map<String,Object> row,String key) {return row.get(key)==null?null:row.get(key).toString();}
    private static IllegalStateException invalid() {return new IllegalStateException("Copy evidence does not match the persisted output or immutable source/target.");}
}
