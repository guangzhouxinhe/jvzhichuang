package com.antshorttv.workflowagent.tool;

import com.fasterxml.jackson.databind.ObjectMapper;

public final class SplitToolFixture {
    public static WorkflowToolDefinition save(ScreenplayToolDataService data, ObjectMapper json) {
        return new ScreenplayToolConfiguration().saveEpisodeSplittingTool(data, json);
    }
}
