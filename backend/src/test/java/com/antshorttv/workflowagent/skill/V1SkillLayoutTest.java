package com.antshorttv.workflowagent.skill;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class V1SkillLayoutTest {
    final SkillDocumentParser parser = new SkillDocumentParser();
    SkillDocument doc(String raw) { return parser.parse(V1SkillLayout.CODE,raw); }
    String source() throws Exception { return Files.readString(Path.of("skills",V1SkillLayout.CODE,"SKILL.md")); }
    @Test void restoresSaveContractKeepsTeamLimitsAndIsIdempotent() throws Exception {
        String s=source(); String raw=s.replaceFirst("(?s)## 7\\..*?(?=## 8\\.)", "每秒不超过三个字，色温 3500K。\n\n");
        var layout=new V1SkillLayout(doc(s),doc(raw));
        assertEquals(List.of("字段映射与正式保存"),layout.addedSections());
        assertEquals(List.of("每秒不超过三个字，色温 3500K。"),layout.paragraphs());
        assertThrows(RuntimeException.class,layout::requireAligned);
        String candidate=layout.render(List.of(5)); var second=new V1SkillLayout(doc(s),doc(candidate));
        assertTrue(second.unchanged()); assertEquals(candidate,second.render(List.of()));
        assertTrue(candidate.contains("每秒不超过三个字，色温 3500K。"));
    }
    @Test void nameOnlyNeedsNoModelAndDuplicateHeadingsAreRejected() throws Exception {
        var s=source(); assertTrue(new V1SkillLayout(doc(s), doc(s.replace("name: 短剧分镜制作","name: 团队版"))).unchanged());
        assertThrows(RuntimeException.class,()->new V1SkillLayout(doc(s),doc(s+"\n## 7. 字段映射与正式保存\n")).requireAligned());
    }
}
