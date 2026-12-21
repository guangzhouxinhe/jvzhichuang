package com.antshorttv.workflowagent.skill;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.workflowagent.WorkflowAgentProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tenants/{tenantId}/workflow-skills")
public class SkillFormatController {
    private final TenantWorkflowSkillService skills;
    private final SkillDocumentParser parser;
    private final WorkflowAgentProperties properties;
    public SkillFormatController(TenantWorkflowSkillService skills,SkillDocumentParser parser,WorkflowAgentProperties properties) {
        this.skills=skills;this.parser=parser;this.properties=properties;
    }
    public record Input(String content,@NotBlank String expectedRevision,String templateRevision) {}
    @PostMapping("/{code}/format-check")
    public ApiResponse<SkillFormatCheck.Result> check(@PathVariable Long tenantId,@PathVariable String code,@RequestBody @Valid Input body) {
        String base=code;
        if (!"NEW".equals(body.expectedRevision())) {
            var original=skills.detail(tenantId,code);
            if(!original.revision().equals(body.expectedRevision())) throw new BusinessException(ErrorCode.WORKFLOW_SKILL_CONFLICT,"团队方案已修改，请重新打开");
            base=original.templateCode();
        }
        var template=skills.template(tenantId,base);
        if(body.templateRevision()!=null && !body.templateRevision().equals(template.revision())) throw new BusinessException(ErrorCode.WORKFLOW_SKILL_CONFLICT,"系统模板已修改，请重新检查");
        String target = "NEW".equals(body.expectedRevision()) && TenantStoryboardSkillPolicy.EDITABLE_CODES.contains(base)
            ? StoryboardPromptLayout.FREE_PREFIX + "preview" : code;
        return ApiResponse.success(SkillFormatCheck.inspect(parser,template,target,body.content(),properties.getMaxSkillFileBytes()).result());
    }
}
