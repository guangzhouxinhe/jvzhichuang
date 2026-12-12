package com.antshorttv.execution;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AiExecutionTaskMapper extends BaseMapper<AiExecutionTaskEntity> {
    // The domain state also routes tasks deferred by releases predating the publication executor.
    String IMAGE_PUBLICATION = """
        (ai_execution_task.scene = 'ai_image_generate' and exists (
            select 1 from ai_image_task image
             where image.execution_id = ai_execution_task.id
               and image.id = ai_execution_task.business_id
               and image.tenant_id = ai_execution_task.tenant_id
               and image.project_id = ai_execution_task.project_id
               and image.deleted_at is null
               and image.status in ('SETTLING', 'RENDERING', 'SUCCESS')
        ))
        """;

    @Select("select count(*) from ai_execution_task where id = #{executionId} and " + IMAGE_PUBLICATION)
    long countImagePublication(@Param("executionId") Long executionId);

    @Select("""
        select * from ai_execution_task
         where id = #{executionId} and status = 'RUNNING' and claim_token = #{claimToken}
         for update
        """)
    AiExecutionTaskEntity lockActiveClaim(
        @Param("executionId") Long executionId,
        @Param("claimToken") String claimToken
    );

    @Select("""
        select target_id from ai_image_task
         where id = #{imageTaskId} and execution_id = #{executionId} and target_type = 'VISUAL_VARIANT'
           and tenant_id = #{tenantId} and project_id = #{projectId} and deleted_at is null
        """)
    Long findImageVariantId(
        @Param("executionId") Long executionId, @Param("imageTaskId") Long imageTaskId,
        @Param("tenantId") Long tenantId, @Param("projectId") Long projectId
    );

    @Select("""
        select id from asset_visual_variant
         where id = #{variantId} and tenant_id = #{tenantId} and project_id = #{projectId} and deleted_at is null
         for update
        """)
    Long lockImageVariant(
        @Param("variantId") Long variantId, @Param("tenantId") Long tenantId, @Param("projectId") Long projectId
    );

    @Update("""
        update asset_visual_variant
           set generation_status = case
                 when current_image_result_id is not null or coalesce(trim(current_image_url), '') <> ''
                   then 'COMPLETED' else 'FAILED' end,
               generation_error_code = 'TASK_CANCELED',
               generation_error_message = '美术生图任务已取消。',
               updated_at = current_timestamp
         where id = #{variantId} and tenant_id = #{tenantId} and project_id = #{projectId}
           and generation_task_id = #{imageTaskId} and generation_status = 'GENERATING' and deleted_at is null
        """)
    int finishCanceledImageVariant(
        @Param("variantId") Long variantId, @Param("imageTaskId") Long imageTaskId,
        @Param("tenantId") Long tenantId, @Param("projectId") Long projectId
    );
}
