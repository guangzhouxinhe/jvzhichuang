package com.antshorttv.workflowagent.skill;

import com.antshorttv.project.ProjectMapper;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TenantAssetExtractionFingerprintTest {
    @Test void teamRevisionChangesFingerprintWithoutAffectingOtherTeamsAndResetRestoresSystem() {
        var files = mock(FileSkillRepository.class);
        var teams = mock(TenantWorkflowSkillRepository.class);
        String code = AssetExtractionSkillService.DEFAULT;
        when(files.get(code)).thenReturn(new SkillDocument(code, "name", "description", "body", "body", "system"));
        when(files.get("short-drama-analysis-foundation")).thenReturn(
            new SkillDocument("short-drama-analysis-foundation", "base", "base", "body", "body", "base-revision"));
        when(teams.find(1L, code)).thenReturn(Optional.empty());
        when(teams.find(2L, code)).thenReturn(Optional.empty());
        var service = new AssetExtractionSkillService(files, mock(ProjectMapper.class), teams);
        String baseline = service.fingerprint(1L, null);
        var override = mock(WorkflowSkillView.class);
        when(override.revision()).thenReturn("team-revision-one", "team-revision-two");
        when(teams.find(1L, code)).thenReturn(Optional.of(override));
        String first = service.fingerprint(1L, null);
        assertThat(first).isNotEqualTo(baseline);
        assertThat(service.fingerprint(1L, null)).isNotEqualTo(first);
        assertThat(service.fingerprint(2L, null)).isEqualTo(baseline);
        when(teams.find(1L, code)).thenReturn(Optional.empty());
        assertThat(service.fingerprint(1L, null)).isEqualTo(baseline);
    }
}
