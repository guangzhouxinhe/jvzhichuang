package com.antshorttv.workflowagent.run;

import static org.assertj.core.api.Assertions.*;
import com.antshorttv.workflowagent.tool.WorkflowToolRunState;
import org.junit.jupiter.api.Test;

class StoryboardLookupContractTest {
    private final WorkflowAgentRunContract contract = WorkflowAgentRunContract.forAgent("short-drama-storyboard");

    @Test void allowsRepeatedFrameLookupOnlyAfterPreparationAndBeforeSave() {
        var state = new WorkflowToolRunState();
        assertThatThrownBy(() -> contract.requireNext(state, "search_project_video_frames"));
        for (String tool : contract.preparationToolCodes()) {
            contract.requireNext(state, tool);
            state.recordSuccess(tool);
        }
        for (int page = 0; page < 3; page++) {
            contract.requireNext(state, "search_project_video_frames");
            state.recordSuccess("search_project_video_frames");
        }
        assertThatThrownBy(() -> contract.requireComplete(state));
        assertThatThrownBy(() -> contract.requireNext(state, "read_current_episode"));
        contract.requireNext(state, "save_episode_storyboards");
        state.recordSuccess("save_episode_storyboards");
        contract.requireComplete(state);
        assertThatThrownBy(() -> contract.requireNext(state, "search_project_video_frames"));
    }

    @Test void optionalLookupDoesNotChangeTheExistingSavePath() {
        var state = new WorkflowToolRunState();
        for (String tool : contract.requiredToolSequence()) {
            contract.requireNext(state, tool);
            state.recordSuccess(tool);
        }
        contract.requireComplete(state);
    }
}
