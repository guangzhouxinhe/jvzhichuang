package com.antshorttv.workflowagent.skill;

import com.antshorttv.workflowagent.run.WorkflowAgentSkillSnapshot;
import java.util.List;
import java.util.regex.Pattern;

public record StoryboardPromptLayout(String constraints) {
    public static final String RUN_STATE_KEY = "storyboardPromptLayout";

    // Match the supported layout only inside the selected Skill's fenced prompt example.
    private static final Pattern TEXT_BLOCK = Pattern.compile("(?ms)^```text\\h*\\R(.*?)^```\\h*$");
    private static final Pattern TEMPLATE = Pattern.compile(
        "(?ms)\\A素材绑定[：:]\\h*\\R.*?^###\\h+画面描写\\h*\\R"
            + ".*?^\\[站位\\][^\\r\\n]*\\R\\[动作\\][^\\r\\n]*\\R\\[对白\\][^\\r\\n]*\\R"
            + "\\s*^贯穿约束词[：:]\\h*\\R(.+)\\z");

    public static StoryboardPromptLayout resolve(List<WorkflowAgentSkillSnapshot> snapshots) {
        for (var skill : snapshots) {
            if (!"TENANT".equals(skill.scope()) || skill.content() == null) continue;
            var blocks = TEXT_BLOCK.matcher(skill.content());
            while (blocks.find()) {
                var template = TEMPLATE.matcher(blocks.group(1));
                if (template.matches() && !template.group(1).isBlank()) {
                    return new StoryboardPromptLayout(template.group(1).strip());
                }
            }
        }
        return null;
    }

    public String agentInstruction() {
        return """

            # 当前团队 Skill 的镜头提示词格式
            本次仍提交 save_episode_storyboards 的 schemaVersion 3。每个内部镜头把景别、机位或运镜、
            主体动作、表演和可见情绪合并写入 action，站位单独写 positioning。
            省略可选字段 camera、performance、emotion；此规则覆盖上文分别填写这三个字段的要求。
            原文对白、旁白和内心独白仍由服务端按原文锚点派生，不在 action 中重复，也不提交成品提示词。
            """;
    }
}
