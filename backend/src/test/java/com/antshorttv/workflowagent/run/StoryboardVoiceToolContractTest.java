package com.antshorttv.workflowagent.run;

import static org.assertj.core.api.Assertions.*;

import com.antshorttv.workflowagent.tool.WorkflowToolRunState;
import org.junit.jupiter.api.Test;

class StoryboardVoiceToolContractTest {
    @Test
    void allowsVoicePaginationOnlyAfterContextAndBeforeSaving() {
        var contract = WorkflowAgentRunContract.forAgent("short-drama-storyboard");
        var state = new WorkflowToolRunState();
        assertThatThrownBy(() -> contract.requireNext(state, "search_voice_references"))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        contract.preparationToolCodes().forEach(state::recordSuccess);
        contract.requireNext(state, "search_voice_references");
        state.recordSuccess("search_voice_references");
        contract.requireNext(state, "search_voice_references");
        contract.requireNext(state, "save_episode_storyboards");
        state.recordSuccess("save_episode_storyboards");
        assertThatThrownBy(() -> contract.requireNext(state, "search_voice_references"))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
    }
}
