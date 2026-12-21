package com.antshorttv.workflowagent.skill;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.platform.PlatformPermissionGuard;
import com.antshorttv.security.CurrentPrincipal;
import com.antshorttv.workflowagent.WorkflowAgentProperties;
import com.antshorttv.workflowagent.WorkflowAiPermissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Drafts never enter the runtime repositories; publishing uses the existing validated save paths. */
@RestController
@RequestMapping("/api/workflow-skill-drafts")
public class WorkflowSkillDraftController {
    private final JdbcTemplate jdbc;
    private final PlatformPermissionGuard platform;
    private final CurrentPrincipal principal;
    private final TenantWorkflowSkillService teams;
    private final WorkflowSkillService system;
    private final WorkflowAgentProperties properties;

    public WorkflowSkillDraftController(JdbcTemplate jdbc, PlatformPermissionGuard platform, CurrentPrincipal principal,
        TenantWorkflowSkillService teams, WorkflowSkillService system, WorkflowAgentProperties properties) {
        this.jdbc=jdbc; this.platform=platform; this.principal=principal; this.teams=teams; this.system=system; this.properties=properties;
    }

    public record Input(@Size(max=64) String id, @Size(max=64) String expectedRevision, @Size(max=128) String code, @Size(max=128) String templateCode, @Size(max=128) String baseRevision,
        @Size(max=200) String name, @Size(max=2000) String description, String content) {}
    public record Draft(String id, String code, String templateCode, String baseRevision, String name,
        String description, String content, String revision, String updatedAt) {}
    public record Publish(@NotBlank String expectedRevision) {}

    private long authorize(Long tenantId, boolean write) {
        if (tenantId != null) { teams.requireManager(tenantId); return tenantId; }
        platform.require(write ? WorkflowAiPermissions.SKILL_EDIT : WorkflowAiPermissions.SKILL_VIEW);
        return 0;
    }

    private List<Draft> rows(long tenant, String id, boolean lock) {
        return jdbc.query("select * from workflow_skill_draft where scope_tenant_id=?" +
            (id == null ? " order by updated_at desc" : " and draft_id=?") + (lock ? " for update" : ""),
            (rs,n) -> new Draft(rs.getString("draft_id"),rs.getString("skill_code"),rs.getString("template_code"),
                rs.getString("base_revision"),rs.getString("name"),rs.getString("description"),rs.getString("content"),
                rs.getString("revision"),rs.getTimestamp("updated_at").toLocalDateTime().atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toString()),
            id == null ? new Object[]{tenant} : new Object[]{tenant,id});
    }

    @GetMapping
    public ApiResponse<List<Draft>> list(@RequestParam(required=false) Long tenantId) {
        return ApiResponse.success(rows(authorize(tenantId,false),null,false));
    }

    @PostMapping
    @Transactional
    public ApiResponse<Draft> save(@RequestParam(required=false) Long tenantId, @RequestBody @Valid Input input) {
        long tenant=authorize(tenantId,true);
        String content=Objects.requireNonNullElse(input.content(),"");
        if(content.getBytes(StandardCharsets.UTF_8).length>properties.getMaxSkillFileBytes())
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,"Skill 正文超出允许的文件大小。");
        String id=input.id()==null ? UUID.randomUUID().toString() : input.id();
        var old=rows(tenant,id,true).stream().findFirst();
        if(input.id()!=null && (old.isEmpty() || !Objects.equals(old.get().revision(),input.expectedRevision()))) throw conflict();
        String revision=UUID.randomUUID().toString();
        String code = input.code();
        if (tenantId != null && (input.baseRevision() == null || "NEW".equals(input.baseRevision()))) {
            boolean storyboard = input.templateCode() != null && TenantStoryboardSkillPolicy.EDITABLE_CODES.contains(input.templateCode());
            boolean legacy = old.isPresent() && old.get().templateCode() != null
                && TenantStoryboardSkillPolicy.EDITABLE_CODES.contains(old.get().templateCode())
                && !StoryboardPromptLayout.isFree(old.get().code());
            code = storyboard && !legacy ? StoryboardPromptLayout.FREE_PREFIX + id : null;
        }
        if(old.isEmpty()) jdbc.update("insert into workflow_skill_draft (scope_tenant_id,draft_id,skill_code,template_code,base_revision,name,description,content,revision,updated_by,updated_at) values (?,?,?,?,?,?,?,?,?,?,now(6))",
            tenant,id,code,input.templateCode(),input.baseRevision(),Objects.requireNonNullElse(input.name(),""),Objects.requireNonNullElse(input.description(),""),content,revision,principal.require().userId());
        else jdbc.update("update workflow_skill_draft set skill_code=?,template_code=?,base_revision=?,name=?,description=?,content=?,revision=?,updated_by=?,updated_at=now(6) where scope_tenant_id=? and draft_id=?",
            code,input.templateCode(),input.baseRevision(),Objects.requireNonNullElse(input.name(),""),Objects.requireNonNullElse(input.description(),""),content,revision,principal.require().userId(),tenant,id);
        return ApiResponse.success(rows(tenant,id,false).get(0));
    }

    @PostMapping("/{id}/publish")
    @Transactional
    public ApiResponse<WorkflowSkillView> publish(@RequestParam(required=false) Long tenantId, @PathVariable String id,
        @RequestBody @Valid Publish input) {
        long tenant=authorize(tenantId,true);
        Draft draft=rows(tenant,id,true).stream().findFirst().orElseThrow(WorkflowSkillDraftController::conflict);
        if(!draft.revision().equals(input.expectedRevision())) throw conflict();
        var document=new SkillDocumentParser().parse(draft.code(),draft.content());
        if(!document.name().equals(draft.name().trim()) || !document.description().equals(draft.description().trim()))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,"草稿名称、描述与正文头不一致，请重新保存草稿。");
        WorkflowSkillView saved;
        if(tenantId!=null) {
            if(draft.templateCode()==null || draft.templateCode().isBlank()) throw new BusinessException(ErrorCode.VALIDATION_ERROR,"请先选择 Skill 规则模板。");
            saved=draft.baseRevision()==null || "NEW".equals(draft.baseRevision())
                ? teams.createVariant(tenantId,draft.templateCode(),draft.content(),null,StoryboardPromptLayout.isFree(draft.code()))
                : teams.save(tenantId,draft.code(),draft.content(),draft.baseRevision());
        } else {
            new SkillPathResolver(java.nio.file.Path.of("skills")).skillFile(draft.code());
            if(draft.templateCode()!=null && !draft.templateCode().isBlank()) {
                var checked=SkillFormatCheck.inspect(new SkillDocumentParser(),system.detail(draft.templateCode()),draft.code(),draft.content(),properties.getMaxSkillFileBytes());
                if(!checked.result().valid()) throw new BusinessException(ErrorCode.VALIDATION_ERROR,checked.result().issues().get(0).message());
            }
            saved=draft.baseRevision()==null || "NEW".equals(draft.baseRevision())
                ? system.create(draft.code(),draft.content()) : system.update(draft.code(),draft.content(),draft.baseRevision());
        }
        jdbc.update("delete from workflow_skill_draft where scope_tenant_id=? and draft_id=?",tenant,id);
        return ApiResponse.success(saved);
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@RequestParam(required=false) Long tenantId,@PathVariable String id,@RequestBody @Valid Publish input) {
        long tenant=authorize(tenantId,true);
        if(jdbc.update("delete from workflow_skill_draft where scope_tenant_id=? and draft_id=? and revision=?",tenant,id,input.expectedRevision())!=1) throw conflict();
        return ApiResponse.ok();
    }

    private static BusinessException conflict() { return new BusinessException(ErrorCode.WORKFLOW_SKILL_CONFLICT,"草稿已修改或删除，请重新加载。"); }
}
