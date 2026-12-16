package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.project.ProjectMediaReferenceGuard;
import com.antshorttv.rbac.ProjectPermissionGuard;
import jakarta.validation.constraints.NotNull;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VideoContinuationSettingsService {
    private final JdbcTemplate jdbc;
    private final VideoContinuationSourceService sources;
    private final ProjectPermissionGuard permissions;
    private final boolean enabled;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private ContinuationTailAssets tailAssets;
    @org.springframework.beans.factory.annotation.Autowired private ProjectMediaReferenceGuard mediaReferences;

    VideoContinuationSettingsService(JdbcTemplate jdbc, VideoContinuationSourceService sources,
        ProjectPermissionGuard permissions,
        @org.springframework.beans.factory.annotation.Value("${ai.video-continuation.enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.sources = sources;
        this.permissions = permissions;
        this.enabled = enabled;
    }

    @Transactional
    public Settings save(Long tenantId, Long projectId, Long storyboardId, Settings settings) {
        permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        if (settings == null || settings.enabled() == null || settings.keepAudio() == null
            || (settings.enabled() && settings.sourceResultId() == null))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Invalid continuation settings.");
        requireStoryboard(tenantId, projectId, storyboardId, true);
        if (settings.enabled() && !enabled)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Video continuation is disabled.");
        if (settings.enabled()) {
            var source = sources.require(tenantId, projectId, storyboardId, settings.sourceResultId());
            if (mediaReferences != null) mediaReferences.requireAvailable(source.storageKey());
        }
        var saved = settings.enabled() ? settings : new Settings(false, null, false);
        jdbc.update("""
            insert into video_continuation_settings
                (tenant_id,project_id,storyboard_id,enabled,source_result_id,keep_audio,updated_at)
            values (?,?,?,?,?,?,now())
            on duplicate key update enabled=values(enabled),source_result_id=values(source_result_id),
                keep_audio=values(keep_audio),updated_at=values(updated_at)
            """, tenantId, projectId, storyboardId, saved.enabled(), saved.sourceResultId(), saved.keepAudio());
        if(tailAssets!=null) tailAssets.reserve(tenantId,projectId,storyboardId,saved);
        return saved;
    }

    @Transactional(readOnly = true)
    public Settings get(Long tenantId, Long projectId, Long storyboardId) {
        permissions.require(tenantId, projectId, "STORYBOARD:VIEW");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        requireStoryboard(tenantId, projectId, storyboardId, false);
        var rows = jdbc.query("""
            select enabled,source_result_id,keep_audio from video_continuation_settings
            where tenant_id=? and project_id=? and storyboard_id=?
            """, (rs, index) -> new Settings(rs.getBoolean("enabled"),
                rs.getObject("source_result_id", Long.class), rs.getBoolean("keep_audio")),
            tenantId, projectId, storyboardId);
        return rows.isEmpty() ? new Settings(false, null, false) : rows.get(0);
    }

    private void requireStoryboard(Long tenantId, Long projectId, Long storyboardId, boolean lock) {
        var rows = jdbc.queryForList("""
            select id from storyboard where tenant_id=? and project_id=? and id=? and deleted_at is null
            """ + (lock ? " for update" : ""), tenantId, projectId, storyboardId);
        if (rows.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND, "Storyboard is unavailable.");
    }

    boolean available() { return enabled; }

    public record Settings(@NotNull Boolean enabled, Long sourceResultId, @NotNull Boolean keepAudio) {}
}
