package com.antshorttv.video;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class VideoContinuationRunScheduler {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(VideoContinuationRunScheduler.class);
    private final JdbcTemplate jdbc;
    private final VideoContinuationRunWorker worker;
    private final boolean enabled;
    private long cursor;

    VideoContinuationRunScheduler(JdbcTemplate jdbc, VideoContinuationRunWorker worker,
        @Value("${ai.video-continuation.enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.worker = worker;
        this.enabled = enabled;
    }

    @Scheduled(initialDelayString = "${ai.video-continuation.run-initial-delay-ms:5000}",
        fixedDelayString = "${ai.video-continuation.poll-delay-ms:5000}")
    public void tick() {
        if (!enabled) return;
        var ids = jdbc.queryForList("""
            select r.id from video_continuation_run r where r.active_slot=1 and r.id>%d
                and (r.status in ('PENDING','RUNNING','CANCELING') or (r.status='PAUSED' and exists (
                    select 1 from video_continuation_step s where s.run_id=r.id and s.status in ('SUBMITTED','SUBMIT_UNKNOWN')
                ))) order by r.id limit 32
            """.formatted(cursor), Long.class);
        if (ids.isEmpty()) { cursor = 0; return; }
        for (long id : ids) {
            if (Thread.currentThread().isInterrupted()) return;
            cursor = id;
            try {
                worker.process(id);
            } catch (Exception exception) {
                log.warn("Continuation run {} scheduling failed ({})", id, exception.getClass().getSimpleName());
            }
        }
    }
}
