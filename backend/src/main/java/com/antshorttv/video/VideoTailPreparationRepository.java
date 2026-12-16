package com.antshorttv.video;

import com.antshorttv.project.ProjectProductionAdmission;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class VideoTailPreparationRepository {
    private final JdbcTemplate jdbc;

    VideoTailPreparationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    java.util.List<Long> available(LocalDateTime now) {
        return jdbc.query("""
            select w.id from video_tail_preparation w join project p on p.id=w.project_id and p.tenant_id=w.tenant_id
            where w.status in ('PENDING','PROBING') and p.status<>'ARCHIVED' and p.deleted_at is null
                and (w.lease_until is null or w.lease_until<=?) order by w.created_at,w.id limit 4
            """, (rs, index) -> rs.getLong("id"), now);
    }

    boolean fail(long id, String token, LocalDateTime now) {
        return jdbc.update("""
            update video_tail_preparation set status='FAILED',error_message='Source preparation failed',
                claim_token=null,lease_until=null,updated_at=?
            where id=? and claim_token=? and lease_until>? and status='PROBING'
            """, now, id, token, now) == 1;
    }

    @Transactional
    public boolean retry(long tenantId, long projectId, long storyboardId, long id, LocalDateTime now) {
        ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
        return jdbc.update("""
            update video_tail_preparation set status='PENDING',error_message=null,updated_at=?
            where tenant_id=? and project_id=? and storyboard_id=? and id=? and status='FAILED'
            """, now, tenantId, projectId, storyboardId, id) == 1;
    }

    @Transactional
    public boolean claim(long id, String token, LocalDateTime now) {
        if (token == null || token.isBlank()) throw new IllegalArgumentException("Invalid preparation claim");
        var scopes = jdbc.query("select tenant_id,project_id from video_tail_preparation where id=?",
            (rs, index) -> new long[]{rs.getLong(1), rs.getLong(2)}, id);
        if (scopes.isEmpty()) return false;
        var scope = scopes.get(0);
        if (!ProjectProductionAdmission.lockAndCheckWritable(jdbc, scope[0], scope[1])) return false;
        return jdbc.update("""
            update video_tail_preparation set status='PROBING',claim_token=?,lease_until=?,updated_at=?
            where id=? and status in ('PENDING','PROBING') and (lease_until is null or lease_until<=?)
            """, token, now.plusMinutes(10), now, id, now) == 1;
    }

    Work owned(long id, String token, LocalDateTime now) {
        var rows = jdbc.query("""
            select tenant_id,project_id,storyboard_id,source_result_id,keep_audio,created_by
            from video_tail_preparation where id=? and claim_token=? and lease_until>? and status='PROBING'
            """, (rs, index) -> new Work(id, rs.getLong("tenant_id"), rs.getLong("project_id"),
                rs.getLong("storyboard_id"), rs.getLong("source_result_id"), rs.getBoolean("keep_audio"),
                rs.getLong("created_by")), id, token, now);
        return rows.isEmpty() ? null : rows.get(0);
    }

    boolean bind(long id, String token, long clipId, LocalDateTime now) {
        return jdbc.update("""
            update video_tail_preparation set status='PREPARED',clip_id=?,claim_token=null,lease_until=null,updated_at=?
            where id=? and claim_token=? and lease_until>? and status='PROBING'
                and exists (select 1 from video_tail_clip c where c.id=?
                    and c.tenant_id=video_tail_preparation.tenant_id
                    and c.project_id=video_tail_preparation.project_id
                    and c.source_result_id=video_tail_preparation.source_result_id
                    and c.keep_audio=video_tail_preparation.keep_audio)
            """, clipId, now, id, token, now, clipId) == 1;
    }

    record Work(long id, long tenantId, long projectId, long storyboardId, long sourceResultId,
        boolean keepAudio, long createdBy) {}

    @Transactional
    public long enqueue(long tenantId, long projectId, long storyboardId, long sourceResultId,
        boolean keepAudio, long createdBy, LocalDateTime now) {
        if (tenantId <= 0 || projectId <= 0 || storyboardId <= 0 || sourceResultId <= 0 || createdBy <= 0)
            throw new IllegalArgumentException("Invalid preparation identity");
        ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
        jdbc.update("""
            insert into video_tail_preparation (tenant_id,project_id,storyboard_id,source_result_id,
                keep_audio,status,created_by,created_at,updated_at)
            values (?,?,?,?,?,'PENDING',?,?,?) on duplicate key update id=id
            """, tenantId, projectId, storyboardId, sourceResultId, keepAudio, createdBy, now, now);
        return jdbc.queryForObject("""
            select id from video_tail_preparation where tenant_id=? and project_id=? and storyboard_id=?
                and source_result_id=? and keep_audio=?
            """, Long.class, tenantId, projectId, storyboardId, sourceResultId, keepAudio);
    }

    Status find(long tenantId, long projectId, long storyboardId, long sourceResultId, boolean keepAudio) {
        var ids = jdbc.query("""
            select id from video_tail_preparation where tenant_id=? and project_id=? and storyboard_id=?
                and source_result_id=? and keep_audio=?
            """, (rs, index) -> rs.getLong("id"), tenantId, projectId, storyboardId, sourceResultId, keepAudio);
        return ids.isEmpty() ? null : status(tenantId, projectId, storyboardId, ids.get(0));
    }

    Status status(long tenantId, long projectId, long storyboardId, long id) {
        var rows = jdbc.query("""
            select id,source_result_id,keep_audio,status,clip_id,error_message from video_tail_preparation
            where tenant_id=? and project_id=? and storyboard_id=? and id=?
            """, (rs, index) -> new Status(rs.getLong("id"), rs.getLong("source_result_id"),
                rs.getBoolean("keep_audio"), rs.getString("status"), rs.getObject("clip_id", Long.class),
                rs.getString("error_message")), tenantId, projectId, storyboardId, id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    record Status(long id, long sourceResultId, boolean keepAudio, String status, Long clipId, String errorMessage) {}
}
