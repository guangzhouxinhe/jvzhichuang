package com.antshorttv.workflowagent.skill;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.project.ProjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class AssetExtractionSkillService {
    public static final String AGENT = "short-drama-asset-recognition";
    public static final String DEFAULT = "short-drama-asset-recognition-framework";
    public static final String LIVE_ACTION = "short-drama-asset-recognition-live-action";
    private final FileSkillRepository skills;
    private final ProjectMapper projects;
    private final TenantWorkflowSkillRepository tenantSkills;

    public AssetExtractionSkillService(FileSkillRepository skills, ProjectMapper projects) {
        this(skills, projects, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AssetExtractionSkillService(FileSkillRepository skills, ProjectMapper projects,
        TenantWorkflowSkillRepository tenantSkills) {
        this.skills = skills;
        this.projects = projects;
        this.tenantSkills = tenantSkills;
    }

    public record Option(String code, String name, String description, String revision, String promptContract) {}

    public List<Option> list() {
        return skills.list().stream().filter(AssetExtractionSkillService::selectable)
            .map(s -> new Option(s.code(), s.name(), s.description(), s.revision(), s.promptContract())).toList();
    }

    public static boolean selectable(SkillDocument skill) {
        return DEFAULT.equals(skill.code()) || "asset-extraction".equals(skill.purpose());
    }

    public String validate(String code) {
        String resolved = code == null || code.isBlank() ? DEFAULT : code;
        if (!selectable(skills.get(resolved)))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择有效的资产提取方案。");
        return resolved;
    }

    public static boolean team(String code) { return code != null && code.startsWith("team:"); }

    public String base(Long tenant, String ref, boolean lock) {
        return tenantSkills.base(tenant, ref.substring(5), lock);
    }

    public String validateAsset(Long tenant, String ref, boolean lock) {
        if (!team(ref)) return validate(ref);
        validate(base(tenant, ref, lock));
        return ref;
    }

    public void configureStoryboard(com.antshorttv.project.ProjectEntity project, String ref) {
        var version = com.antshorttv.project.StoryboardSkillVersion.V1;
        if (team(ref)) {
            // MySQL rejects SELECT FOR UPDATE during a read-only points estimate.
            String base = base(project.tenantId, ref, !TransactionSynchronizationManager.isCurrentTransactionReadOnly());
            if (!TenantStoryboardSkillPolicy.EDITABLE_CODES.contains(base))
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择分镜方案。");
            if (!base.equals(version.skillCode())) version = com.antshorttv.project.StoryboardSkillVersion.V2;
        } else version = com.antshorttv.project.StoryboardSkillVersion.resolve(ref);
        project.storyboardSkillVersion = version.name();
        project.storyboardTeamSkill = team(ref) ? ref : "";
    }

    public List<Option> options(Long tenant, boolean storyboard) {
        var result = new ArrayList<Option>();
        if (!storyboard) result.addAll(list());
        else for (var v : com.antshorttv.project.StoryboardSkillVersion.values())
            result.add(new Option(v.name(), v.name().equals("V1") ? "原分镜" : "分镜技能2.0", "", "", ""));
        for (var view : tenantSkills.listForTenant(tenant)) {
            boolean board = view.referencingAgentCodes().contains(com.antshorttv.workflowagent.agent.StoryboardAgentBootstrap.AGENT_CODE);
            if (board != storyboard) continue;
            String suffix = board ? (base(tenant, "team:" + view.code(), false).equals(com.antshorttv.project.StoryboardSkillVersion.V2.skillCode()) ? "（基于 2.0）" : "（基于 1.0）") : "";
            result.add(new Option("team:" + view.code(), view.name() + suffix, view.description(), view.revision(), parserContract(view)));
        }
        return result;
    }

    private String parserContract(WorkflowSkillView view) { return new SkillDocumentParser().parse(view.code(),view.content()).promptContract(); }

    public String projectCode(Long tenantId, Long projectId) {
        if (projectId == null) return DEFAULT;
        if (tenantId == null) throw new BusinessException(ErrorCode.FORBIDDEN, "资产提取必须指定所属团队。");
        var project = projects.selectByTenantIdAndId(tenantId, projectId);
        if (project == null) throw new BusinessException(ErrorCode.PROJECT_NOT_FOUND, "项目不存在。");
        return validateAsset(tenantId, project.assetExtractionSkillCode, false);
    }

    public List<String> select(String agent, Long tenant, Long project, List<String> configured) {
        if (!AGENT.equals(agent)) return configured;
        String selected = projectCode(tenant, project);
        return selectCode(selected, configured);
    }

    public List<String> selectCode(String selectedCode, List<String> configured) {
        String selected = team(selectedCode) ? selectedCode : validate(selectedCode);
        List<String> result = new ArrayList<>();
        result.add("short-drama-analysis-foundation");
        result.add(selected);
        for (String code : configured) {
            if (!result.contains(code) && !selectable(skills.get(code))) result.add(code);
        }
        return List.copyOf(result);
    }

    public String fingerprint(Long tenant, Long project) {
        String code = projectCode(tenant, project);
        String contract = ":" + skills.get("short-drama-asset-save-contract").revision();
        if (team(code)) return code + ":" + tenantSkills.find(tenant, code.substring(5)).orElseThrow().revision() + ":" + skills.get("short-drama-analysis-foundation").revision() + contract;
        String system = code + ":" + skills.get(code).revision() + ":" + skills.get("short-drama-analysis-foundation").revision() + contract;
        // A changed team instruction must not reuse a task created with the previous revision.
        return system;
    }
}
