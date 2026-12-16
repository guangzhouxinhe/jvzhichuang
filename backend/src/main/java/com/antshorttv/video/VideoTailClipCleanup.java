package com.antshorttv.video;

import com.antshorttv.storage.ObjectStorageKeyFactory;
import com.antshorttv.storage.ObjectStorageService;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class VideoTailClipCleanup {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(VideoTailClipCleanup.class);
    private final JdbcTemplate jdbc;
    private final ObjectStorageService storage;
    private final TransactionTemplate transactions;
    private final boolean enabled;

    VideoTailClipCleanup(JdbcTemplate jdbc, ObjectStorageService storage, TransactionTemplate transactions,
        @Value("${ai.video-continuation.enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.transactions = transactions;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${ai.video-continuation.cleanup-delay-ms:3600000}",
        initialDelayString = "${ai.video-continuation.cleanup-delay-ms:3600000}")
    public void tick() {
        if (!enabled) return;
        var now = LocalDateTime.now(ZoneOffset.UTC);
        var ids = jdbc.query("""
            select id from video_tail_clip where staging_key is not null
                and (lease_until is null or lease_until<=?)
                and (cleanup_retry_at is null or cleanup_retry_at<=?)
                and ((status='READY' and material_id is not null and object_key is not null)
                    or (status='FAILED' and updated_at<=?))
                order by coalesce(cleanup_retry_at, created_at), id limit 20
            """, (rs, index) -> rs.getLong(1), now, now, now.minusDays(7));
        for (long id : ids) {
            if (Thread.currentThread().isInterrupted()) return;
            try { clean(id, now); }
            catch (Exception exception) { log.warn("Tail clip {} staging cleanup failed ({})", id, exception.getClass().getSimpleName()); }
        }
    }

    boolean clean(long id, LocalDateTime now) {
        return Boolean.TRUE.equals(transactions.execute(transaction -> {
            var rows = jdbc.queryForList("select * from video_tail_clip where id=? for update", id);
            if (rows.isEmpty()) return false;
            var row = rows.get(0);
            if (row.get("staging_key") == null) return false;
            var retryAt = (java.sql.Timestamp) row.get("cleanup_retry_at");
            if (retryAt != null && retryAt.toLocalDateTime().isAfter(now)) return false;
            var lease = (java.sql.Timestamp) row.get("lease_until");
            if (lease != null && lease.toLocalDateTime().isAfter(now)) return false;
            boolean ready = "READY".equals(row.get("status")) && row.get("material_id") != null && row.get("object_key") != null;
            boolean expired = "FAILED".equals(row.get("status"))
                && !((java.sql.Timestamp) row.get("updated_at")).toLocalDateTime().isAfter(now.minusDays(7));
            if (!ready && !expired) return false;
            String expected = new ObjectStorageKeyFactory().verifiedUploadOriginal(
                ((Number) row.get("tenant_id")).longValue(), ((Number) row.get("project_id")).longValue(),
                "clip-" + id + "-v1", ((java.sql.Timestamp) row.get("created_at")).toLocalDateTime().toLocalDate(), "mp4");
            try {
                if (!expected.equals(row.get("staging_key"))) throw new IllegalStateException("Invalid staging cleanup scope");
                // Hold the row lock through deletion so retry cannot recreate this same immutable staging key.
                storage.delete(expected);
            } catch (RuntimeException failure) {
                jdbc.update("update video_tail_clip set cleanup_retry_at=? where id=?",
                    LocalDateTime.now(ZoneOffset.UTC).plusHours(2), id);
                log.warn("Tail clip {} staging cleanup deferred ({})", id, failure.getClass().getSimpleName());
                return false;
            }
            jdbc.update("update video_tail_clip set staging_key=null,staging_etag=null,cleanup_retry_at=null where id=?", id);
            return true;
        }));
    }
}
