package com.antshorttv.workflowagent.skill;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import java.util.Objects;

/** Team customization changes instructions, never the system-owned extraction contract. */
public final class TenantAssetExtractionSkillPolicy {
    private TenantAssetExtractionSkillPolicy() { }

    public static boolean canOverride(String agentCode, SkillDocument system) {
        return AssetExtractionSkillService.AGENT.equals(agentCode)
            && AssetExtractionSkillService.selectable(system);
    }

    public static void validateContract(SkillDocument system, SkillDocument team) {
        if (!Objects.equals(system.purpose(), team.purpose())
            || !Objects.equals(system.promptContract(), team.promptContract())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                "团队不能修改系统资产解析方案的 purpose 或 promptContract。");
        }
    }
}
