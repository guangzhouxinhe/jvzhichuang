package com.antshorttv.workflowagent.skill;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class SkillFormatCheckTest {
    final SkillDocumentParser parser=new SkillDocumentParser();
    String system() throws Exception {return Files.readString(Path.of("skills",V1SkillLayout.CODE,"SKILL.md"));}
    SkillFormatCheck.Result check(String raw) throws Exception {return SkillFormatCheck.inspect(parser,new WorkflowSkillView(V1SkillLayout.CODE,"分镜","模板",system(),"rev",List.of()),V1SkillLayout.CODE,raw,1048576).result();}
    @Test void malformedHeaderHasVisibleCoordinatesAndNeverAllowsOrganize() throws Exception {
        var result=check("---\nname: team\ndescription: [a,,b]\n---\n正文");var issue=result.issues().get(0);
        assertEquals("YAML",issue.code());assertEquals(3,issue.line());assertTrue(issue.column()>0);assertFalse(result.canOrganize());
    }
    @Test void insertMissingSectionBeforeNextHeadingRestoresValidity() throws Exception {
        var raw=system().replaceFirst("(?s)## 7\\..*?(?=## 8\\.)",""); var result=check(raw);assertTrue(result.canOrganize());assertFalse(result.valid());
        var issue=result.issues().get(0);assertEquals("MISSING",issue.code()); var lines=new java.util.ArrayList<>(List.of(raw.split("\\n",-1)));lines.add(issue.beforeLine()-1,issue.insert()+"\n");assertTrue(check(String.join("\n",lines)).valid());
    }
    @Test void codeExampleIsNotADuplicateHeading() throws Exception {assertTrue(check(system()+"\n```md\n## 7. 字段映射与正式保存\n```\n").valid());}
}
