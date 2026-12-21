package com.antshorttv.workflowagent.skill;

import com.antshorttv.common.BusinessException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Pure check shared by preflight and persistence; never invokes an agent or changes a draft. */
final class SkillFormatCheck {
    record Result(String scope,String templateRevision,boolean canOrganize,boolean valid,List<SkillFormatIssue> issues) {}
    record Checked(Result result,SkillDocument document) {}
    static Checked inspect(SkillDocumentParser parser,WorkflowSkillView template,String code,String raw,long limit) {
        String base=template.code();
        boolean free = StoryboardPromptLayout.isFree(code) && TenantStoryboardSkillPolicy.EDITABLE_CODES.contains(base);
        String scope=V1SkillLayout.CODE.equals(base)?"分镜 V1 创作章节及通用格式":base.endsWith("storyboard-production-v2")?"通用格式（未检查 V2 章节）":"通用格式及资产协议";
        SkillDocument system=parser.parse(base,template.content());
        if (free) scope = "自由正文（通用格式）";
        boolean plain=false; int shift=0;
        try {
            if(raw==null || raw.isBlank()) throw V1SkillLayout.invalid("请输入 Skill 正文");
            raw=raw.replace("\r\n","\n").replace('\r','\n');
            if(!raw.stripLeading().startsWith("---")) {
                String header=system.content().substring(0,system.content().indexOf("\n---\n",4)+5);
                shift=(int)header.chars().filter(c->c=='\n').count(); raw=header+raw; plain=true;
            }
            if(raw.getBytes(StandardCharsets.UTF_8).length>limit) throw V1SkillLayout.invalid("SKILL.md 超出允许的文件大小。");
            var doc=parser.parse(code,raw);
            if(doc.name().length()>200 || doc.description().length()>2000) throw V1SkillLayout.invalid("名称最多 200 字，描述最多 2000 字。");
            if(AssetExtractionSkillService.selectable(system)) TenantAssetExtractionSkillPolicy.validateContract(system,doc);
            List<SkillFormatIssue> issues=List.of();
            if(!free && V1SkillLayout.CODE.equals(base)) {
                var layout=new V1SkillLayout(system,doc); final int offset=plain?shift:0;
                issues=layout.issues().stream().map(i->new SkillFormatIssue(i.code(),i.message(),i.line()==null?null:i.line()-offset,i.column(),i.section(),i.expected(),i.actual(),i.insert(),i.beforeLine()==null?null:i.beforeLine()-offset)).toList();
            }
            return new Checked(new Result(scope,template.revision(),!free && V1SkillLayout.CODE.equals(base),issues.isEmpty(),issues),doc);
        } catch(BusinessException ex) {
            var issue=ex instanceof SkillHeaderSyntaxError e?SkillFormatIssue.error("YAML",e.getMessage(),e.line,e.column):SkillFormatIssue.error("FORMAT",ex.getMessage(),null,null);
            return new Checked(new Result(scope,template.revision(),false,false,List.of(issue)),null);
        }
    }
}
