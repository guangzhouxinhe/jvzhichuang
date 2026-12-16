package com.antshorttv.video;

import com.antshorttv.project.ProjectProductionAdmission;
import java.time.Duration;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class VideoTailClipRepository {
    private final JdbcTemplate jdbc;

    VideoTailClipRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Status status(long tenantId, long projectId, long id) {
        var rows = jdbc.query("""
            select id,source_result_id,keep_audio,status,material_id,error_message from video_tail_clip
            where tenant_id=? and project_id=? and id=?
            """, (rs, index) -> new Status(rs.getLong("id"), rs.getLong("source_result_id"),
                rs.getBoolean("keep_audio"), rs.getString("status"), rs.getObject("material_id", Long.class),
                rs.getString("error_message")), tenantId, projectId, id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    Ready readyFor(long tenantId, long projectId, long storyboardId, long sourceResultId, boolean keepAudio) {
        var rows = jdbc.query("""
            select c.id,c.material_id,c.source_result_id,c.object_key,c.keep_audio
            from video_tail_preparation p join video_tail_clip c on c.id=p.clip_id
                and c.tenant_id=p.tenant_id and c.project_id=p.project_id
                and c.source_result_id=p.source_result_id and c.keep_audio=p.keep_audio
            join material m on m.id=c.material_id and m.tenant_id=c.tenant_id and m.project_id=c.project_id
                and m.status='ACTIVE' and m.deleted_at is null and m.material_type='VIDEO' and m.storage_path=c.object_key
            where p.tenant_id=? and p.project_id=? and p.storyboard_id=? and p.source_result_id=?
                and p.keep_audio=? and p.status='PREPARED' and c.status='READY'
            """, (rs, index) -> new Ready(rs.getLong("id"), rs.getLong("material_id"),
                rs.getLong("source_result_id"), rs.getString("object_key"), rs.getBoolean("keep_audio")),
            tenantId, projectId, storyboardId, sourceResultId, keepAudio);
        return rows.isEmpty() ? null : rows.get(0);
    }

    record Ready(long clipId, long materialId, long sourceResultId, String objectKey, boolean keepAudio) {}

    String preview(long tenantId, long projectId, long id) {
        var rows = jdbc.query("""
            select c.object_key from video_tail_clip c join material m
                on m.id=c.material_id and m.tenant_id=c.tenant_id and m.project_id=c.project_id
                and m.storage_path=c.object_key and m.status='ACTIVE' and m.deleted_at is null and m.material_type='VIDEO'
            where c.tenant_id=? and c.project_id=? and c.id=? and c.status='READY'
            """, (rs, index) -> rs.getString("object_key"), tenantId, projectId, id);
        if (rows.isEmpty() || rows.get(0) == null) return null;
        String key = new com.antshorttv.storage.ObjectStorageKeyFactory().objectKey(rows.get(0));
        if (!key.startsWith("materials/" + tenantId + "/" + projectId + "/video-clips/")) return null;
        return "/" + key;
    }

    record Status(long id, long sourceResultId, boolean keepAudio, String status, Long materialId, String errorMessage) {}

    java.util.List<Long> available(LocalDateTime now, int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid clip batch size");
        return jdbc.query("""
            select c.id from video_tail_clip c
            where c.status in ('PENDING','CUTTING','UPLOADED','COPYING')
                and (c.lease_until is null or c.lease_until<=?)
                and ((c.status in ('UPLOADED','COPYING') and c.staging_key is not null) or exists (
                    select 1 from project p where p.id=c.project_id and p.tenant_id=c.tenant_id
                        and p.status<>'ARCHIVED' and p.deleted_at is null))
            order by c.created_at,c.id limit ?
            """, (rs, index) -> rs.getLong("id"), now, limit);
    }

    Work owned(long id, String token, LocalDateTime now) {
        var rows = jdbc.query("""
            select * from video_tail_clip where id=? and claim_token=? and lease_until>?
                and status in ('CUTTING','UPLOADED','COPYING')
            """, (rs, index) -> new Work(id,
                new VideoTailClipSpec(rs.getLong("tenant_id"), rs.getLong("project_id"),
                    rs.getLong("source_result_id"), rs.getString("source_fingerprint"),
                    rs.getBigDecimal("start_seconds"), rs.getBigDecimal("end_seconds"), rs.getBoolean("keep_audio")),
                rs.getString("source_key"), rs.getTimestamp("created_at").toLocalDateTime().toLocalDate(),
                rs.getString("staging_key") == null ? null : new com.antshorttv.storage.StoredObject(
                    rs.getString("staging_key"), rs.getLong("file_size"), "video/mp4",
                    rs.getString("staging_etag"), rs.getString("storage_class"))), id, token, now);
        return rows.isEmpty() ? null : rows.get(0);
    }

    record Work(long id, VideoTailClipSpec spec, String sourceKey, java.time.LocalDate createdDate,
        com.antshorttv.storage.StoredObject staged) {}

    long prepare(VideoTailClipSpec spec, String sourceKey, Long createdBy, LocalDateTime now) {
        if (createdBy == null || createdBy <= 0) throw new IllegalArgumentException("Invalid clip creator");
        new com.antshorttv.storage.ObjectStorageKeyFactory().objectKey(sourceKey);
        if (!sourceKey.startsWith("materials/" + spec.tenantId() + "/" + spec.projectId() + "/"))
            throw new IllegalArgumentException("Invalid clip source scope");
        jdbc.update("""
            insert into video_tail_clip (tenant_id,project_id,source_result_id,source_fingerprint,
                source_key,cache_key,start_seconds,end_seconds,keep_audio,recipe_version,status,created_by,created_at,updated_at)
            values (?,?,?,?,?,?,?,?,?,'tail2s-v1','PENDING',?,?,?)
            on duplicate key update id=id
            """, spec.tenantId(), spec.projectId(), spec.sourceResultId(), spec.sourceFingerprint(),
            sourceKey, spec.cacheKey(), spec.startSeconds(), spec.endSeconds(), spec.keepAudio(), createdBy, now, now);
        var row = jdbc.queryForMap("""
            select id,source_key from video_tail_clip where tenant_id=? and project_id=? and cache_key=?
            """, spec.tenantId(), spec.projectId(), spec.cacheKey());
        if (!sourceKey.equals(row.get("source_key"))) throw new IllegalArgumentException("Clip source identity changed");
        return ((Number) row.get("id")).longValue();
    }

    @Transactional
    public boolean claim(long id, String token, LocalDateTime now, Duration lease) {
        if (token == null || token.isBlank() || lease == null || lease.isNegative() || lease.isZero()) {
            throw new IllegalArgumentException("Invalid tail clip lease");
        }
        boolean writable = lockClipProject(id);
        return jdbc.update("""
            update video_tail_clip set claim_token=?,lease_until=?,updated_at=?,
                status=case when status='PENDING' then 'CUTTING' else status end
            where id=? and status in ('PENDING','CUTTING','UPLOADED','COPYING')
                and (lease_until is null or lease_until<=?)
                and (? or (status in ('UPLOADED','COPYING') and staging_key is not null))
            """, token, now.plus(lease), now, id, now, writable) == 1;
    }

    @Transactional
    public boolean resetMissingUpload(long id, String token, LocalDateTime now) {
        if (!lockClipProject(id)) return false;
        return jdbc.update("""
            update video_tail_clip set staging_key=null,staging_etag=null,status='CUTTING',updated_at=?
            where id=? and claim_token=? and lease_until>? and status in ('UPLOADED','COPYING')
            """, now, id, token, now) == 1;
    }

    private boolean lockClipProject(long id) {
        var scopes = jdbc.query("select tenant_id,project_id from video_tail_clip where id=?",
            (rs, index) -> new long[]{rs.getLong(1), rs.getLong(2)}, id);
        if (scopes.isEmpty()) return false;
        var scope = scopes.get(0);
        return ProjectProductionAdmission.lockAndCheckWritable(jdbc, scope[0], scope[1]);
    }

    boolean renew(long id, String token, LocalDateTime now, Duration lease) {
        if (token == null || token.isBlank() || lease == null || lease.isNegative() || lease.isZero())
            throw new IllegalArgumentException("Invalid tail clip lease");
        return jdbc.update("""
            update video_tail_clip set lease_until=?,updated_at=?
            where id=? and claim_token=? and lease_until>?
                and status in ('CUTTING','UPLOADED','COPYING')
            """, now.plus(lease), now, id, token, now) == 1;
    }

    boolean fail(long id, String token, String message, LocalDateTime now) {
        String error = message == null ? "Clip preparation failed" : message.substring(0, Math.min(1000, message.length()));
        return jdbc.update("""
            update video_tail_clip set status='FAILED',error_message=?,claim_token=null,lease_until=null,updated_at=?
            where id=? and claim_token=? and lease_until>? and status in ('CUTTING','UPLOADED','COPYING')
            """, error, now, id, token, now) == 1;
    }

    boolean uploaded(long id, String token, com.antshorttv.storage.StoredObject staged,
        String hash, VideoTailClipProcessor.MediaInfo media, LocalDateTime now) {
        if (staged == null || staged.size() <= 0 || !"video/mp4".equals(staged.contentType())
            || staged.eTag() == null || staged.eTag().isBlank() || hash == null || !hash.matches("[a-f0-9]{64}")
            || media == null || media.width() <= 0 || media.height() <= 0 || media.durationSeconds() == null
            || media.durationSeconds().compareTo(new java.math.BigDecimal("2")) < 0
            || media.durationSeconds().compareTo(new java.math.BigDecimal("2.05")) > 0) {
            throw new IllegalArgumentException("Invalid uploaded clip checkpoint");
        }
        frameRate(media.frameRate());
        var rows = jdbc.queryForList("select tenant_id,project_id,created_at,keep_audio from video_tail_clip where id=?", id);
        if (rows.isEmpty()) return false;
        var row = rows.get(0);
        String expected = new com.antshorttv.storage.ObjectStorageKeyFactory().verifiedUploadOriginal(
            ((Number) row.get("tenant_id")).longValue(), ((Number) row.get("project_id")).longValue(),
            "clip-" + id + "-v1", ((java.sql.Timestamp) row.get("created_at")).toLocalDateTime().toLocalDate(), "mp4");
        if (!expected.equals(staged.key()) || (media.hasAudio() && !Boolean.TRUE.equals(row.get("keep_audio")))) {
            throw new IllegalArgumentException("Staged clip does not match its owner or audio policy");
        }
        return jdbc.update("""
            update video_tail_clip set status='UPLOADED',staging_key=?,staging_etag=?,storage_class=?,
                content_hash=?,file_size=?,width=?,height=?,fps=?,duration_seconds=?,updated_at=?
            where id=? and claim_token=? and lease_until>? and status='CUTTING'
            """, staged.key(), staged.eTag(), staged.storageClass(), hash, staged.size(), media.width(),
            media.height(), media.frameRate(), media.durationSeconds(), now, id, token, now) == 1;
    }

    @Transactional
    public boolean retry(long tenantId, long projectId, long id, LocalDateTime now) {
        var scoped = jdbc.queryForList("select id from video_tail_clip where id=? and tenant_id=? and project_id=? and status='FAILED'",
            Long.class, id, tenantId, projectId);
        if (scoped.isEmpty()) return false;
        ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
        return jdbc.update("""
            update video_tail_clip set status=case when staging_key is null then 'PENDING' else 'UPLOADED' end,
                error_message=null,claim_token=null,lease_until=null,updated_at=?
            where id=? and tenant_id=? and project_id=? and status='FAILED'
            """, now, id, tenantId, projectId) == 1;
    }

    @Transactional
    public Long complete(long id, String token, com.antshorttv.storage.StoredObject copied,
        LocalDateTime now) {
        var rows = jdbc.queryForList("select * from video_tail_clip where id=? for update", id);
        if (rows.isEmpty()) return null;
        var row = rows.get(0);
        Long createdBy = ((Number) row.get("created_by")).longValue();
        long tenantId = ((Number) row.get("tenant_id")).longValue();
        long projectId = ((Number) row.get("project_id")).longValue();
        var created = ((java.sql.Timestamp) row.get("created_at")).toLocalDateTime().toLocalDate();
        String expected = new com.antshorttv.storage.ObjectStorageKeyFactory()
            .projectOriginal(tenantId, projectId, "video-clips", id, "v1", created, "mp4");
        if (copied == null || !expected.equals(copied.key()) || !"video/mp4".equals(copied.contentType())
            || copied.size() <= 0 || copied.eTag() == null || copied.eTag().isBlank()) {
            throw new IllegalArgumentException("Invalid copied clip object");
        }
        if ("READY".equals(row.get("status"))) return ((Number) row.get("material_id")).longValue();
        if (!("UPLOADED".equals(row.get("status")) || "COPYING".equals(row.get("status")))
            || !java.util.Objects.equals(token, row.get("claim_token")) || row.get("lease_until") == null
            || !((java.sql.Timestamp) row.get("lease_until")).toLocalDateTime().isAfter(now)) return null;
        if (((Number) row.get("file_size")).longValue() != copied.size()
            || !java.util.Objects.equals(row.get("storage_class"), copied.storageClass())
            || createdBy == null || createdBy <= 0) throw new IllegalArgumentException("Copied clip metadata mismatch");
        var fps = frameRate((String) row.get("fps"));
        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        final var frameRate = fps;
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                insert into material (tenant_id,project_id,material_type,source_type,source_result_id,name,
                    url,storage_path,mime_type,file_size,width,height,duration_seconds,format,fps,status,
                    created_by,created_at,updated_at)
                values (?,?,'VIDEO','VIDEO_TAIL_CLIP',?,?,?,?,'video/mp4',?,?,?,?,'mp4',?,'ACTIVE',?,?,?)
                """, java.sql.Statement.RETURN_GENERATED_KEYS);
            Object[] values = {tenantId, projectId, row.get("source_result_id"), "Tail 2s - " + id,
                "/" + expected, expected, copied.size(), row.get("width"), row.get("height"),
                row.get("duration_seconds"), frameRate, createdBy, now, now};
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            return statement;
        }, key);
        Long materialId = java.util.Objects.requireNonNull(key.getKey()).longValue();
        jdbc.update("""
            update video_tail_clip set status='READY',material_id=?,object_key=?,claim_token=null,
                lease_until=null,error_message=null,updated_at=? where id=?
            """, materialId, expected, now, id);
        return materialId;
    }

    private java.math.BigDecimal frameRate(String value) {
        try {
            String[] parts = value.split("/", -1);
            if (parts.length > 2) throw new IllegalArgumentException("Invalid frame rate");
            var rate = new java.math.BigDecimal(parts[0]);
            if (parts.length == 2) rate = rate.divide(new java.math.BigDecimal(parts[1]), 3, java.math.RoundingMode.HALF_UP);
            if (rate.signum() <= 0 || rate.compareTo(new java.math.BigDecimal("240")) > 0)
                throw new IllegalArgumentException("Invalid frame rate");
            return rate;
        } catch (ArithmeticException | NullPointerException exception) {
            throw new IllegalArgumentException("Invalid frame rate", exception);
        }
    }
}
