package com.antshorttv.ai;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** A committed pre-submit guard survives uncertain transport and worker/process retries. */
@Repository
@org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
public class AsyncImageTaskStore {
    private final JdbcTemplate jdbc;
    public AsyncImageTaskStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public boolean begin(Long executionId, Long attemptId, Snapshot snapshot) {
        try {
            jdbc.update("""
                insert into ai_async_image_task
                (execution_id,attempt_id,status,origin,key_cipher,model_id,provider_id,provider_code,
                 model_code,source_bucket,source_region,source_prefix)
                values (?,?,'SUBMITTING',?,?,?,?,?,?,?,?,?)
                """, executionId, attemptId, snapshot.origin(), snapshot.keyCipher(), snapshot.modelId(),
                snapshot.providerId(), snapshot.providerCode(), snapshot.modelCode(), snapshot.bucket(),
                snapshot.region(), snapshot.prefix());
            return true;
        } catch (DuplicateKeyException alreadySubmitted) { return false; }
    }

    public State find(Long executionId) {
        return jdbc.query("select * from ai_async_image_task where execution_id=?", (rs, row) -> state(rs), executionId)
            .stream().findFirst().orElse(null);
    }

    public boolean generationTimedOut(Long executionId) {
        return remainingGenerationSeconds(executionId) <= 0;
    }

    public int remainingGenerationSeconds(Long executionId) {
        return jdbc.queryForObject("select ? - timestampdiff(SECOND,created_at,current_timestamp) from ai_async_image_task where execution_id=?",
            Integer.class, ImageGenerationTimeout.SECONDS, executionId);
    }

    public void accept(Long executionId, String taskId, Instant expiry, Instant nextPoll) {
        jdbc.update("""
            update ai_async_image_task set status='PROCESSING',task_id=?,expires_at=?,next_poll_at=?,updated_at=current_timestamp
            where execution_id=? and status='SUBMITTING'
            """, taskId, Timestamp.from(expiry), Timestamp.from(nextPoll), executionId);
    }

    public void defer(Long executionId, Instant nextPoll) {
        jdbc.update("update ai_async_image_task set next_poll_at=least(?,timestampadd(SECOND,180,created_at)),updated_at=current_timestamp where execution_id=? and status='PROCESSING'",
            Timestamp.from(nextPoll), executionId);
    }

    public void complete(Long executionId, String resultJson) {
        // Preserve the first verified result list even if a poll is replayed after a lease loss.
        jdbc.update("update ai_async_image_task set status='COMPLETED',result_json=?,updated_at=current_timestamp where execution_id=? and status='PROCESSING'",
            resultJson, executionId);
    }

    public void fail(Long executionId, String error) {
        jdbc.update("update ai_async_image_task set status='FAILED',error_message=?,updated_at=current_timestamp where execution_id=? and status in ('SUBMITTING','PROCESSING')",
            error.substring(0, Math.min(error.length(), 1000)), executionId);
        var state=find(executionId);
        if(state!=null && state.callLogId()!=null)
            jdbc.update("update ai_call_log set status='FAILED',business_outcome='FAILED',error_message=? where id=? and execution_id=?",
                error.substring(0,Math.min(error.length(),1000)),state.callLogId(),executionId);
    }

    public void attachLog(Long executionId, Long logId) {
        jdbc.update("update ai_async_image_task set call_log_id=? where execution_id=? and call_log_id is null", logId, executionId);
    }

    public void correlate(Long executionId) {
        var state=find(executionId);
        if(state==null || state.callLogId()==null) return;
        jdbc.update("""
            update ai_execution_attempt set provider_contacted=true,provider_contacted_at=current_timestamp,
                provider_id=?,model_id=?,provider_request_id=?,external_task_id=?,ai_call_log_id=?,
                transport_outcome=?,business_outcome=? where id=? and execution_id=?
            """,state.snapshot().providerId(),state.snapshot().modelId(),state.taskId(),state.taskId(),state.callLogId(),
            state.taskId()==null?"UNKNOWN":"SUCCEEDED","COMPLETED".equals(state.status())?"SUCCEEDED":"PENDING",state.attemptId(),executionId);
        jdbc.update("""
            update ai_call_log set external_task_id=?,provider_request_id=?,transport_outcome=?,business_outcome=?,
                status=?,response_summary=? where id=? and execution_id=? and attempt_id=?
            """,state.taskId(),state.taskId(),state.taskId()==null?"UNKNOWN":"SUCCEEDED",
            "COMPLETED".equals(state.status())?"SUCCEEDED":"PENDING",
            "COMPLETED".equals(state.status())?"SUCCESS":"ACCEPTED",
            "async status="+state.status(),state.callLogId(),executionId,state.attemptId());
    }

    private State state(ResultSet rs) throws SQLException {
        return new State(rs.getLong("execution_id"), rs.getLong("attempt_id"), rs.getString("status"),
            new Snapshot(rs.getString("origin"), rs.getString("key_cipher"), rs.getLong("model_id"),
                rs.getLong("provider_id"), rs.getString("provider_code"), rs.getString("model_code"),
                rs.getString("source_bucket"), rs.getString("source_region"), rs.getString("source_prefix")),
            rs.getString("task_id"), instant(rs, "expires_at"), instant(rs, "next_poll_at"),
            rs.getString("result_json"), rs.getObject("call_log_id", Long.class), rs.getString("error_message"));
    }
    private Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    public record Snapshot(String origin, String keyCipher, Long modelId, Long providerId, String providerCode,
                           String modelCode, String bucket, String region, String prefix) {
        public AsyncImageSource source() { return new AsyncImageSource(bucket, region, prefix); }
        @Override public String toString() { return "AsyncImageSnapshot[modelId=" + modelId + ", providerId=" + providerId + "]"; }
    }
    public record State(Long executionId, Long attemptId, String status, Snapshot snapshot, String taskId,
                        Instant expiresAt, Instant nextPollAt, String resultJson, Long callLogId, String error) {}
}
