package com.antshorttv.video;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AiVideoTaskMapper extends BaseMapper<AiVideoTaskEntity> {
    @Select("""
        <script>
        select t.id,s.request_snapshot_json from ai_video_task_snapshot s join ai_video_task t on t.id=s.task_id
        where t.tenant_id=#{tenant} and t.project_id=#{project} and t.id in
        <foreach item="id" collection="ids" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    List<AiVideoTaskEntity> snapshots(@Param("tenant") Long tenant, @Param("project") Long project,
                                      @Param("ids") List<Long> ids);

    String[] LIST_QUERY_COLUMNS = {
        "id",
        "execution_id",
        "execution_phase",
        "avatar_recovery_source_task_id",
        "tenant_id",
        "project_id",
        "storyboard_id",
        "model_id",
        "provider_code",
        "model",
        "prompt",
        "compiled_prompt",
        "negative_prompt",
        "first_frame_image_id",
        "first_frame_url",
        "last_frame_image_id",
        "last_frame_url",
        "reference_images",
        "duration_seconds",
        "aspect_ratio",
        "resolution",
        "generate_audio",
        "watermark",
        "request_snapshot_json",
        "provider_result_metadata_json",
        "motion_strength",
        "camera_movement",
        "random_seed",
        "external_task_id",
        "external_status",
        "status",
        "error_message",
        "submitted_at",
        "started_at",
        "completed_at",
        "created_by",
        "created_at",
        "updated_at",
        "deleted_at"
    };

    default AiVideoTaskEntity selectActive(Long tenantId, Long projectId, Long id) {
        return selectOne(new QueryWrapper<AiVideoTaskEntity>()
            .eq("tenant_id", tenantId)
            .eq("project_id", projectId)
            .eq("id", id)
            .isNull("deleted_at"));
    }

    default List<AiVideoTaskEntity> selectByProject(Long tenantId, Long projectId, String status, Long storyboardId) {
        QueryWrapper<AiVideoTaskEntity> query = new QueryWrapper<AiVideoTaskEntity>()
            .select(LIST_QUERY_COLUMNS)
            .eq("tenant_id", tenantId)
            .eq("project_id", projectId)
            .isNull("deleted_at")
            .isNull("avatar_recovery_source_task_id")
            .orderByDesc("created_at");
        if (status != null && !status.isBlank()) {
            query.eq("status", status);
        }
        if (storyboardId != null) {
            query.eq("storyboard_id", storyboardId);
        }
        return selectList(query);
    }

    default AiVideoTaskEntity selectActiveDuplicate(Long tenantId, Long projectId, Long createdBy, String requestHash) {
        return selectOne(new QueryWrapper<AiVideoTaskEntity>()
            .eq("tenant_id", tenantId)
            .eq("project_id", projectId)
            .eq("created_by", createdBy)
            .eq("request_hash", requestHash)
            .in("status", List.of(
                AiVideoTaskStatus.PENDING.name(),
                AiVideoTaskStatus.SUBMITTING.name(),
                AiVideoTaskStatus.GENERATING.name()
            ))
            .isNull("deleted_at")
            .orderByDesc("created_at")
            .last("limit 1"));
    }

    default List<AiVideoTaskEntity> selectDueSubmissions(LocalDateTime now, int limit) {
        return selectList(new QueryWrapper<AiVideoTaskEntity>()
            .eq("status", "PENDING").isNull("external_task_id").isNull("execution_token")
            .isNull("deleted_at")
            .apply("not exists (select 1 from ai_execution_task e where e.id=ai_video_task.execution_id and e.phase='AUDIO_PREPARE')")
            .and(query -> query.isNull("next_poll_at").or().le("next_poll_at", now))
            .orderByAsc("next_poll_at", "id").last("limit " + Math.max(1, limit)));
    }

    default List<AiVideoTaskEntity> selectDueQueries(LocalDateTime now, int limit) {
        return selectList(new QueryWrapper<AiVideoTaskEntity>()
            .in("status", "PENDING", "SUBMITTING", "GENERATING")
            .isNotNull("external_task_id").isNull("execution_token").isNull("deleted_at")
            .and(query -> query.isNull("next_poll_at").or().le("next_poll_at", now))
            .orderByAsc("next_poll_at", "id").last("limit " + Math.max(1, limit)));
    }
}
