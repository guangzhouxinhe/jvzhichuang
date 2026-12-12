package com.antshorttv.workflowagent.skill;

import com.antshorttv.workflowagent.agent.StoryboardAgentBootstrap;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TenantWorkflowSkillRepository {
    private final JdbcTemplate jdbc;

    public TenantWorkflowSkillRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<WorkflowSkillView> find(Long tenantId, String code) {
        return select(" and skill.tenant_id=? and skill.skill_code=?", tenantId, code).stream().findFirst();
    }

    public List<WorkflowSkillView> listAll() { return select(""); }

    public List<WorkflowSkillView> listForTenant(Long tenantId) {
        return select(" and skill.tenant_id=?", tenantId);
    }

    public boolean hasOverrides(String code) {
        return jdbc.queryForObject("select count(*) from tenant_workflow_skill where coalesce(base_code,skill_code)=?", Integer.class, code) > 0;
    }

    private List<WorkflowSkillView> select(String condition, Object... args) {
        return jdbc.query("""
            select skill.*, coalesce(skill.base_code, skill.skill_code) as template_code, tenant.name as tenant_name from tenant_workflow_skill skill
              join tenant on tenant.id=skill.tenant_id and tenant.deleted_at is null
             where 1=1
            """ + condition + " order by skill.tenant_id, skill.skill_code", (rs, row) ->
                new WorkflowSkillView(rs.getString("skill_code"), rs.getString("name"),
                    rs.getString("description"), rs.getString("content"), rs.getString("revision"),
                    // Saved team documents retain the system purpose metadata for catalog ownership.
                    List.of(!TenantStoryboardSkillPolicy.EDITABLE_CODES.contains(rs.getString("template_code"))
                        && AssetExtractionSkillService.selectable(new SkillDocumentParser().parse(
                        rs.getString("template_code"), rs.getString("content")))
                        ? AssetExtractionSkillService.AGENT : StoryboardAgentBootstrap.AGENT_CODE),
                    "TENANT", rs.getLong("tenant_id"),
                    rs.getString("tenant_name"), true, rs.getString("template_code"), rs.getTimestamp("updated_at").toLocalDateTime().atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toString()), args);
    }

    public String base(Long tenantId, String code, boolean lock) {
        return jdbc.queryForList("select coalesce(base_code,skill_code) from tenant_workflow_skill where tenant_id=? and skill_code=?" + (lock ? " for update" : ""), String.class, tenantId, code).stream().findFirst().orElseThrow(() ->
            new com.antshorttv.common.BusinessException(com.antshorttv.common.ErrorCode.WORKFLOW_SKILL_NOT_FOUND, "当前团队方案不存在。"));
    }

    public List<String> usingProjects(Long tenant, String key) {
        return jdbc.queryForList("select name from project where tenant_id=? and deleted_at is null and (asset_extraction_skill_code=? or storyboard_team_skill=?) limit 5 for update", String.class, tenant, "team:" + key, "team:" + key);
    }

    public void insert(Long tenantId, SkillDocument document, String revision, Long userId, String base) {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("""
            insert into tenant_workflow_skill
              (tenant_id, skill_code, name, description, content, revision,
               created_by, updated_by, created_at, updated_at, base_code) values (?,?,?,?,?,?,?,?,?,?,?)
            """, tenantId, document.code(), document.name(), document.description(), document.content(),
            revision, userId, userId, now, now, base);
    }

    public boolean update(Long tenantId, SkillDocument document, String revision,
        String expectedRevision, Long userId) {
        return jdbc.update("""
            update tenant_workflow_skill set name=?, description=?, content=?, revision=?, updated_by=?, updated_at=?
             where tenant_id=? and skill_code=? and revision=?
            """, document.name(), document.description(), document.content(), revision, userId,
            LocalDateTime.now(), tenantId, document.code(), expectedRevision) == 1;
    }

    public boolean delete(Long tenantId, String code, String expectedRevision) {
        return jdbc.update("delete from tenant_workflow_skill where tenant_id=? and skill_code=? and revision=?",
            tenantId, code, expectedRevision) == 1;
    }
}
