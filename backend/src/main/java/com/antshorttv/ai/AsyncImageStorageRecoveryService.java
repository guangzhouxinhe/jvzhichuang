package com.antshorttv.ai;

import com.antshorttv.execution.*;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.storage.ObjectStorageKeyFactory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AsyncImageStorageRecoveryService {
    private final JdbcTemplate jdbc;
    private final AiExecutionService executions;
    private final AiExecutionAccessService access;
    private final AsyncImageTaskStore receipts;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;

    public AsyncImageStorageRecoveryService(JdbcTemplate jdbc,AiExecutionService executions,AiExecutionAccessService access,
        AsyncImageTaskStore receipts,ObjectMapper json,PlatformTransactionManager transactions) {
        this.jdbc=jdbc;this.executions=executions;this.access=access;this.receipts=receipts;this.json=json;
        this.transactions=new TransactionTemplate(transactions);
    }

    public AiExecutionTaskEntity resume(Long tenantId,Long executionId) {
        var authorized=access.requireControl(tenantId,executionId);
        return transactions.execute(transaction->{
            var task=executions.requireTaskForUpdate(executionId);
            if(!Objects.equals(task.tenantId,tenantId)||!Objects.equals(task.userId,authorized.userId)
                ||!Objects.equals(task.projectId,authorized.projectId)||!Objects.equals(task.businessId,authorized.businessId)
                ||!Objects.equals(task.businessType,authorized.businessType))throw invalid();
            if(task.storageRecoveryJson!=null) {
                if("SUCCEEDED".equals(task.status)) {
                    requireBoundReceipt(task);
                    return task;
                }
                requireCompleted(task);
                if(Set.of("PENDING","RUNNING").contains(task.status))return task;
            }
            if(!Set.of("FAILED","TIMED_OUT").contains(task.status)||task.claimToken!=null)throw invalid();
            var state=completed(task.id);
            JsonNode binding=binding(task,state);
            if(task.storageRecoveryJson==null) {
                var journal=json.createObjectNode();journal.set("receipt",binding);
                journal.set("outputIds",json.valueToTree(outputIds(task,state)));
                task.storageRecoveryJson=journal.toString();
            }
            int changed=jdbc.update("""
                update ai_execution_task set storage_recovery_json=?,status='PENDING',phase='STORE',
                    next_run_at=current_timestamp,error_code=null,error_message=null,completed_at=null,
                    updated_at=current_timestamp where id=? and status in ('FAILED','TIMED_OUT') and claim_token is null
                """,task.storageRecoveryJson,task.id);
            if(changed!=1)throw invalid();
            return executions.requireTask(task.id);
        });
    }

    public boolean canResume(AiExecutionTaskEntity task) {
        if(task==null||!Set.of("FAILED","TIMED_OUT").contains(task.status)||task.claimToken!=null)return false;
        try {
            if(task.storageRecoveryJson!=null)requireCompleted(task);
            else {
                var state=completed(task.id);
                binding(task,state);
                outputIds(task,state);
            }
            return true;
        } catch(BusinessException|IllegalArgumentException invalid) {return false;}
    }

    public AsyncImageTaskStore.State requireCompleted(AiExecutionTaskEntity task) {
        var state=requireBoundReceipt(task);
        JsonNode journal=read(task.storageRecoveryJson);
        var current=outputIds(task,state);
        JsonNode original=journal.path("outputIds");
        if(!original.isObject()||original.size()>current.size())throw invalid();
        original.fields().forEachRemaining(entry->{
            if(!entry.getValue().isIntegralNumber()||!Objects.equals(entry.getValue().asLong(),current.get(entry.getKey())))throw invalid();
        });
        return state;
    }

    private AsyncImageTaskStore.State requireBoundReceipt(AiExecutionTaskEntity task) {
        var state=completed(task.id);
        if(!read(task.storageRecoveryJson).path("receipt").equals(binding(task,state)))throw invalid();
        return state;
    }

    private AsyncImageTaskStore.State completed(Long id) {
        var state=receipts.find(id);
        if(state==null||!"COMPLETED".equals(state.status())||state.attemptId()==null||state.callLogId()==null)throw invalid();
        JsonNode urls=read(state.resultJson());
        if(!urls.isArray()||urls.isEmpty()||urls.size()>4)throw invalid();
        try {
            for(int i=0;i<urls.size();i++) {
                if(!urls.get(i).isTextual())throw invalid();
                state.snapshot().source().key(urls.get(i).asText(),state.taskId(),i);
            }
        } catch(IllegalArgumentException ex) {throw invalid();}
        return state;
    }

    private JsonNode binding(AiExecutionTaskEntity task,AsyncImageTaskStore.State state) {
        boolean project="AI_IMAGE_TASK".equals(task.businessType);
        if(!project&&!"FREE_CREATION".equals(task.businessType))throw invalid();
        var owner=one(project?"select * from ai_image_task where id=?":"select * from free_creation where id=?",task.businessId);
        if(!Objects.equals(number(owner,"tenant_id"),task.tenantId)||!Objects.equals(number(owner,"execution_id"),task.id)
            ||!Objects.equals(number(owner,project?"created_by":"creator_id"),task.userId)
            ||(project?task.projectId==null||!Objects.equals(number(owner,"project_id"),task.projectId):task.projectId!=null)
            ||!(owner.get("created_at") instanceof java.sql.Timestamp))throw invalid();
        if(!project) {
            if(!"IMAGE".equals(owner.get("media_type"))||!Objects.equals(number(owner,"billing_attempt_id"),state.attemptId())
                ||!Objects.equals(number(owner,"billing_call_log_id"),state.callLogId())
                ||!read(text(owner,"provider_result_json")).path("images").equals(read(state.resultJson())))throw invalid();
        } else if(owner.get("deleted_at")!=null||"DELETED".equals(owner.get("status"))||"CANCELED".equals(owner.get("status")))throw invalid();
        var result=json.createObjectNode();
        result.set("owner",json.valueToTree(Arrays.asList(task.id,task.tenantId,task.projectId,task.userId,task.businessType,
            task.businessId,task.executionVersion,owner.get("created_at").toString())));
        var snapshot=state.snapshot();
        result.set("provider",json.valueToTree(Arrays.asList(state.attemptId(),state.callLogId(),state.taskId(),snapshot.modelId(),
            snapshot.providerId(),snapshot.providerCode(),snapshot.modelCode(),snapshot.bucket(),snapshot.region(),snapshot.prefix())));
        result.set("outputs",read(state.resultJson()));
        return read(result.toString());
    }

    private Map<String,Long> outputIds(AiExecutionTaskEntity task,AsyncImageTaskStore.State state) {
        int count=read(state.resultJson()).size();
        Map<String,Long> ids=new LinkedHashMap<>();
        if("AI_IMAGE_TASK".equals(task.businessType)) {
            var rows=jdbc.queryForList("select * from ai_image_result where task_id=? order by id",task.businessId);
            if(rows.size()>count)throw invalid();
            for(var row:rows) {
                if(!Objects.equals(number(row,"tenant_id"),task.tenantId)||!Objects.equals(number(row,"project_id"),task.projectId)
                    ||!Objects.equals(number(row,"execution_id"),task.id)||Boolean.TRUE.equals(row.get("is_selected"))
                    ||!Set.of("PROCESSING","ACTIVE","FAILED").contains(text(row,"status")))throw invalid();
                ids.put(String.valueOf(ids.size()),number(row,"id"));
                requireNotRetired(task.tenantId,"AI_IMAGE_RESULT",number(row,"id"));
            }
        } else {
            var owner=one("select * from free_creation where id=?",task.businessId);
            var date=((java.sql.Timestamp)owner.get("created_at")).toLocalDateTime().toLocalDate();
            var positions=new HashSet<Long>();
            for(var row:jdbc.queryForList("select * from free_creation_media where creation_id=? and role='OUTPUT'",task.businessId)) {
                Long position=number(row,"position");
                if(!Objects.equals(number(row,"tenant_id"),task.tenantId)||!"IMAGE".equals(row.get("kind"))
                    ||position==null||position<0||position>=count||!positions.add(position))throw invalid();
                String source=state.snapshot().source().key(read(state.resultJson()).get(position.intValue()).asText(),state.taskId(),position.intValue());
                String expected=new ObjectStorageKeyFactory().tenantOriginal(task.tenantId,"free-creations",task.businessId,
                    "output-"+position,date,source.substring(source.lastIndexOf('.')+1));
                if(!expected.equals(row.get("object_key")))throw invalid();
                ids.put(position.toString(),number(row,"id"));
            }
            requireNotRetired(task.tenantId,"FREE_CREATION_OUTPUT",task.businessId);
        }
        return ids;
    }

    private void requireNotRetired(Long tenant,String type,Long id) {
        if(jdbc.queryForObject("select count(*) from media_object where tenant_id=? and asset_type=? and asset_id=? and status='RETIRED'",
            Long.class,tenant,type,id)>0)throw invalid();
    }
    private Map<String,Object> one(String query,Long id) {
        var rows=jdbc.queryForList(query,id);if(rows.size()!=1)throw invalid();return rows.get(0);
    }
    private JsonNode read(String value) {
        if(value==null)throw invalid();
        try {var result=json.readTree(value);if(result==null)throw invalid();return result;}
        catch(java.io.IOException ex) {throw invalid();}
    }
    private static Long number(Map<String,Object> row,String key) {return row.get(key) instanceof Number n?n.longValue():null;}
    private static String text(Map<String,Object> row,String key) {return row.get(key)==null?null:row.get(key).toString();}
    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR,"Original image receipt or output is not eligible for storage-only recovery.");
    }
}
