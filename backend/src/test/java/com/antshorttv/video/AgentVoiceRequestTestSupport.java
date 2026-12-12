package com.antshorttv.video;

import com.antshorttv.ai.AiModelEntity;
import com.antshorttv.ai.AiModelRoute;
import com.antshorttv.project.ProjectEntity;
import com.antshorttv.script.StoryboardEntity;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

public final class AgentVoiceRequestTestSupport {
    private AgentVoiceRequestTestSupport() {}

    public static Object prepare(AiVideoTaskService service, ProjectEntity project,
        StoryboardEntity storyboard, AiModelEntity model, String prompt) throws Exception {
        var request = new CreateAiVideoTaskRequest(storyboard.id, model.getId(), prompt,
            null, null, null, null, null, 13, "9:16", "720p", true, false, null, null, null, null, null);
        Object target = AopTestUtils.getUltimateTargetObject(service);
        return ReflectionTestUtils.invokeMethod(target,
            "prepareSeedanceRequest", project, storyboard, new AiModelRoute(model, null, null, null), request);
    }
}
