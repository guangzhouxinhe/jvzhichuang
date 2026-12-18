package com.antshorttv.workflowagent.skill;

import com.antshorttv.workflowagent.run.WorkflowAgentSkillSnapshot;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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

    public String adaptSystemPrompt(String prompt) {
        return prompt.replace("内部镜头可提交 sourceAnchor", "内部镜头逐镜提交 sourceAnchor")
            .replace("将表演、情绪和运镜分别写入对应字段。", "将表演、可见情绪和运镜合并写入 action。");
    }

    public JsonNode saveSchema(JsonNode original) {
        JsonNode schema = original.deepCopy();
        ObjectNode shot = (ObjectNode) schema.at("/properties/storyboards/items/properties/shots/items");
        shot.withArray("required").add("shotNo").add("durationSeconds").add("sourceAnchor");
        ObjectNode fields = (ObjectNode) shot.get("properties");
        fields.remove(List.of("camera", "performance", "emotion"));
        ((ObjectNode) fields.get("sourceAnchor")).put("description", "每镜必填的可信累计截止段，非递减，末镜等于 sourceTo。");
        ((ObjectNode) fields.get("positioning")).put("description", "仅起幅方位、朝向和简短环境参照。");
        ((ObjectNode) fields.get("action")).put("description", "景别／必要角度｜固定镜头或具体运镜。主体动作、表演、口型与可见情绪。");
        return schema;
    }

    public String agentInstruction() {
        return """

            # 当前团队 Skill 的镜头提示词格式
            本次是平台正式拆镜，提交 save_episode_storyboards 的 schemaVersion 3。
            positioning 只写起幅方位、朝向及简短环境参照。action 以「景别／必要角度｜固定镜头或具体运镜。」开头，
            接姿态、持物、核心动作、重要接触结果，用眼神、表情和动作表现情绪。省略 camera、performance、emotion。
            每镜提交 shotNo、durationSeconds 和非递减的 sourceAnchor（累计截止段），末镜锚点等于 sourceTo。
            先按原文声音段预算整句时间，再组合连续镜头。按所选 Skill 核对单镜时长和分镜整数秒合计，不凑镜数。
            原文对白、旁白和内心独白仍由服务端按原文锚点派生，不在 action 中重复，也不提交成品提示词。
            """;
    }
}
