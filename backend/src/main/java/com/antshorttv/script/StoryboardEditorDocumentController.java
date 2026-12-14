package com.antshorttv.script;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.common.TenantRequestSupport;
import com.antshorttv.rbac.RequireProjectPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{projectId}/storyboard-documents/{kind}/{targetId}")
class StoryboardEditorDocumentController {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    StoryboardEditorDocumentController(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @GetMapping
    @RequireProjectPermission("PROJECT:VIEW")
    public ApiResponse<Document> read(@PathVariable Long projectId, @PathVariable String kind,
        @PathVariable Long targetId, HttpServletRequest request) {
        long tenantId = TenantRequestSupport.tenantId(request);
        long scope = requireTarget(tenantId, projectId, kind, targetId, false);
        var rows = jdbc.query("""
            select revision, document_json from storyboard_editor_document
            where tenant_id=? and project_id=? and document_type=? and scope_id=? and target_id=?
            """, (rs, index) -> new Document(rs.getInt(1), parse(rs.getString(2))),
            tenantId, projectId, kind, scope, targetId);
        return ApiResponse.success(rows.isEmpty() ? new Document(0, null) : rows.get(0));
    }

    @PutMapping
    @RequireProjectPermission("STORYBOARD:EDIT")
    @Transactional
    public ApiResponse<Document> save(@PathVariable Long projectId, @PathVariable String kind,
        @PathVariable Long targetId, @RequestBody Document body, HttpServletRequest request) {
        long tenantId = TenantRequestSupport.tenantId(request);
        long scope = requireTarget(tenantId, projectId, kind, targetId, true);
        if (body.revision() < 0 || body.data() == null || !body.data().isObject()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "编辑器存档格式无效。");
        }
        String content = body.data().toString();
        if (content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 4 * 1024 * 1024) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "编辑器存档超过 4 MB。");
        }
        jdbc.update("""
            insert into storyboard_editor_document (tenant_id, project_id, document_type, scope_id, target_id, revision, document_json)
            values (?, ?, ?, ?, ?, 0, '{}') on duplicate key update target_id=target_id
            """, tenantId, projectId, kind, scope, targetId);
        if (jdbc.update("""
            update storyboard_editor_document set revision=revision+1, document_json=?
            where tenant_id=? and project_id=? and document_type=? and scope_id=? and target_id=? and revision=?
            """, content, tenantId, projectId, kind, scope, targetId, body.revision()) != 1) {
            throw new BusinessException(ErrorCode.SCRIPT_VERSION_CONFLICT, "存档已在其他页面更新，请保留修改并重新打开。");
        }
        return ApiResponse.success(new Document(body.revision() + 1, null));
    }

    private long requireTarget(long tenantId, long projectId, String kind, long targetId, boolean lock) {
        if ("canvas-legacy".equals(kind)) {
            var episodes = jdbc.queryForList("""
                select s.script_id from storyboard s where s.tenant_id=? and s.project_id=? and s.episode_no=?
                and s.deleted_at is null and s.episode_id is null and s.script_id=(
                    select id from script where tenant_id=? and project_id=? and deleted_at is null
                    order by updated_at desc limit 1
                ) and not exists (
                    select 1 from script_episode e where e.tenant_id=s.tenant_id and e.project_id=s.project_id
                    and e.script_id=s.script_id and e.retired_at is null
                ) order by s.id limit 1
                """ + (lock ? " for update" : ""), Long.class, tenantId, projectId, targetId, tenantId, projectId);
            if (episodes.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND, "剧集不存在。");
            return episodes.get(0);
        }
        String tableAndFilter = switch (kind) {
            case "canvas" -> "script_episode where retired_at is null";
            case "scene" -> "storyboard where deleted_at is null";
            default -> throw new BusinessException(ErrorCode.NOT_FOUND, "编辑器类型不存在。");
        };
        if (jdbc.queryForList("select id from " + tableAndFilter + " and id=? and tenant_id=? and project_id=?"
            + (lock ? " for update" : ""), Long.class, targetId, tenantId, projectId).isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "剧集或分镜不存在。");
        }
        return 0;
    }

    private JsonNode parse(String value) {
        try { return json.readTree(value); }
        catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalStateException("Unable to read editor document", error);
        }
    }

    public record Document(int revision, JsonNode data) {}
}
