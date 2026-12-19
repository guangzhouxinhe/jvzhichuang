package com.antshorttv.script;

import java.time.LocalDateTime;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ScriptSettlementReviewScheduler {
    private final JdbcTemplate jdbc;
    private final ScriptSettlementReviewService review;
    private final LocalDateTime cutoff;
    private long cursor;

    public ScriptSettlementReviewScheduler(JdbcTemplate jdbc, ScriptSettlementReviewService review,
        @Value("${ai.script-analysis.settlement-review.auto-created-from:}") String cutoff) {
        this.jdbc = jdbc;
        this.review = review;
        this.cutoff = cutoff.isBlank() ? null : LocalDateTime.parse(cutoff);
    }

    @Scheduled(fixedDelayString = "${ai.script-analysis.settlement-review.delay-ms:60000}")
    public void scan() {
        if (cutoff == null) return;
        var candidates = jdbc.query("""
            select r.id,r.tenant_id,t.id task_id,e.id execution_id
              from ai_point_reservation r
              join ai_execution_task e on e.id=r.execution_id and e.tenant_id=r.tenant_id
              join script_analysis_task t on t.id=e.business_id and t.tenant_id=e.tenant_id and t.execution_id=e.id
             where r.id>? and r.created_at>=? and r.status='SETTLEMENT_REVIEW_REQUIRED'
               and e.scene='script_analysis' and e.business_type='SCRIPT_ANALYSIS_TASK'
               and e.status in ('SUCCEEDED','FAILED','TIMED_OUT','CANCELED')
             order by r.id limit 50
            """, (rs, i) -> new Candidate(rs.getLong("id"), rs.getLong("tenant_id"),
                rs.getLong("task_id"), rs.getLong("execution_id")), cursor, cutoff);
        for (Candidate candidate : candidates) {
            try {
                review.autoReview(candidate.tenant(), candidate.task(), candidate.execution(), cutoff);
            } catch (RuntimeException error) {
                LoggerFactory.getLogger(getClass()).warn("Script settlement review failed for execution {}", candidate.execution(), error);
            }
        }
        cursor = candidates.size() < 50 ? 0 : candidates.get(candidates.size() - 1).id();
    }

    private record Candidate(long id, long tenant, long task, long execution) {}
}
