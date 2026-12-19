package com.antshorttv.points;

import com.antshorttv.accounting.AiUsageMetric;
import com.antshorttv.accounting.AiTextUsage;
import com.antshorttv.ai.*;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.execution.*;
import com.antshorttv.platform.PlatformAuthorizationService;
import com.antshorttv.script.ScriptSettlementReviewService;
import com.antshorttv.security.TenantContextResolver;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PointReviewService {
    static final Set<String> MANUAL_BATCH=Set.of("ABSORB","WAIVE","DEFER");
    static final Set<String> RULE_BATCH=Set.of("RELEASE","SETTLE","QUERY");
    private static final String REVIEW="SETTLEMENT_REVIEW_REQUIRED";
    private static final Set<String> TERMINAL=Set.of("FAILED","TIMED_OUT","CANCELED","SUCCEEDED");
    private final JdbcTemplate jdbc;
    private final TeamPointService teams;
    private final TenantContextResolver tenants;
    private final PlatformAuthorizationService platform;
    private final AiExecutionAccessService access;
    private final AiExecutionService executions;
    private final AiPointReservationMapper reservations;
    private final AiPointSettlementService points;
    private final ScriptSettlementReviewService scripts;
    private final VideoQueryRecoveryService videos;
    private final AsyncImageCoordinator images;
    private final AiProviderConcurrencyLimiter limiter;
    private final com.antshorttv.rbac.RbacPermissionService menus;
    private final com.antshorttv.security.CurrentPrincipal principal;
    private final TransactionTemplate tx;

    public PointReviewService(JdbcTemplate jdbc, TeamPointService teams, TenantContextResolver tenants,
        PlatformAuthorizationService platform, AiExecutionAccessService access, AiExecutionService executions,
        AiPointReservationMapper reservations, AiPointSettlementService points, ScriptSettlementReviewService scripts,
        VideoQueryRecoveryService videos, AsyncImageCoordinator images, AiProviderConcurrencyLimiter limiter,
        com.antshorttv.rbac.RbacPermissionService menus, com.antshorttv.security.CurrentPrincipal principal,
        PlatformTransactionManager transactions) {
        this.menus=menus;this.principal=principal;
        this.jdbc=jdbc;this.teams=teams;this.tenants=tenants;this.platform=platform;this.access=access;
        this.executions=executions;this.reservations=reservations;this.points=points;this.scripts=scripts;
        this.videos=videos;this.images=images;this.limiter=limiter;
        tx=new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public record Decision(String revision,String action,String note,String evidence,BigDecimal charge) {}
    public record View(long execution,String revision,String status,String taskStatus,BigDecimal reserved,
        BigDecimal settled,BigDecimal frozen,String reason,String action,BigDecimal charge,String receipt,
        List<Map<String,Object>> calls,List<Map<String,Object>> history,Map<AiUsageMetric,BigDecimal> usage, String provider, boolean manualBatch) {}
    private record Snapshot(AiExecutionTaskEntity task,AiPointReservationEntity reservation,View view) {}

    long reviewer(long tenant) {
        var member=tenants.requireActiveMember(tenant);
        var user=principal.require();
        if (!user.userId().equals(member.userId()) || user.impersonation()!=null || !menus.permissionCodes(member).contains("MENU:PRODUCTION_TASKS")
            || member.isPlatformReader() || !scripts.canReview() || !teams.teamAccess(member)
            || !platform.hasPermission(member.userId(),"PLATFORM_POINT_REVIEW") || session(user.userId(),user.sessionId())==null)
            throw new BusinessException(ErrorCode.FORBIDDEN,"仅本团队有积分复核权限的平台管理员可操作。");
        return member.userId();
    }

    java.time.LocalDateTime session(long actor,String key) {
        return jdbc.queryForObject("""
            select max(s.expires_at) from auth_session s join app_user u on s.user_id=u.id
            where s.session_id=? and s.user_id=? and s.status='ACTIVE' and s.expires_at>now() and s.impersonated_user_id is null
              and s.token_version=u.token_version and u.deleted_at is null and u.status='ACTIVE'
            """,java.time.LocalDateTime.class,key,actor);
    }

    public View preview(long tenant,long execution) {
        reviewer(tenant);
        return snapshot(tenant,access.requireView(tenant,execution),false).view();
    }

    private Snapshot snapshot(long tenant,AiExecutionTaskEntity task,boolean lock) {
        if (!Objects.equals(task.tenantId,tenant)) throw invalid();
        var r=reservations.selectByExecutionId(task.id);
        if (r==null || !Objects.equals(tenant,r.tenantId)) throw invalid();
        if (lock) r=reservations.selectByIdForUpdate(r.id);
        if (r==null || !Objects.equals(r.tenantId,tenant) || !task.id.equals(r.executionId)
            || !task.executionVersion.equals(r.executionVersion) || !task.userId.equals(r.userId)
            || !task.businessType.equals(r.businessType) || !Objects.equals(task.businessId,r.businessId)
            || !Objects.equals(task.scene,r.scene)) throw invalid();
        var frozen=r.reservedPoints.subtract(r.settledPoints).subtract(r.releasedPoints);
        var calls=jdbc.queryForList("""
            select id,phase,provider,model,status,external_task_id as externalId,created_at as created,
                   prompt_tokens as inputTokens,completion_tokens as outputTokens
            from ai_call_log where tenant_id=? and execution_id=? order by id desc limit 12
            """,tenant,task.id);
        var facts=jdbc.queryForMap("""
            select count(*) n, max(id) lastId, max(external_task_id) externalId,
              case when count(distinct provider)>1 then '多个供应商' else max(provider) end supplier,
              max(case when error_message like '%OutputAudioSensitiveContentDetected%' then 1 else 0 end) audio,
              max(case when error_message like '%OutputVideoSensitiveContentDetected%' then 1 else 0 end) video,
              max(case when error_message like '%No available compatible accounts%' then 1 else 0 end) unavailable,
              max(case when error_message like '%HTTP 503%' then 1 else 0 end) overloaded,
              max(case when error_message like '%HTTP 400%' then 1 else 0 end) rejected
             from ai_call_log where tenant_id=? and execution_id=?
            """,tenant,task.id);
        var attempts=jdbc.queryForMap("""
            select count(*) n,max(id) lastId,count(case when provider_contacted=true or external_task_id is not null
              or provider_request_id is not null or ai_call_log_id is not null or status in ('STARTED','ABANDONED','TIMED_OUT') then 1 end) uncertain
            from ai_execution_attempt where execution_id=?
            """,task.id);
        var history=jdbc.queryForList("""
            select id,outcome,actor_id as actor,reason,created_at as created from script_settlement_review_action
            where tenant_id=? and reservation_id=? order by id desc limit 20
            """,tenant,r.id);
        String reason=reason(task,facts);
        boolean consistent=task.reservedPoints!=null && task.settledPoints!=null && task.releasedPoints!=null
            && task.reservedPoints.compareTo(r.reservedPoints)==0 && task.settledPoints.compareTo(r.settledPoints)==0
            && task.releasedPoints.compareTo(r.releasedPoints)==0;
        String action="MANUAL", receipt=null;
        BigDecimal charge=BigDecimal.ZERO;
        Map<AiUsageMetric,BigDecimal> usage=Map.of();
        if (!REVIEW.equals(task.pointSettlementStatus) || !REVIEW.equals(r.status) || !TERMINAL.contains(task.status) || task.claimToken!=null || frozen.signum()<=0) {
            action="VIEW";
            reason=!REVIEW.equals(r.status)?"当前不在待复核状态":frozen.signum()<=0?"已无剩余冻结积分":"任务尚未结束";
        } else if (!consistent) {
            reason="执行摘要与预占不一致，请核对流水，按预占余额人工复核";
        } else if (!current(task)) {
            reason="原执行已变更或关联记录不完整，需凭账单人工核对";
        } else if ("TEXT".equals(task.capability)) {
            var proof=scripts.evidence(tenant,task.id);
            if (((Number)facts.get("n")).intValue()!=proof.billable().size()+proof.exempt().size()) {
                reason="调用凭证不完整，请核对全部尝试";
            } else if ("RELEASE".equals(proof.action())) {
                action="RELEASE";reason="已核实全部调用为工具协议拒绝，免计";
            } else if ("SETTLE".equals(proof.action())) {
                usage=AiTextUsage.totals(proof.billable());
            }
        } else if (Set.of("IMAGE","VIDEO").contains(task.capability)) {
            if (calls.isEmpty() && ((Number)attempts.get("uncertain")).intValue()==0 && confirmedUnsubmitted(task)) {
                action="RELEASE";reason="已确认生成前终止，未提交供应商";
            } else {
                usage=mediaUsage(task);
                receipt=receipt(task);
                if (receipt!=null && !"SUCCEEDED".equals(task.status)) {
                    action="QUERY";
                    if (!history.isEmpty() && String.valueOf(history.get(0).get("outcome")).startsWith("QUERY_")) {
                        var previous=String.valueOf(history.get(0).get("outcome"));
                        reason=switch(previous) {
                            case "QUERY_SUCCEEDED" -> "补查已成功，需核对交付及账单";
                            case "QUERY_FAILED" -> "补查已失败，仍需核对是否计费";
                            case "QUERY_PENDING" -> "补查仍在处理，保留冻结";
                            default -> "补查结果未知，保留冻结";
                        };
                        if (Set.of("QUERY_SUCCEEDED","QUERY_FAILED").contains(previous)) action="MANUAL";
                    }
                }
            }
        }
        if (!usage.isEmpty() && Objects.equals(r.pointPriceVersionId,task.pointPriceVersionId)
            && Objects.equals(r.discountRate,task.discountRate)) {
            var amount=points.reviewCharge(r,usage);
            if (amount!=null && amount.signum()>0 && amount.compareTo(frozen)<=0) {
                charge=amount;action="SETTLE";reason="用量已齐，按原费率结算并释放剩余积分";
            } else reason="请核对费率、累计扣款及可用预占";
        }
        String revision=digest(Arrays.asList(tenant,task.id,task.executionVersion,task.status,task.updatedAt,r.id,r.status,
            reason,task.reservedPoints,task.settledPoints,task.releasedPoints,task.businessId,task.projectId,task.userId,task.resolvedModelId,task.requestedModelId,task.pointPriceVersionId,
            r.discountRate,r.dimensionsJson,r.trialReservedPoints,r.pointPriceVersionId,r.updatedAt,r.reservedPoints,r.settledPoints,r.releasedPoints,frozen,action,charge,
            receipt,usage,facts,attempts,calls,history.isEmpty()?null:history.get(0).get("id")).toString());
        return new Snapshot(task,r,new View(task.id,revision,r.status,task.status,r.reservedPoints,r.settledPoints,
            frozen,reason,action,charge,receipt,calls,history,usage,(String)facts.get("supplier"),consistent && "MANUAL".equals(action)));
    }

    static String reason(AiExecutionTaskEntity task,Map<String,Object> facts) {
        if ("1".equals(String.valueOf(facts.get("audio")))) return "输出音频审核失败，是否计费待核实";
        if ("1".equals(String.valueOf(facts.get("video")))) return "输出视频审核失败，是否计费待核实";
        if ("1".equals(String.valueOf(facts.get("unavailable")))) return "供应商无可用账号，需核对账单";
        if ("CANCELED".equals(task.status)) return "已取消，需核对供应商受理及费用";
        if ("TIMED_OUT".equals(task.status)) return "查询超时，供应商结果未知";
        if ("SUCCEEDED".equals(task.status)) return "任务已完成，累计计费用量待核对";
        if ("1".equals(String.valueOf(facts.get("overloaded")))) return "供应商暂不可用，需核查所有尝试";
        if ("1".equals(String.valueOf(facts.get("rejected")))) return "供应商请求异常，需核查所有尝试";
        if ("QUERY".equals(task.phase)||"VIDEO_QUERY".equals(task.phase)) return "供应商查询异常，需核对最终结果";
        return "用量证据不足，需核对供应商账单";
    }

    private boolean current(AiExecutionTaskEntity t) {
        String table=switch(t.businessType) {
            case "SCRIPT_ANALYSIS_TASK" -> "script_analysis_task";
            case "SCRIPT_AI_OPERATION" -> "script_ai_operation";
            case "AI_VIDEO_TASK" -> "ai_video_task";
            case "AI_IMAGE_TASK" -> "ai_image_task";
            case "FREE_CREATION" -> "free_creation";
            default -> null;
        };
        if (table==null) return false;
        if ("free_creation".equals(table)) return t.projectId==null && jdbc.queryForObject("""
            select count(*) from free_creation where id=? and tenant_id=? and execution_id=? and creator_id=?
            and media_type=? and model_id=?
            """,Integer.class,t.businessId,t.tenantId,t.id,t.userId,t.capability,t.resolvedModelId==null?t.requestedModelId:t.resolvedModelId)==1;
        boolean media=table.startsWith("ai_");
        if (media && !("AI_"+t.capability+"_TASK").equals(t.businessType) || !media && !"TEXT".equals(t.capability)) return false;
        return jdbc.queryForObject("select count(*) from "+table+" d where id=? and tenant_id=? and execution_id=? and created_by=? and project_id=?"
            +(media?" and deleted_at is null and model_id=(select coalesce(resolved_model_id,requested_model_id) from ai_execution_task where id=d.execution_id)":""),
            Integer.class,t.businessId,t.tenantId,t.id,t.userId,t.projectId)==1;
    }

    private boolean confirmedUnsubmitted(AiExecutionTaskEntity t) {
        if (!"FAILED".equals(t.status) || !"AI_VIDEO_TASK".equals(t.businessType) || !"VIDEO".equals(t.capability)) return false;
        return jdbc.queryForObject("""
            select count(*) from ai_video_task v where v.id=? and v.tenant_id=? and v.execution_id=?
            and v.external_status='NOT_SUBMITTED' and v.status='FAILED' and v.external_task_id is null
            and v.submitted_at is null and v.provider_result_metadata_json is null and v.execution_token is null
            and not exists(select 1 from ai_usage_line u where u.execution_id=v.execution_id)
            and not exists(select 1 from ai_call_log l where l.execution_id=v.execution_id)
            """,Integer.class,t.businessId,t.tenantId,t.id)==1;
    }

    private Map<AiUsageMetric,BigDecimal> mediaUsage(AiExecutionTaskEntity t) {
        if (!"SUCCEEDED".equals(t.status) || !"PRICED".equals(t.usageCostStatus) || t.resultId==null) return Map.of();
        var lines=jdbc.queryForList("""
            select u.metric,u.quantity,u.source,u.ai_call_log_id from ai_usage_line u
            join ai_call_log l on l.id=u.ai_call_log_id and l.execution_id=u.execution_id and l.tenant_id=u.tenant_id
            join ai_execution_attempt a on a.id=l.attempt_id and a.execution_id=l.execution_id
            where u.tenant_id=? and u.execution_id=? and u.model_id=? and l.model_id=u.model_id and u.attempt_id=a.id
            and l.execution_version=? and a.execution_version=l.execution_version and l.status='SUCCESS'
            and l.user_id=? and l.task_id=? and l.service_type=? and l.business_scene=case when ?='AI_IMAGE_TASK'
              then (select i.task_type from ai_image_task i where i.tenant_id=l.tenant_id and i.execution_id=l.execution_id and i.id=l.task_id)
              else ? end
            and l.business_outcome='SUCCEEDED' and l.transport_outcome='SUCCEEDED'
            and u.adjustment_of_usage_line_id is null order by u.id
            """,t.tenantId,t.id,t.resolvedModelId==null?t.requestedModelId:t.resolvedModelId,t.executionVersion,
            t.userId,t.businessId,t.capability,t.businessType,t.scene);
        if (lines.isEmpty() || jdbc.queryForObject("select count(*) from ai_usage_line where execution_id=?",Integer.class,t.id)!=lines.size()
            || jdbc.queryForObject("""
                select count(*) from ai_call_log where execution_id=? and id<>? and
                (status<>'ACCEPTED' or status is null or external_task_id is null or external_task_id<>?
                 or tenant_id<>? or execution_version<>? or execution_version is null or model_id<>? or model_id is null or user_id<>? or user_id is null
                 or task_id<>? or task_id is null or transport_outcome<>'SUCCEEDED' or business_outcome<>'PENDING')
                """,Integer.class,t.id,lines.get(0).get("ai_call_log_id"),Objects.toString(receipt(t),""),t.tenantId,t.executionVersion,
                t.resolvedModelId==null?t.requestedModelId:t.resolvedModelId,t.userId,t.businessId)!=0
            || jdbc.queryForObject("select count(*) from ai_execution_attempt where execution_id=? and status in ('FAILED','ABANDONED','STARTED','TIMED_OUT')",Integer.class,t.id)!=0) return Map.of();
        var usage=new EnumMap<AiUsageMetric,BigDecimal>(AiUsageMetric.class);
        for (var line:lines) {
            var metric=AiUsageMetric.valueOf((String)line.get("metric"));
            var quantity=(BigDecimal)line.get("quantity");
            if (!Objects.equals(line.get("ai_call_log_id"),lines.get(0).get("ai_call_log_id")) || quantity==null
                || quantity.signum()<0 || usage.put(metric,quantity)!=null) return Map.of();
            boolean verified=switch (metric) {
                case CALL,INPUT_IMAGE -> "REQUEST_DERIVED".equals(line.get("source"));
                case OUTPUT_TOKEN -> "PROVIDER_REPORTED".equals(line.get("source")) && quantity.signum()>0;
                case IMAGE,VIDEO_SECOND -> "RESULT_MEASURED".equals(line.get("source")) && quantity.signum()>0;
                default -> false;
            };
            if (!verified) return Map.of();
        }
        if ("IMAGE".equals(t.capability) ? !usage.containsKey(AiUsageMetric.IMAGE) :
            !usage.containsKey(AiUsageMetric.VIDEO_SECOND) && !usage.containsKey(AiUsageMetric.OUTPUT_TOKEN)) return Map.of();
        return usage;
    }

    private String receipt(AiExecutionTaskEntity task) {
        if ("VIDEO".equals(task.capability)) {
            try { return videos.reviewReceipt(task); }
            catch (BusinessException | IllegalArgumentException ex) { return null; }
        }
        if (!"IMAGE".equals(task.capability)) return null;
        var receipts=jdbc.queryForList("""
            select i.task_id from ai_async_image_task i
            join ai_call_log l on l.id=i.call_log_id and l.execution_id=i.execution_id and l.attempt_id=i.attempt_id
            join ai_execution_attempt a on a.id=i.attempt_id and a.execution_id=i.execution_id
            where i.execution_id=? and l.tenant_id=? and l.user_id=? and l.model_id=i.model_id and i.model_id=?
              and l.task_id=? and l.provider_id=i.provider_id and l.provider=i.provider_code and i.task_id=l.external_task_id and i.task_id<>''
              and l.execution_version=? and a.execution_version=l.execution_version and i.expires_at>now()
              and i.status in ('PROCESSING','FAILED')
            """,String.class,task.id,task.tenantId,task.userId,task.resolvedModelId==null?task.requestedModelId:task.resolvedModelId,task.businessId,task.executionVersion);
        return receipts.size()==1 && receipts.get(0).matches("[A-Za-z0-9_-]{1,200}")?receipts.get(0):null;
    }

    static String digest(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR,"任务、权限或复核证据已变化，请刷新后重新核对。");
    }

    public String decide(long tenant,long execution,Decision d) {
        long actor=reviewer(tenant);
        return process(tenant,execution,d,actor,null);
    }

    String process(long tenant,long execution,Decision d,Long actor,String batchId) {
        boolean queued=batchId!=null;
        if (d==null || d.charge()!=null && (d.charge().precision()>20 || d.charge().scale()<0 || d.charge().scale()>8) || d.action()==null || d.note()==null || d.note().isBlank() || d.note().length()>500) throw invalid();
        boolean manualBatch=queued && actor!=null && MANUAL_BATCH.contains(d.action());
        if (queued && !manualBatch && !RULE_BATCH.contains(d.action())) throw invalid();
        if (actor==null && !queued) throw invalid();
        if (actor!=null) {
            if (reviewer(tenant)!=actor) throw invalid();
            access.requireView(tenant,execution);
        }
        // Never hold accounting locks while calling the provider. Revalidate the same snapshot afterwards.
        String result=null;
        if ("QUERY".equals(d.action())) {
            var s=snapshot(tenant,executions.requireTask(execution),false);
            if (actor==null && !automaticAllowed(s.task) || s.view.receipt()==null || !s.view.revision().equals(d.revision()) || "VIEW".equals(s.view.action())
                || queued && !"QUERY".equals(s.view.action())) throw invalid();
            result=query(s);
        }
        String observed=result;
        return tx.execute(status -> {
            var task=executions.requireTaskForUpdate(execution);
            if (!Objects.equals(task.tenantId,tenant)) throw invalid();
            if (actor!=null && (reviewer(tenant)!=actor || !Objects.equals(access.requireView(tenant,execution).tenantId,tenant))) throw invalid();
            if (actor==null && !automaticAllowed(task)) throw invalid();
            var balance=jdbc.queryForObject("select reserved_balance from team_point_account where tenant_id=? for update",BigDecimal.class,tenant);
            var s=snapshot(tenant,task,true);
            var v=s.view;
            if (!v.revision.equals(d.revision()) || "VIEW".equals(v.action) || !REVIEW.equals(task.pointSettlementStatus)
                || queued && (manualBatch ? !v.manualBatch : !d.action().equals(v.action))) throw invalid();
            String evidence=d.evidence()==null?"":d.evidence().strip();
            if (evidence.length()>300 || Set.of("WAIVE","CHARGE").contains(d.action()) && evidence.isBlank())
                throw new BusinessException(ErrorCode.VALIDATION_ERROR,"请填写核账凭证。");
            var r=s.reservation;
            String key="point-review:"+r.id+":"+v.revision;
            String outcome;
            BigDecimal charge=BigDecimal.ZERO, release=BigDecimal.ZERO;
            if (observed!=null) outcome="QUERY_"+observed;
            else if ("DEFER".equals(d.action())) outcome="DEFERRED";
            else {
                if (balance==null || balance.compareTo(v.frozen)<0 || r.trialReservedPoints.signum()<0
                    || r.trialReservedPoints.compareTo(v.frozen)>0) throw invalid();
                var before=r.settledPoints;
                var returned=r.releasedPoints;
                AiPointReservationEntity after;
                switch (d.action()) {
                    case "RELEASE","WAIVE","ABSORB" -> {
                        if ("RELEASE".equals(d.action()) && !"RELEASE".equals(v.action) ||
                            "WAIVE".equals(d.action()) && "SETTLE".equals(v.action)) throw invalid();
                        after=points.release(r.id,key+":release");
                    }
                    case "SETTLE" -> {
                        if (!"SETTLE".equals(v.action)) throw invalid();
                        after=points.settleCumulative(r.id,v.usage,null,null,key);
                    }
                    case "CHARGE" -> {
                        if ("RELEASE".equals(v.action) || ("SETTLE".equals(v.action) && (d.charge()==null || d.charge().compareTo(v.charge)>0))) throw invalid();
                        after=points.settleReviewed(r.id,d.charge(),key);
                    }
                    default -> throw invalid();
                }
                charge=after.settledPoints.subtract(before);
                release=after.releasedPoints.subtract(returned);
                if (!Set.of("SETTLED","RELEASED").contains(after.status) || charge.signum()<0 || release.signum()<0
                    || charge.add(release).compareTo(v.frozen)!=0 || charge.compareTo(switch(d.action()) {
                        case "CHARGE" -> d.charge(); case "SETTLE" -> v.charge; default -> BigDecimal.ZERO;
                    })!=0) throw invalid();
                executions.updateSettlementSummary(after);
                outcome=switch(d.action()) {case "ABSORB" -> "ABSORBED"; case "WAIVE" -> "WAIVED";
                    case "CHARGE" -> "MANUAL_SETTLED"; default -> after.status;};
            }
            String note=(queued && actor!=null?"批次 "+batchId+"；":"")+d.note().strip()+(evidence.isEmpty()?"":"；凭证："+evidence)+"；执行 #"+execution+" v"+task.executionVersion
                +"；原冻结 "+v.frozen+"，已扣 "+v.settled+"，本次扣 "+charge+"，解冻 "+release+"，剩余 "+v.frozen.subtract(charge).subtract(release)
                +"；"+v.reason+"；证据版本 "+v.revision;
            jdbc.update("insert into script_settlement_review_action(tenant_id,reservation_id,actor_id,outcome,reason,created_at) values(?,?,?,?,?,now())",
                tenant,r.id,actor,outcome,note);
            return outcome;
        });
    }

    private String query(Snapshot s) {
        try {
            if ("VIDEO".equals(s.task.capability)) return videos.reviewStatus(s.task,s.view.receipt,limiter);
            var image=images.state(s.task.id);
            if (image==null || !s.view.receipt.equals(image.taskId())) throw invalid();
            return images.reviewStatus(image,limiter);
        } catch (InterruptedException ex) {Thread.currentThread().interrupt();return "UNKNOWN";}
        catch (Exception ex) {return "UNKNOWN";}
    }

    private boolean automaticAllowed(AiExecutionTaskEntity t) {
        return Set.of("VIDEO","IMAGE").contains(t.capability) && jdbc.queryForObject("""
            select count(*) from ai_point_reservation r join tenant t on t.id=r.tenant_id
            where r.tenant_id=? and r.execution_id=? and r.id>=(select first_reservation_id from point_review_start)
              and t.status='ACTIVE' and t.deleted_at is null and not exists(select 1 from script_settlement_review_action a
              where a.tenant_id=r.tenant_id and a.reservation_id=r.id and a.actor_id is not null)
            """,Integer.class,t.tenantId,t.id)==1;
    }

    void escalate(long tenant,long execution,String stage) {
        tx.executeWithoutResult(status->{
            var task=executions.requireTaskForUpdate(execution);
            if (!Objects.equals(task.tenantId,tenant) || !automaticAllowed(task)) throw invalid();
            var snapshot=snapshot(tenant,task,true);
            if ("VIEW".equals(snapshot.view.action)) throw invalid();
            jdbc.update("insert into script_settlement_review_action(tenant_id,reservation_id,actor_id,outcome,reason,created_at) values(?,?,null,?,?,now())",
                tenant,snapshot.reservation.id,"24h".equals(stage)?"NEEDS_REVIEW":"OVERDUE",stage+" 仍未完成核账，保留冻结；"+snapshot.view.reason);
        });
    }

    View automaticPreview(long tenant,long execution) {
        var task=executions.requireTask(execution);
        if (!Objects.equals(task.tenantId,tenant) || !automaticAllowed(task)) throw invalid();
        return snapshot(tenant,task,false).view;
    }
}
