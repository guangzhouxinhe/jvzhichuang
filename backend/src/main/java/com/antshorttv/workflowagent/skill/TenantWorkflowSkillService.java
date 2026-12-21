package com.antshorttv.workflowagent.skill;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.RbacPermissionService;
import com.antshorttv.security.TenantContext;
import com.antshorttv.security.TenantContextResolver;
import com.antshorttv.workflowagent.WorkflowAgentProperties;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TenantWorkflowSkillService {
    public static final String NEW_REVISION = "NEW";
    private final TenantContextResolver contexts;
    private final RbacPermissionService permissions;
    private final WorkflowSkillService systemSkills;
    private final TenantWorkflowSkillRepository repository;
    private final SkillDocumentParser parser;
    private final WorkflowAgentProperties properties;

    public TenantWorkflowSkillService(TenantContextResolver contexts, RbacPermissionService permissions,
        WorkflowSkillService systemSkills, TenantWorkflowSkillRepository repository,
        SkillDocumentParser parser, WorkflowAgentProperties properties) {
        this.contexts = contexts;
        this.permissions = permissions;
        this.systemSkills = systemSkills;
        this.repository = repository;
        this.parser = parser;
        this.properties = properties;
    }

    private boolean canMaintain(TenantContext context) {
        return "OWNER".equals(context.memberType()) || permissions.roleCodes(context).contains("ADMIN")
            || permissions.hasPermission(context, "MENU:TENANT_WORKFLOW_SKILLS_MANAGE");
    }

    TenantContext requireManager(Long tenantId) {
        TenantContext context = contexts.requireActiveMember(tenantId);
        // The dedicated grant applies only after membership in this specific team is verified.
        if (!canMaintain(context)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问团队 Skill 管理。");
        }
        return context;
    }

    public List<WorkflowSkillView> list(Long tenantId, String query, String agentCode, String scope) {
        requireManager(tenantId);
        return WorkflowSkillCatalogService.filter(repository.listForTenant(tenantId), query, agentCode, scope, null);
    }

    public WorkflowSkillView detail(Long tenantId, String code) {
        requireManager(tenantId);
        if (!code.startsWith("variant-")) requireEditable(code);
        return repository.find(tenantId, code).orElseThrow(() ->
            new BusinessException(ErrorCode.WORKFLOW_SKILL_NOT_FOUND, "当前团队尚未创建此 Skill。"));
    }

    /** Return template metadata only; full system content stays behind the manager-only template endpoint. */
    public List<AssetExtractionSkillService.Option> templateOptions(Long tenantId) {
        requireManager(tenantId);
        return systemSkills.list(null).stream()
            .map(view -> parser.parse(view.code(), view.content()))
            .filter(document -> TenantStoryboardSkillPolicy.EDITABLE_CODES.contains(document.code())
                || AssetExtractionSkillService.selectable(document))
            .map(document -> new AssetExtractionSkillService.Option(document.code(), document.name(),
                document.description(), document.revision(), document.promptContract()))
            .toList();
    }

    public WorkflowSkillView template(Long tenantId, String code) {
        requireManager(tenantId);
        requireEditable(code);
        return systemSkills.detail(code);
    }

    @Transactional
    public WorkflowSkillView save(Long tenantId, String code, String content, String expectedRevision) {
        return save(tenantId,code,content,expectedRevision,null);
    }

    @Transactional
    public WorkflowSkillView save(Long tenantId,String code,String content,String expectedRevision,String templateRevision) {
        return persist(tenantId, code, code.startsWith("variant-") ? repository.base(requireManager(tenantId).tenantId(), code, false) : code, content, expectedRevision,templateRevision);
    }

    @Transactional
    public WorkflowSkillView create(Long tenantId, String template, String content) {
        return create(tenantId,template,content,null);
    }

    @Transactional
    public WorkflowSkillView create(Long tenantId,String template,String content,String templateRevision) {
        return createVariant(tenantId, template, content, templateRevision, true);
    }

    WorkflowSkillView createVariant(Long tenantId, String template, String content, String templateRevision, boolean free) {
        String prefix = free && template != null && TenantStoryboardSkillPolicy.EDITABLE_CODES.contains(template)
            ? StoryboardPromptLayout.FREE_PREFIX : "variant-";
        return persist(tenantId, prefix + UUID.randomUUID(), template, content, NEW_REVISION, templateRevision);
    }

    SkillFormatCheck.Checked inspect(WorkflowSkillView template, String code, String content) {
        return SkillFormatCheck.inspect(parser, template, code, content, properties.getMaxSkillFileBytes());
    }

    private WorkflowSkillView persist(Long tenantId, String code, String base, String content, String expectedRevision,String templateRevision) {
        TenantContext actor = requireManager(tenantId);
        requireEditable(base);
        var template = systemSkills.detail(base);
        if (templateRevision != null && !templateRevision.equals(template.revision())) throw V1SkillLayout.invalid("系统模板已修改，请重新预览。");
        var checked = inspect(template, code, content);
        if (!checked.result().valid()) throw V1SkillLayout.invalid(checked.result().issues().get(0).message());
        SkillDocument document = checked.document();
        WorkflowSkillView current = repository.find(tenantId, code).orElse(null);
        String revision = UUID.randomUUID().toString();
        if (current == null) {
            if (!Objects.equals(NEW_REVISION, expectedRevision)) throw conflict();
            try {
                repository.insert(tenantId, document, revision, actor.userId(), base);
            } catch (DuplicateKeyException exception) {
                throw conflict();
            }
        } else if (!repository.update(tenantId, document, revision, expectedRevision, actor.userId())) {
            throw conflict();
        }
        return repository.find(tenantId, code).orElseThrow();
    }

    @Transactional
    public void restore(Long tenantId, String code, String expectedRevision) {
        requireManager(tenantId);
        repository.base(tenantId, code, true);
        var projects = repository.usingProjects(tenantId, code);
        if (!projects.isEmpty()) throw new BusinessException(ErrorCode.WORKFLOW_SKILL_IN_USE, "请先更换以下项目使用的方案：" + String.join("、", projects));
        if (!repository.delete(tenantId, code, expectedRevision)) throw conflict();
    }

    private void requireEditable(String code) {
        if (!TenantStoryboardSkillPolicy.EDITABLE_CODES.contains(code)
            && systemSkills.list(null).stream().noneMatch(view -> view.code().equals(code)
                && AssetExtractionSkillService.selectable(parser.parse(code, view.content())))) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "团队仅支持分镜与资产解析方案定制。");
        }
    }

    private BusinessException conflict() {
        return new BusinessException(ErrorCode.WORKFLOW_SKILL_CONFLICT, "Skill 已被修改，请重新加载后再保存或删除。");
    }
}
