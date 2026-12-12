package com.antshorttv.workflowagent.tool;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.MenuAuthorization;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VideoFrameCatalogService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ProjectPermissionGuard permissions;

    public VideoFrameCatalogService(JdbcTemplate jdbc, ObjectMapper json, ProjectPermissionGuard permissions) {
        this.jdbc = jdbc;
        this.json = json;
        this.permissions = permissions;
    }

    @Transactional(readOnly = true)
    public ObjectNode search(ToolExecutionContext context, JsonNode arguments) {
        if (context == null || context.tenantId() == null || context.projectId() == null || context.userId() == null)
            throw invalid("视频帧检索作用域未授权。");
        if (!arguments.isObject()) throw invalid("视频帧查询参数必须是对象。");
        Set<String> allowed = Set.of("episodeNo", "shotNo", "sourceVideoResultId", "current", "pageSize");
        arguments.fieldNames().forEachRemaining(name -> {
            JsonNode value = arguments.get(name);
            if (!allowed.contains(name) || !value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 1)
                throw invalid("视频帧查询参数无效。");
        });
        long current = arguments.path("current").asLong(1);
        long size = arguments.path("pageSize").asLong(20);
        if (current > Integer.MAX_VALUE || size > 50) throw invalid("视频帧分页参数超限。");
        boolean background = context.agentRunId() != null && context.taskId() != null
            && context.executionId() != null && context.attemptId() != null && context.executionVersion() != null;
        if (!background || !MenuAuthorization.allows(context.permissions(), "AI_IMAGE_TASK:VIEW"))
            permissions.require(context.tenantId(), context.projectId(), "AI_IMAGE_TASK:VIEW");
        String query = """
             from ai_image_result r
             join video_frame_capture f on f.image_result_id=r.id and f.tenant_id=r.tenant_id and f.project_id=r.project_id
             join storyboard s on s.id=f.storyboard_id and s.tenant_id=r.tenant_id and s.project_id=r.project_id
             where r.tenant_id=? and r.project_id=? and r.target_type='VIDEO_FRAME' and r.target_id=f.storyboard_id
               and r.status='ACTIVE' and r.storage_path is not null and r.storage_path<>''
            """;
        List<Object> args = new ArrayList<>(List.of(context.tenantId(), context.projectId()));
        for (String field : List.of("episodeNo", "shotNo", "sourceVideoResultId")) {
            if (!arguments.has(field)) continue;
            query += " and " + switch (field) {
                case "episodeNo" -> "s.episode_no";
                case "shotNo" -> "s.shot_no";
                default -> "f.source_video_result_id";
            } + "=?";
            args.add(arguments.get(field).asLong());
        }
        long total = jdbc.queryForObject("select count(*)" + query, Long.class, args.toArray());
        ObjectNode result = json.createObjectNode().put("total", total).put("current", current)
            .put("pageSize", size).put("hasMore", current * size < total);
        var items = result.putArray("items");
        args.add(size); args.add((current - 1) * size);
        jdbc.query("select r.id,s.episode_no,s.shot_no,f.storyboard_id,f.source_video_result_id,f.frame_time_seconds"
            + query + " order by r.id desc limit ? offset ?", (rs, row) -> {
                long id = rs.getLong("id");
                return json.createObjectNode().put("mediaType", "IMAGE").put("sourceType", "VIDEO_FRAME")
                    .put("sourceId", id).put("projectId", context.projectId())
                    .put("episodeNo", rs.getInt("episode_no")).put("shotNo", rs.getInt("shot_no"))
                    .put("storyboardId", rs.getLong("storyboard_id"))
                    .put("sourceVideoResultId", rs.getLong("source_video_result_id"))
                    .put("frameTimeSeconds", rs.getBigDecimal("frame_time_seconds"))
                    .put("thumbnailPath", "/api/projects/" + context.projectId() + "/ai-image-results/" + id + "/thumbnail");
            }, args.toArray()).forEach(items::add);
        return result;
    }

    private BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.WORKFLOW_AGENT_TOOL_INVALID, message);
    }
}
