package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.storage.ObjectStorageKeyFactory;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class VideoContinuationSourceService {
    private final JdbcTemplate jdbc;
    private final ObjectStorageKeyFactory keys;

    VideoContinuationSourceService(JdbcTemplate jdbc, ObjectStorageKeyFactory keys) {
        this.jdbc = jdbc;
        this.keys = keys;
    }

    List<Source> options(Long tenantId, Long projectId, Long storyboardId) {
        var current = jdbc.queryForList("""
            select id from storyboard where id=? and tenant_id=? and project_id=? and deleted_at is null
            """, storyboardId, tenantId, projectId);
        if (current.isEmpty()) throw unavailable();
        var previous = jdbc.query("""
            select p.id from storyboard p join storyboard c
                on p.tenant_id=c.tenant_id and p.project_id=c.project_id and p.episode_no=c.episode_no
            where c.id=? and c.tenant_id=? and c.project_id=? and c.deleted_at is null
                and p.deleted_at is null and (p.shot_no<c.shot_no or (p.shot_no=c.shot_no and p.id<c.id))
            order by p.shot_no desc,p.id desc limit 1
            """, (rs, index) -> rs.getLong("id"), storyboardId, tenantId, projectId);
        if (previous.isEmpty()) return List.of();
        return results(tenantId, projectId, previous.get(0));
    }

    Source requireResult(Long tenantId, Long projectId, Long storyboardId, Long resultId) {
        return results(tenantId, projectId, storyboardId).stream()
            .filter(source -> source.resultId().equals(resultId)).findFirst().orElseThrow(this::unavailable);
    }

    private List<Source> results(Long tenantId, Long projectId, Long storyboardId) {
        return jdbc.query("""
            select r.id,r.storyboard_id,s.shot_no,r.storage_path,r.duration_seconds,
                case when s.current_video_result_id=r.id then true else false end as selected
            from ai_video_result r
            join ai_video_task t on t.id=r.task_id and t.tenant_id=r.tenant_id and t.project_id=r.project_id
                and t.storyboard_id=r.storyboard_id and t.deleted_at is null and t.status='SUCCEEDED'
            join storyboard s on s.id=r.storyboard_id and s.tenant_id=r.tenant_id
                and s.project_id=r.project_id and s.deleted_at is null
            where r.tenant_id=? and r.project_id=? and r.storyboard_id=? and r.status='ACTIVE'
            order by r.created_at desc,r.id desc
            """, (rs, index) -> new Source(rs.getLong("id"), rs.getLong("storyboard_id"),
                rs.getInt("shot_no"), normalizedKey(rs.getString("storage_path"), tenantId, projectId),
                rs.getBigDecimal("duration_seconds"), rs.getBoolean("selected")),
            tenantId, projectId, storyboardId).stream().filter(source -> source.storageKey() != null).toList();
    }

    Source require(Long tenantId, Long projectId, Long storyboardId, Long resultId) {
        return options(tenantId, projectId, storyboardId).stream()
            .filter(source -> source.resultId().equals(resultId)).findFirst().orElseThrow(this::unavailable);
    }

    private String normalizedKey(String path, Long tenantId, Long projectId) {
        if (path == null) return null;
        try {
            String key = keys.objectKey(path.startsWith("/") ? path.substring(1) : path);
            return key.startsWith("materials/" + tenantId + "/" + projectId + "/") ? key : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private BusinessException unavailable() {
        return new BusinessException(ErrorCode.NOT_FOUND, "Previous-shot video is unavailable.");
    }

    record Source(Long resultId, Long storyboardId, int shotNo, String storageKey,
        BigDecimal durationSeconds, boolean selected) {}
}
