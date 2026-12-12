package com.antshorttv.workflowagent.tool;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.rbac.MenuAuthorization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VoiceReferenceCatalogService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ProjectPermissionGuard permissions;

    public VoiceReferenceCatalogService(JdbcTemplate jdbc, ObjectMapper json, ProjectPermissionGuard permissions) {
        this.jdbc = jdbc;
        this.json = json;
        this.permissions = permissions;
    }

    @Transactional(readOnly = true)
    public ObjectNode search(ToolExecutionContext context, JsonNode arguments) {
        if (context == null || context.tenantId() == null || context.projectId() == null || context.userId() == null)
            throw invalid();
        if (arguments == null || !arguments.isObject()) throw invalid();
        arguments.fieldNames().forEachRemaining(name -> {
            if ("resourceType".equals(name)) {
                if (!arguments.get(name).isTextual() || !Set.of("PROJECT_AUDIO_ASSET", "AI_VOICE_RESULT", "SYSTEM_AUDIO_ASSET")
                    .contains(arguments.get(name).asText())) throw invalid();
                return;
            }
            if ("resourceId".equals(name)) {
                if (!arguments.get(name).isIntegralNumber() || !arguments.get(name).canConvertToLong()
                    || arguments.get(name).asLong() < 1) throw invalid();
                return;
            }
            if (!Set.of("current", "pageSize").contains(name) || !arguments.get(name).isIntegralNumber()
                || !arguments.get(name).canConvertToInt() || arguments.get(name).asInt() < 1) throw invalid();
        });
        int current = arguments.path("current").asInt(1);
        int size = arguments.path("pageSize").asInt(20);
        if (size > 50) throw invalid();
        boolean background = context.agentRunId() != null && context.taskId() != null
            && context.executionId() != null && context.attemptId() != null && context.executionVersion() != null;
        if (!background || !MenuAuthorization.allows(context.permissions(), "AI_VOICE_TASK:VIEW"))
            permissions.require(context.tenantId(), context.projectId(), "AI_VOICE_TASK:VIEW");
        String catalog = """
            from (
              select 'PROJECT_AUDIO_ASSET' resource_type,id,name,duration_seconds,storage_path
                from project_audio_asset where tenant_id=? and project_id=? and status='ACTIVE'
                  and storage_path is not null and storage_path<>''
              union all
              select 'AI_VOICE_RESULT' resource_type,r.id,
                concat(coalesce(t.speaker_name,'语音'),' · EP',s.episode_no,' 镜头 ',s.shot_no) name,r.duration_seconds,r.storage_path
                from ai_voice_result r
                join ai_voice_task t on t.id=r.task_id and t.tenant_id=r.tenant_id
                  and t.project_id=r.project_id and t.deleted_at is null
                join storyboard s on s.id=r.storyboard_id and s.tenant_id=r.tenant_id
                  and s.project_id=r.project_id and s.deleted_at is null
                where r.tenant_id=? and r.project_id=? and r.status='ACTIVE'
                  and r.storage_path is not null and r.storage_path<>''
              union all
              select 'SYSTEM_AUDIO_ASSET' resource_type,id,name,duration_seconds,storage_path
                from system_audio_asset where status='ACTIVE' and storage_path is not null and storage_path<>''
            ) candidates
            where storage_path not like '%..%'
              and locate(char(92),storage_path)=0 and locate(':',storage_path)=0
              and locate('?',storage_path)=0 and locate('#',storage_path)=0
              and ((resource_type='SYSTEM_AUDIO_ASSET' and storage_path regexp ?)
                or (resource_type<>'SYSTEM_AUDIO_ASSET' and storage_path regexp ?))
            """;
        String systemPath = "(?-i)^/?materials/0/system_audio/[0-9]{6}/[a-f0-9]{64}/v1/original[.](mp3|wav)$";
        String projectPath = "(?-i)^/?materials/" + context.tenantId() + "/" + context.projectId() + "/";
        var parameters = new java.util.ArrayList<Object>(java.util.List.of(context.tenantId(), context.projectId(),
            context.tenantId(), context.projectId(), systemPath, projectPath));
        if (arguments.has("resourceType")) {
            catalog += " and resource_type=?";
            parameters.add(arguments.get("resourceType").asText());
        }
        if (arguments.has("resourceId")) {
            catalog += " and id=?";
            parameters.add(arguments.get("resourceId").asLong());
        }
        long total = jdbc.queryForObject("select count(*) " + catalog, Long.class,
            parameters.toArray());
        ObjectNode result = json.createObjectNode().put("total", total).put("current", current)
            .put("pageSize", size).put("hasMore", (long) current * size < total);
        var items = result.putArray("items");
        parameters.add(size);
        parameters.add((long) (current - 1) * size);
        jdbc.query("select * " + catalog + " order by resource_type,id limit ? offset ?", (rs, row) ->
            json.createObjectNode().put("sourceProjectId", context.projectId())
                .put("resourceType", rs.getString("resource_type")).put("resourceId", rs.getLong("id"))
                .put("name", rs.getString("name")).put("durationSeconds", rs.getBigDecimal("duration_seconds")),
            parameters.toArray()).forEach(items::add);
        return result;
    }

    private BusinessException invalid() {
        return new BusinessException(ErrorCode.WORKFLOW_AGENT_TOOL_INVALID, "音色候选查询作用域或分页参数无效。");
    }
}
