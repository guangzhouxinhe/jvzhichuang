package com.antshorttv.ai;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.execution.*;
import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.operationlog.OperationResult;
import com.antshorttv.video.SeedanceArkVideoProviderAdapter;
import com.antshorttv.video.VideoSnapshots;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class VideoQueryRecoveryService {
    public static final String PHASE="VIDEO_QUERY_RECOVERY";
    private final JdbcTemplate jdbc;
    private final AiExecutionService executions;
    private final AiExecutionAccessService access;
    private final AiModelRouter router;
    private final OperationLogService operations;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;

    public VideoQueryRecoveryService(JdbcTemplate jdbc,AiExecutionService executions,AiExecutionAccessService access,
        AiModelRouter router,OperationLogService operations,ObjectMapper json,PlatformTransactionManager transactions) {
        this.jdbc=jdbc;this.executions=executions;this.access=access;this.router=router;
        this.operations=operations;this.json=json;this.transactions=new TransactionTemplate(transactions);
    }

    public AiExecutionTaskEntity resume(Long tenant,Long executionId,HttpServletRequest request) {
        var authorized=access.requireControl(tenant,executionId);
        return transactions.execute(status->{
            // Storyboard submission/cancellation lock the domain first; free creation locks execution first.
            boolean project=project(authorized);
            if(project)owner(authorized,true);
            var task=executions.requireTaskForUpdate(executionId);
            if(!identity(task).equals(identity(authorized)))throw invalid();
            var owner=owner(task,!project);
            JsonNode binding=binding(task,owner);
            if(task.videoQueryRecoveryJson!=null) {
                requireBinding(task,binding);
                if(Set.of("PENDING","RUNNING","SUCCEEDED").contains(task.status))return task;
            }
            requireResumable(task,owner);
            if(task.videoQueryRecoveryJson==null) {
                var journal=json.createObjectNode();journal.set("binding",binding);
                journal.put("deadline",LocalDateTime.now().plusMinutes(40).toString());
                task.videoQueryRecoveryJson=journal.toString();
            }
            jdbc.update("""
                update ai_execution_task set video_query_recovery_json=?,status='PENDING',phase=?,retryable=false,
                    next_run_at=current_timestamp,error_code=null,error_message=null,completed_at=null,updated_at=current_timestamp
                 where id=?
                """,task.videoQueryRecoveryJson,PHASE,task.id);
            if(project)jdbc.update("""
                update ai_video_task set status='GENERATING',external_status='QUERY_UNKNOWN',poll_retry_count=0,
                    next_poll_at=current_timestamp,completed_at=null,error_message=null,updated_at=current_timestamp where id=?
                """,task.businessId);
            operations.record(task.userId,task.tenantId,"RESUME_VIDEO_QUERY",task.id,OperationResult.SUCCESS,request,
                Map.of("businessType",task.businessType,"businessId",task.businessId,"executionVersion",task.executionVersion,
                    "acceptedCallLogId",binding.path("receipt").get(0).asLong(),"deadline",read(task.videoQueryRecoveryJson).path("deadline").asText()));
            return executions.requireTask(task.id);
        });
    }

    public boolean canResume(AiExecutionTaskEntity task) {
        if(task==null||!Set.of("FAILED","TIMED_OUT").contains(task.status)||task.claimToken!=null)return false;
        try {
            var owner=owner(task,false);
            var binding=binding(task,owner);
            if(task.videoQueryRecoveryJson!=null)requireBinding(task,binding);
            requireResumable(task,owner);
            return true;
        } catch(BusinessException|IllegalArgumentException invalid) {return false;}
    }

    private static final String RELEASE_PIN = "RELEASE_CANCELED_VIDEO_ASSET_PIN";

    // Reuse the original receipt checks without reopening production or downloading a result.
    public String reviewReceipt(AiExecutionTaskEntity task) {
        var domain = binding(task,owner(task,false)).path("domain");
        var route = router.route(domain.get(1).asLong(),AiCapability.VIDEO);
        AiVideoRouteIdentity.require(domain.get(4).asText(),route);
        String external = domain.get(3).asText();
        if (!external.matches("[A-Za-z0-9_-]{1,200}") ||
            !(route.adapter() instanceof SeedanceArkVideoProviderAdapter ||
              route.adapter() instanceof com.antshorttv.video.GptProtoVideoProviderAdapter)) throw invalid();
        return external;
    }

    public String reviewStatus(AiExecutionTaskEntity task, String expected, AiProviderConcurrencyLimiter limiter) throws Exception {
        var domain = binding(task,owner(task,false)).path("domain");
        var route = router.route(domain.get(1).asLong(),AiCapability.VIDEO);
        AiVideoRouteIdentity.require(domain.get(4).asText(),route);
        if (!expected.equals(domain.get(3).asText()) || !expected.matches("[A-Za-z0-9_-]{1,200}")) throw invalid();
        var result = limiter.executeChecked(route.provider(), () -> {
            if (route.adapter() instanceof SeedanceArkVideoProviderAdapter ark)
                return ark.poll(route.providerConfig(),route.model(),expected,"point-review-"+task.id+"-"+task.executionVersion);
            if (route.adapter() instanceof com.antshorttv.video.GptProtoVideoProviderAdapter gpt) return gpt.poll(expected);
            throw invalid();
        });
        if (result.response()==null) return "PENDING";
        var video=result.response();
        return switch (video.status()) {
            case "SUCCEEDED" -> "SUCCEEDED";
            case "FAILED","CANCELED" -> "FAILED";
            default -> "UNKNOWN";
        };
    }

    public String checkCanceledTerminal(long executionId,int version,long operator,HttpServletRequest request) {
        JsonNode original=transactions.execute(tx->canceledBinding(executionId,version));
        if(original==null)return "RELEASED";
        JsonNode domain=original.path("domain");
        String external=domain.get(3).asText();
        String key="check-video-terminal-"+executionId+"-"+version;
        String terminal;
        try {
            var route=router.route(domain.get(1).asLong(),AiCapability.VIDEO);
            AiVideoRouteIdentity.require(domain.get(4).asText(),route);
            if(!(route.adapter() instanceof SeedanceArkVideoProviderAdapter ark))throw invalid();
            terminal=ark.queryTerminalFailure(route.providerConfig(),route.model(),external,key);
        } catch(InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "NOT_CONFIRMED";
        } catch(Exception failure) {
            return "NOT_CONFIRMED";
        }
        if(!Set.of("FAILED","CANCELED").contains(Objects.toString(terminal,"")))return "NOT_CONFIRMED";
        return transactions.execute(tx->{
            JsonNode current=canceledBinding(executionId,version);
            if(current==null)return "RELEASED";
            if(!original.equals(current))throw invalid();
            try {
                AiVideoRouteIdentity.require(domain.get(4).asText(),router.route(domain.get(1).asLong(),AiCapability.VIDEO));
            } catch(AiGatewayException changed) {return "NOT_CONFIRMED";}
            var task=executions.requireTask(executionId);
            jdbc.update("update ai_video_task set external_status=?,updated_at=now() where id=?",terminal,task.businessId);
            auditPinRelease(task,original,terminal,operator,request);
            return "RELEASED";
        });
    }

    private void auditPinRelease(AiExecutionTaskEntity task,JsonNode binding,String terminal,long operator,HttpServletRequest request) {
        operations.record(operator,task.tenantId,RELEASE_PIN,task.id,OperationResult.SUCCESS,request,
            Map.of("executionVersion",task.executionVersion,"acceptedCallLogId",binding.path("receipt").get(0).asLong(),
                "businessId",task.businessId,"verifiedProviderStatus",terminal));
    }

    private JsonNode canceledBinding(long executionId,int version) {
        var observed=executions.requireTask(executionId);
        if(!project(observed))throw invalid();
        var owner=owner(observed,true);
        var task=executions.requireTaskForUpdate(executionId);
        if(!identity(observed).equals(identity(task))||!Objects.equals(task.executionVersion,version)
            ||!"CANCELED".equals(task.status)||task.claimToken!=null||task.storageRecoveryJson!=null
            ||owner.get("execution_token")!=null||owner.get("provider_result_metadata_json")!=null
            ||!Set.of("FAILED","CANCELED").contains(text(owner,"status"))
            ||!VolcengineProviderCodes.isArk(text(owner,"provider_code"))
            ||Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from ai_video_result where task_id=?)",Boolean.class,task.businessId)))throw invalid();
        var binding=binding(task,owner);
        requireBinding(task,binding);
        String externalStatus=text(owner,"external_status");
        if("QUERY_UNKNOWN".equals(externalStatus))return binding;
        if(!Set.of("FAILED","CANCELED").contains(externalStatus))throw invalid();
        // Match the current owner row, not a snapshot taken before waiting for its lock.
        var logs=jdbc.queryForList("select detail_json from operation_log where tenant_id=? and target_id=? and operation=? and result='SUCCESS' for update",
            String.class,task.tenantId,task.id,RELEASE_PIN);
        if(logs.size()!=1)throw invalid();
        var audit=read(logs.get(0));
        if(audit.path("executionVersion").asInt()!=version||!externalStatus.equals(audit.path("verifiedProviderStatus").asText())
            ||audit.path("businessId").asLong()!=task.businessId
            ||audit.path("acceptedCallLogId").asLong()!=binding.path("receipt").get(0).asLong())throw invalid();
        return null;
    }

    private void requireResumable(AiExecutionTaskEntity task,Map<String,Object> owner) {
        if(!Set.of("FAILED","TIMED_OUT").contains(task.status)||task.claimToken!=null
            ||task.storageRecoveryJson!=null)throw invalid();
        if(task.videoQueryRecoveryJson==null && (PHASE.equals(task.phase)||hasRecoveryAudit(task)))throw invalid();
        if(project(task)) {
            if(!"FAILED".equals(owner.get("status"))||owner.get("execution_token")!=null
                ||Set.of("SUCCEEDED","CANCELED","REJECTED").contains(text(owner,"external_status"))
                ||owner.get("provider_result_metadata_json")!=null)throw invalid();
        } else if(owner.get("provider_result_json")!=null)throw invalid();
        var reservation=reservation(task);
        if(!Set.of("RESERVED","SETTLEMENT_REVIEW_REQUIRED").contains(text(reservation,"status")))throw invalid();
        if(task.videoQueryRecoveryJson!=null&&!LocalDateTime.now().isBefore(deadline(task)))throw invalid();
        AiVideoRouteIdentity.require(text(owner,"provider_route_fingerprint"),router.route(number(owner,"model_id"),AiCapability.VIDEO));
    }

    public boolean active(AiExecutionTaskEntity task) {
        return task.videoQueryRecoveryJson!=null||PHASE.equals(task.phase)
            ||"VIDEO".equals(task.capability)&&hasRecoveryAudit(task);
    }

    private boolean hasRecoveryAudit(AiExecutionTaskEntity task) {
        return !jdbc.queryForList("select target_id from operation_log where tenant_id=? and target_id=? and operation='RESUME_VIDEO_QUERY' and result='SUCCESS' limit 1",
            Long.class,task.tenantId,task.id).isEmpty();
    }

    public LocalDateTime requireCurrent(AiExecutionTaskEntity task) {
        return requireCurrent(task,false);
    }

    public LocalDateTime requireCurrentForUpdate(AiExecutionTaskEntity task) {
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Recovery write validation requires a transaction.");
        if(project(task))owner(task,true);
        executions.requireTaskForUpdate(task.id);
        return requireCurrent(task,true);
    }

    private LocalDateTime requireCurrent(AiExecutionTaskEntity task,boolean lock) {
        var latest=executions.requireTask(task.id);
        if(!identity(task).equals(identity(latest))||!Objects.equals(task.videoQueryRecoveryJson,latest.videoQueryRecoveryJson)
            ||!Objects.equals(task.claimToken,latest.claimToken))throw invalid();
        requireBinding(latest,binding(latest,owner(latest,lock)));
        return deadline(latest);
    }

    public void requireQuery(AiExecutionTaskEntity task) {
        if(!Set.of("PENDING","RUNNING").contains(executions.requireTask(task.id).status))throw invalid();
        if(!LocalDateTime.now().isBefore(requireCurrent(task)))throw invalid();
    }

    private void requireBinding(AiExecutionTaskEntity task,JsonNode binding) {
        if(!read(task.videoQueryRecoveryJson).path("binding").equals(read(binding.toString())))throw invalid();
        deadline(task);
    }

    private LocalDateTime deadline(AiExecutionTaskEntity task) {
        try {return LocalDateTime.parse(read(task.videoQueryRecoveryJson).path("deadline").asText());}
        catch(java.time.DateTimeException failure) {throw invalid();}
    }

    private JsonNode binding(AiExecutionTaskEntity task,Map<String,Object> owner) {
        boolean project=project(task);
        if(!"VIDEO".equals(task.capability)||!Objects.equals(number(owner,"tenant_id"),task.tenantId)
            ||!Objects.equals(number(owner,"execution_id"),task.id)
            ||!Objects.equals(number(owner,project?"created_by":"creator_id"),task.userId)
            ||(project?task.projectId==null||!Objects.equals(number(owner,"project_id"),task.projectId):task.projectId!=null||!"VIDEO".equals(owner.get("media_type")))
            ||owner.get("deleted_at")!=null||owner.get("created_at")==null)throw invalid();
        String external=text(owner,"external_task_id"),fingerprint=text(owner,"provider_route_fingerprint");
        if(external.isBlank()||!fingerprint.matches("v1:[a-f0-9]{64}"))throw invalid();
        String phase=project?"VIDEO_SUBMIT":"SUBMIT";
        var logs=jdbc.queryForList("""
            select l.id,l.attempt_id,l.provider_id,l.model_id,l.external_task_id,l.provider,l.phase
              from ai_call_log l join ai_execution_attempt a on a.id=l.attempt_id
              join ai_model m on m.id=l.model_id and m.provider_id=l.provider_id
             where l.execution_id=? and l.execution_version=? and l.tenant_id=? and l.user_id=? and l.task_id=?
               and l.model_id=? and l.provider=? and l.service_type='VIDEO' and l.business_scene=?
               and l.phase=? and l.status='ACCEPTED' and l.transport_outcome='SUCCEEDED' and l.business_outcome='PENDING'
               and l.external_task_id=? and a.execution_id=l.execution_id and a.execution_version=l.execution_version
               and a.phase=l.phase
            """,task.id,task.executionVersion,task.tenantId,task.userId,task.businessId,number(owner,"model_id"),
            text(owner,"provider_code"),task.scene,phase,external);
        if(logs.size()!=1||number(logs.get(0),"provider_id")==null)throw invalid();
        var receipt=logs.get(0);
        var reservation=reservation(task);
        var binding=json.createObjectNode();binding.set("owner",identity(task));
        binding.set("domain",json.valueToTree(Arrays.asList(owner.get("created_at").toString(),number(owner,"model_id"),
            text(owner,"provider_code"),external,fingerprint)));
        binding.set("receipt",json.valueToTree(Arrays.asList(number(receipt,"id"),number(receipt,"attempt_id"),
            number(receipt,"provider_id"),number(receipt,"model_id"),phase,external)));
        binding.put("reservationId",number(reservation,"id"));
        binding.put("requestFingerprint",requestFingerprint(owner,project));
        return binding;
    }

    private String requestFingerprint(Map<String,Object> owner,boolean project) {
        String input=json.valueToTree(List.of(text(owner,"prompt"),
            text(owner,project?"request_snapshot_json":"video_request_snapshot_json"),
            text(owner,project?"negative_prompt":"parameters_json"),text(owner,"request_hash"))).toString();
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch(java.security.NoSuchAlgorithmException impossible) {throw new IllegalStateException(impossible);}
    }

    private Map<String,Object> reservation(AiExecutionTaskEntity task) {
        var rows=jdbc.queryForList("select * from ai_point_reservation where execution_id=?",task.id);
        if(rows.size()!=1)throw invalid();
        var row=rows.get(0);
        if(!Objects.equals(number(row,"tenant_id"),task.tenantId)||!Objects.equals(number(row,"user_id"),task.userId)
            ||!Objects.equals(number(row,"execution_version"),task.executionVersion.longValue())
            ||!Objects.equals(number(row,"business_id"),task.businessId)||!Objects.equals(row.get("business_type"),task.businessType))throw invalid();
        return row;
    }

    private Map<String,Object> owner(AiExecutionTaskEntity task,boolean lock) {
        boolean video=project(task);
        String query=video ? "select t.*,"+VideoSnapshots.BODY+" snapshot_body from ai_video_task t"
            : "select * from free_creation";
        var rows=jdbc.queryForList(query+" where id=?"+(lock?" for update":""),task.businessId);
        if(rows.size()!=1)throw invalid();
        var row=rows.get(0);
        if(video)row.put("request_snapshot_json",VideoSnapshots.require(task.businessId,text(row,"snapshot_body")));
        return row;
    }

    private boolean project(AiExecutionTaskEntity task) {
        if("AI_VIDEO_TASK".equals(task.businessType))return true;
        if("FREE_CREATION".equals(task.businessType))return false;
        throw invalid();
    }
    private JsonNode identity(AiExecutionTaskEntity task) {
        return json.valueToTree(Arrays.asList(task.id,task.tenantId,task.userId,task.projectId,task.businessType,task.businessId,
            task.executionVersion,task.scene,task.capability));
    }
    private JsonNode read(String value) {
        try {if(value==null)throw invalid();var node=json.readTree(value);if(node==null||!node.isObject())throw invalid();return node;}
        catch(java.io.IOException failure) {throw invalid();}
    }
    private static Long number(Map<String,Object> row,String key) {return row.get(key) instanceof Number n?n.longValue():null;}
    private static String text(Map<String,Object> row,String key) {return row.get(key)==null?"":row.get(key).toString();}
    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR,"Original video receipt is not eligible for query-only recovery.");
    }
}
