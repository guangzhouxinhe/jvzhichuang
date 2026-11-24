package com.antshorttv.workflowagent.skill;

import com.antshorttv.common.BusinessException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class TenantAssetExtractionSkillPolicyTest {
    private SkillDocument document(String purpose, String contract) {
        return new SkillDocument("custom-extraction", "方案", "描述", "正文", "正文", "revision", purpose, contract);
    }

    @Test void onlyExtractionAgentCanLoadSystemDeclaredSchemes() {
        var scheme = document("asset-extraction", "complete");
        assertThat(TenantAssetExtractionSkillPolicy.canOverride(AssetExtractionSkillService.AGENT, scheme)).isTrue();
        assertThat(TenantAssetExtractionSkillPolicy.canOverride("short-drama-storyboard", scheme)).isFalse();
        assertThat(TenantAssetExtractionSkillPolicy.canOverride(AssetExtractionSkillService.AGENT,
            document(null, "legacy"))).isFalse();
    }

    @Test void teamCannotDowngradeContractOrChangePurpose() {
        var system = document("asset-extraction", "complete");
        assertThatCode(() -> TenantAssetExtractionSkillPolicy.validateContract(system,
            document("asset-extraction", "complete"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> TenantAssetExtractionSkillPolicy.validateContract(system,
            document("asset-extraction", "legacy"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> TenantAssetExtractionSkillPolicy.validateContract(system,
            document(null, "complete"))).isInstanceOf(BusinessException.class);
    }
}
