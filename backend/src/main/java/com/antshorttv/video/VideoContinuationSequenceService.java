package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.ProjectPermissionGuard;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class VideoContinuationSequenceService {
    private final JdbcTemplate jdbc;
    private final VideoContinuationSourceService sources;
    private final ProjectPermissionGuard permissions;

    VideoContinuationSequenceService(JdbcTemplate jdbc, VideoContinuationSourceService sources, ProjectPermissionGuard permissions) {
        this.jdbc = jdbc; this.sources = sources; this.permissions = permissions;
    }

    record Choice(long storyboardId, boolean regenerate, boolean breakBefore, boolean keepAudio, Long sourceResultId) {}
    record Item(long storyboardId, Long predecessorStoryboardId, Long reusedResultId, Long sourceResultId,
        Long expectedSelectedResultId, boolean breakBefore, boolean keepAudio) {}
    private record Shot(long id, Long selectedResultId) {}

    @Transactional(readOnly = true)
    public List<Item> plan(long tenantId, long projectId, int episodeNo, List<Choice> choices) {
        permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:CREATE");
        permissions.require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        permissions.require(tenantId, projectId, "AI_SERVICE:USE");
        if (episodeNo <= 0 || choices == null || choices.isEmpty()) throw invalid();
        var selected = new HashMap<Long, Choice>();
        for (var choice : choices) {
            if (choice == null || choice.storyboardId() <= 0 || selected.put(choice.storyboardId(), choice) != null
                || (choice.breakBefore() && choice.sourceResultId() != null)) throw invalid();
        }
        var shots = jdbc.query("""
            select id,current_video_result_id from storyboard where tenant_id=? and project_id=? and episode_no=?
                and deleted_at is null order by shot_no,id
            """, (rs, index) -> new Shot(rs.getLong("id"), rs.getObject("current_video_result_id", Long.class)),
            tenantId, projectId, episodeNo);
        if (!shots.stream().map(Shot::id).toList().containsAll(selected.keySet())) throw invalid();
        var planned = new HashMap<Long, Item>();
        var result = new ArrayList<Item>();
        Long predecessor = null;
        for (var shot : shots) {
            var choice = selected.get(shot.id());
            if (choice != null) {
                Long reused = !choice.regenerate() ? shot.selectedResultId() : null;
                if (reused != null) sources.requireResult(tenantId, projectId, shot.id(), reused);
                Long source = choice.sourceResultId();
                if (source != null) sources.require(tenantId, projectId, shot.id(), source);
                if (reused == null && !choice.breakBefore() && predecessor != null) {
                    var prior = planned.get(predecessor);
                    if (prior != null) {
                        if (source != null) throw invalid();
                        source = prior.reusedResultId();
                    } else if (source == null) throw invalid();
                }
                var item = new Item(shot.id(), predecessor, reused, source, shot.selectedResultId(), choice.breakBefore(), choice.keepAudio());
                result.add(item);
                planned.put(shot.id(), item);
            }
            predecessor = shot.id();
        }
        return List.copyOf(result);
    }

    private BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR,
            "Invalid continuation selection. Specify the immediate previous-shot source or a continuity break.");
    }
}
