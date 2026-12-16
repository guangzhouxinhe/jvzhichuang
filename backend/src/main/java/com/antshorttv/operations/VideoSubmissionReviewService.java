package com.antshorttv.operations;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.execution.AiExecutionTaskEntity;
import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.operationlog.OperationResult;
import com.antshorttv.points.AiPointSettlementService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VideoSubmissionReviewService {
    private static final String OPERATION="CONFIRM_VIDEO_NOT_ACCEPTED";
    private final JdbcTemplate jdbc;
    private final AiExecutionService executions;
    private final AiPointSettlementService settlements;
    private final OperationLogService audit;
    private final ObjectMapper json;

    public VideoSubmissionReviewService(JdbcTemplate jdbc,AiExecutionService executions,AiPointSettlementService settlements,
        OperationLogService audit,ObjectMapper json) {
        this.jdbc=jdbc;
        this.executions=executions;
        this.settlements=settlements;
        this.audit=audit;
        this.json=json;
    }

    @Transactional
    public void confirm(long executionId,VideoSubmissionReviewController.Confirmation confirmation,long operator,HttpServletRequest request) {
        var review=load(executionId);
        var task=review.task();
        var reservation=review.reservation();
        if(!Objects.equals(task.executionVersion,confirmation.executionVersion()))throw invalid();
        var details=Map.of("executionVersion",task.executionVersion,"submitAttemptId",confirmation.submitAttemptId(),
            "providerTicket",confirmation.providerTicket(),"reservationId",number(reservation,"id"),
            "businessType",task.businessType,"businessId",task.businessId);
        if("RELEASED".equals(reservation.get("status"))) {
            var logs=jdbc.queryForList("select detail_json from operation_log where tenant_id=? and target_id=? and operation=? and result='SUCCESS'",
                String.class,task.tenantId,task.id,OPERATION);
            if(logs.size()==1 && matches(logs.get(0),details))return;
            throw invalid();
        }
        if(!eligible(review).submitAttemptId().equals(confirmation.submitAttemptId()))throw invalid();
        if(review.storyboard()) {
            jdbc.update("update ai_video_task set external_status='REJECTED',error_message=?,updated_at=now() where id=?",
                "供应商已确认原视频提交未受理。",task.businessId);
        } else {
            jdbc.update("delete from ark_asset_consumer where free_creation_id=?",task.businessId);
        }
        var released=settlements.release(number(reservation,"id"),"video-not-accepted:"+task.id+":"+task.executionVersion);
        executions.updateSettlementSummary(released);
        jdbc.update("update ai_execution_task set retryable=false,error_message=?,updated_at=now() where id=?",
            "供应商已确认原视频提交未受理。",task.id);
        audit.record(operator,task.tenantId,OPERATION,task.id,OperationResult.SUCCESS,request,details);
    }

    public record Candidate(Integer executionVersion,Long submitAttemptId) {}
    private record Review(AiExecutionTaskEntity task,boolean storyboard,Map<String,Object> owner,Map<String,Object> reservation) {}

    @Transactional
    public Candidate candidate(long executionId) {
        try {return eligible(load(executionId));}
        catch(BusinessException ex) {
            if(ex.getErrorCode()==ErrorCode.VALIDATION_ERROR||ex.getErrorCode()==ErrorCode.AI_EXECUTION_NOT_FOUND)return null;
            throw ex;
        }
    }

    private Review load(long executionId) {
        var observed=executions.requireTask(executionId);
        boolean storyboard="AI_VIDEO_TASK".equals(observed.businessType);
        if(!storyboard && !"FREE_CREATION".equals(observed.businessType))throw invalid();
        // Storyboard workers lock the domain first; free creation locks the execution first.
        var owner=storyboard?owner(observed,true):null;
        var task=executions.requireTaskForUpdate(executionId);
        if(!Objects.equals(task.businessType,observed.businessType)||!Objects.equals(task.businessId,observed.businessId)
            ||!"VIDEO".equals(task.capability)
            ||!Set.of("FAILED","CANCELED","TIMED_OUT").contains(task.status)||task.claimToken!=null
            ||task.videoQueryRecoveryJson!=null||task.storageRecoveryJson!=null)throw invalid();
        if(!storyboard)owner=owner(task,false);
        if(!Objects.equals(number(owner,"tenant_id"),task.tenantId)||!Objects.equals(number(owner,"execution_id"),task.id)
            ||!Objects.equals(number(owner,"author_id"),task.userId)||!Objects.equals(number(owner,"project_id"),task.projectId)
            ||owner.get("external_task_id")!=null||owner.get("provider_result")!=null||owner.get("claim")!=null)throw invalid();

        var reservations=jdbc.queryForList("""
            select id,status from ai_point_reservation where execution_id=? and execution_version=?
              and tenant_id=? and user_id=? and business_type=? and business_id=? for update
            """,task.id,task.executionVersion,task.tenantId,task.userId,task.businessType,task.businessId);
        if(reservations.size()!=1)throw invalid();
        return new Review(task,storyboard,owner,reservations.get(0));
    }

    private Candidate eligible(Review review) {
        var task=review.task();
        var owner=review.owner();
        boolean storyboard=review.storyboard();
        if(!"SETTLEMENT_REVIEW_REQUIRED".equals(review.reservation().get("status"))
            ||(storyboard && (!"FAILED".equals(owner.get("domain_status"))||!"SUBMIT_UNKNOWN".equals(owner.get("external_status")))))throw invalid();

        String submitPhase=storyboard?"VIDEO_SUBMIT":"SUBMIT";
        Long original=number(owner,"video_submit_attempt_id");
        var attempts=jdbc.queryForList("""
            select id,phase,status,external_task_id,finished_at from ai_execution_attempt
             where execution_id=? and execution_version=? and (? is null or id=?) order by id limit 2 for update
            """,task.id,task.executionVersion,original,original);
        if(attempts.size()!=1)throw invalid();
        var attempt=attempts.get(0);
        if(!submitPhase.equals(attempt.get("phase"))
            ||!Set.of("FAILED","TIMED_OUT","CANCELED").contains(attempt.get("status"))
            ||attempt.get("finished_at")==null||attempt.get("external_task_id")!=null)throw invalid();
        if(Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from ai_call_log where execution_id=? and execution_version=?
                and (status='ACCEPTED' or external_task_id is not null or transport_outcome='SUCCEEDED'))
            """,Boolean.class,task.id,task.executionVersion)))throw invalid();
        if(original!=null&&Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from ai_execution_attempt a
             where a.execution_id=? and a.execution_version=? and a.id<>? and
               (a.phase<>? or a.status not in ('FAILED','TIMED_OUT','CANCELED') or a.finished_at is null
                or a.provider_contacted=true or a.provider_contacted_at is not null or a.external_task_id is not null
                or a.provider_request_id is not null or a.ai_call_log_id is not null or a.transport_outcome is not null
                or exists(select 1 from ai_call_log l where l.execution_id=a.execution_id and l.attempt_id=a.id)))
            """,Boolean.class,task.id,task.executionVersion,original,submitPhase)))throw invalid();

        if(storyboard) {
            if(Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from ai_video_result where task_id=?)",Boolean.class,task.businessId)))throw invalid();
        } else {
            if(Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from free_creation_media where creation_id=? and role='OUTPUT')",Boolean.class,task.businessId)))throw invalid();
        }
        return new Candidate(task.executionVersion,number(attempt,"id"));
    }

    private Map<String,Object> owner(AiExecutionTaskEntity task,boolean storyboard) {
        var rows=jdbc.queryForList(storyboard?"""
            select tenant_id,project_id,execution_id,created_by author_id,external_task_id,
              provider_result_metadata_json provider_result,execution_token claim,status domain_status,external_status,video_submit_attempt_id
              from ai_video_task where id=? for update
            """:"""
            select tenant_id,null project_id,execution_id,creator_id author_id,external_task_id,
              provider_result_json provider_result,null claim,video_submit_attempt_id
              from free_creation where id=? and media_type='VIDEO' and provider_started_at is not null for update
            """,task.businessId);
        if(rows.size()!=1)throw invalid();
        return rows.get(0);
    }

    private boolean matches(String stored,Map<String,?> expected) {
        try {return json.readTree(stored).equals(json.readTree(json.writeValueAsString(expected)));}
        catch(java.io.IOException|IllegalArgumentException ex) {return false;}
    }

    private static Long number(Map<String,Object> row,String key) {
        return row.get(key) instanceof Number n?n.longValue():null;
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR,"原视频提交的状态或证据不符合人工核实条件。");
    }
}
