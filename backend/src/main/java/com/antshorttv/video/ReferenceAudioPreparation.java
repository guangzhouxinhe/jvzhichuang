package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.execution.AiExecutionClaimLostException;
import com.antshorttv.execution.AiExecutionClaimService;
import com.antshorttv.execution.AiExecutionContext;
import com.antshorttv.execution.AiExecutionRetryPolicy;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.points.AiPointReservationMapper;
import com.antshorttv.points.AiPointSettlementService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class ReferenceAudioPreparation {
    private final ReferenceAudioDerivative derivatives;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AiExecutionClaimService claims;
    private final TransactionTemplate transactions;
    private final AiPointReservationMapper reservations;
    private final AiPointSettlementService settlements;
    private final AiExecutionService executions;

    ReferenceAudioPreparation(ReferenceAudioDerivative derivatives, JdbcTemplate jdbc, ObjectMapper json,
        AiExecutionClaimService claims, TransactionTemplate transactions, AiPointReservationMapper reservations,
        AiPointSettlementService settlements, AiExecutionService executions) {
        this.derivatives = derivatives;
        this.jdbc = jdbc;
        this.json = json;
        this.claims = claims;
        this.transactions = transactions;
        this.reservations = reservations;
        this.settlements = settlements;
        this.executions = executions;
    }

    public void run(AiExecutionContext context) {
        var task = context.task();
        Domain domain = switch (task.businessType) {
            case "AI_VIDEO_TASK" -> new Domain("ai_video_task", "request_snapshot_json", "VIDEO_SUBMIT");
            case "FREE_CREATION" -> new Domain("free_creation", "video_request_snapshot_json", "SUBMIT");
            default -> throw new IllegalStateException("Unsupported audio preparation task");
        };
        try {
            claims.requireActive(context.claim());
            boolean video = "AI_VIDEO_TASK".equals(task.businessType);
            String originalBody = jdbc.queryForObject("select " + (video ? VideoSnapshots.BODY : domain.snapshot)
                + " from " + domain.table + " t where t.id=? and t.execution_id=? and t.tenant_id=?",
                String.class, task.businessId, task.id, task.tenantId);
            ObjectNode snapshot = read(video ? VideoSnapshots.require(task.businessId, originalBody) : originalBody);
            JsonNode changes = snapshot.path(ReferenceAudioPlan.SNAPSHOT_FIELD);
            if (!changes.isArray() || changes.isEmpty()) throw new IllegalStateException("Audio adaptation plan is missing");
            for (JsonNode change : changes) {
                claims.requireActive(context.claim());
                int index = change.path("index").asInt(-1);
                int millis = change.path("millis").asInt(-1);
                JsonNode ref = snapshot.path("references").path(index);
                if (!(ref instanceof ObjectNode item) || !"AUDIO".equals(ref.path("reference").path("mediaType").asText())) {
                    throw new IllegalStateException("Audio adaptation reference is missing");
                }
                String original = ref.path("objectStoragePath").asText();
                String derived = derivatives.prepare(task.tenantId, original, millis, change.path("pad").asBoolean());
                item.put("originalAudioStoragePath", original);
                item.put("objectStoragePath", derived);
                item.put("format", "wav");
                item.put("fileSize", ReferenceAudioPlan.wavSize(millis));
                item.put("durationSeconds", BigDecimal.valueOf(millis, 3));
                item.remove("providerUrl");
                item.remove("providerAssetId");
            }
            snapshot.remove(ReferenceAudioPlan.SNAPSHOT_FIELD);
            snapshot.put("audioAdapted", true);
            transactions.executeWithoutResult(ignored -> {
                lockDomain(context, domain);
                int moved = jdbc.update("""
                    update ai_execution_task set phase=?,status='PENDING',next_run_at=current_timestamp,
                      claim_token=null,claim_expires_at=null,claimed_at=null,heartbeat_at=null,
                      error_code=null,error_message=null,updated_at=current_timestamp
                    where id=? and claim_token=? and phase='AUDIO_PREPARE' and status='RUNNING'
                    """, domain.nextPhase, task.id, context.claim().claimToken());
                if (moved != 1) throw new AiExecutionClaimLostException(task.id);
                if (video) VideoSnapshots.replaceLocked(jdbc, task.businessId, originalBody, snapshot.toString());
                else jdbc.update("update " + domain.table + " set " + domain.snapshot + "=?,updated_at=current_timestamp where id=?",
                    snapshot.toString(), task.businessId);
                jdbc.update("update ai_execution_attempt set status='SUCCEEDED',finished_at=current_timestamp where id=? and status='STARTED'",
                    context.claim().attemptId());
            });
        } catch (AiExecutionClaimLostException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            LoggerFactory.getLogger(ReferenceAudioPreparation.class).warn("Audio preparation failed for execution {}", task.id, exception);
            String message = exception instanceof BusinessException ? exception.getMessage() : "参考音频准备失败，请重试。";
            transactions.executeWithoutResult(ignored -> {
                lockDomain(context, domain);
                claims.markFailed(task.id, context.claim().attemptId(), context.claim().claimToken(),
                    "AUDIO_PREPARE_FAILED", message, AiExecutionRetryPolicy.none(), LocalDateTime.now());
                if ("AI_VIDEO_TASK".equals(task.businessType)) {
                    jdbc.update("""
                        update ai_video_task set status='FAILED',external_status='AUDIO_PREPARE_FAILED',error_message=?,
                          completed_at=current_timestamp,updated_at=current_timestamp where id=?
                        """, message, task.businessId);
                }
                var reservation = reservations.selectByExecutionId(task.id);
                if (reservation != null && "RESERVED".equals(reservation.status)) {
                    executions.updateSettlementSummary(settlements.release(reservation.id,
                        "reference-audio:" + task.id + ":" + task.executionVersion + ":pre-call"));
                }
            });
        }
    }

    private void lockDomain(AiExecutionContext context, Domain domain) {
        var task = context.task();
        if (jdbc.queryForList("select id from " + domain.table + " where id=? and tenant_id=? and execution_id=? for update",
            Long.class, task.businessId, task.tenantId, task.id).isEmpty()) throw new AiExecutionClaimLostException(task.id);
    }

    private ObjectNode read(String value) {
        try { return (ObjectNode) json.readTree(value); }
        catch (Exception exception) { throw new IllegalStateException("Invalid audio preparation snapshot", exception); }
    }

    private record Domain(String table, String snapshot, String nextPhase) {}
}
