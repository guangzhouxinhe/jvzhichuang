package com.antshorttv.workflowagent.skill;

import com.antshorttv.workflowagent.run.WorkflowAgentSkillSnapshot;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.regex.Pattern;

public record StoryboardPromptLayout(String constraints, boolean freeform) {
    public static final String FREE_PREFIX = "variant-free-";
    public StoryboardPromptLayout(String constraints) { this(constraints, false); }

    public static boolean isFree(String code) {
        return code != null && code.startsWith(FREE_PREFIX);
    }
    public static final String RUN_STATE_KEY = "storyboardPromptLayout";

    // Match the supported layout only inside the selected Skill's fenced prompt example.
    private static final Pattern TEXT_BLOCK = Pattern.compile("(?ms)^```text\\h*\\R(.*?)^```\\h*$");
    private static final Pattern TEMPLATE = Pattern.compile(
        "(?ms)\\A素材绑定[：:]\\h*\\R.*?^###\\h+画面描写\\h*\\R"
            + ".*?^\\[站位\\][^\\r\\n]*\\R\\[动作\\][^\\r\\n]*\\R\\[对白\\][^\\r\\n]*\\R"
            + "\\s*^贯穿约束词[：:]\\h*\\R(.+)\\z");

    public static StoryboardPromptLayout resolve(List<WorkflowAgentSkillSnapshot> snapshots) {
        for (var skill : snapshots) {
            if ("TENANT".equals(skill.scope()) && isFree(skill.code())
                && skill.templateCode() != null && TenantStoryboardSkillPolicy.EDITABLE_CODES.contains(skill.templateCode()))
                return new StoryboardPromptLayout("", true);
        }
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
        if (freeform) return "使用授权的可信剧集上下文完成整集分镜。按团队 Skill 创作正文，保存格式仅遵守自由正文协议。"
            + "按需查询授权素材、截图和音色，最后调用 save_episode_storyboards，以保存成功作为终止动作。";
        return prompt.replace("内部镜头可提交 sourceAnchor", "内部镜头逐镜提交 sourceAnchor")
            .replace("将表演、情绪和运镜分别写入对应字段。", "将表演、可见情绪和运镜合并写入 action。");
    }

    public JsonNode saveSchema(JsonNode original) {
        JsonNode schema = original.deepCopy();
        ObjectNode shot = (ObjectNode) schema.at("/properties/storyboards/items/properties/shots/items");
        if (freeform) {
            ((ObjectNode) schema.at("/properties/schemaVersion")).put("minimum", 4).put("maximum", 4);
            var board = (ObjectNode) schema.at("/properties/storyboards/items/properties");
            board.remove(List.of("time", "lighting"));
            for (String key : List.of("opening", "ending"))
                board.putObject(key).put("type", "string").put("maxLength", 4000);
            shot.putArray("required").add("shotNo").add("durationSeconds").add("sourceAnchor").add("content");
            var fields = (ObjectNode) shot.get("properties");
            fields.retain("shotNo", "durationSeconds", "sourceAnchor");
            ((ObjectNode) fields.get("sourceAnchor")).put("description", "累计截止段，非递减，末镜等于 sourceTo。");
            var part = fields.putObject("content").put("type", "array").put("minItems", 1).put("maxItems", 200)
                .putObject("items").put("type", "object").put("additionalProperties", false)
                .put("description", "每项仅一个键：text、assetKey 或 soundId。").putObject("properties");
            for (String key : List.of("text", "assetKey", "soundId"))
                part.putObject(key).put("type", "string").put("minLength", 1).put("maxLength", key.equals("text") ? 4000 : 64);
            return schema;
        }
        shot.withArray("required").add("shotNo").add("durationSeconds").add("sourceAnchor");
        ObjectNode fields = (ObjectNode) shot.get("properties");
        fields.remove(List.of("camera", "performance", "emotion"));
        ((ObjectNode) fields.get("sourceAnchor")).put("description", "每镜必填的可信累计截止段，非递减，末镜等于 sourceTo。");
        ((ObjectNode) fields.get("positioning")).put("description", "仅起幅方位、朝向和简短环境参照。");
        ((ObjectNode) fields.get("action")).put("description", "景别／必要角度｜固定镜头或具体运镜。主体动作、表演、口型与可见情绪。");
        return schema;
    }

    public String agentInstruction() {
        if (freeform) return """

            # 自由正文协议
            仅提交 schemaVersion 4、原样 episodeFingerprint 和完整 storyboards。逐条提交连续 storyboardNo、
            累计截止段 sourceTo、usedAssetKeys（按目录提交 assetKey、具体 variantKey、role、sourceName）和 shots。
            可选 opening、ending 为开场和结尾文字。素材区、镜号、时长由系统排版，不写入正文。
            每镜按序提交 shotNo、durationSeconds、非递减累计截止段 sourceAnchor（末镜等于 sourceTo）和有序 content。
            按团队示例原样保留栏目、顺序、换行或散文。每段仅一个键：{"text":"创作文字或环境声"}、
            {"assetKey":"c_1"}（本条已列素材，代替人名等）、{"soundId":"S0002"}（本镜覆盖的原文人声）。
            示例键请替换为可信目录实际值。原文人声按原序各引用一次，外层栏目写在前一段文字，不抄台词，不造人声。
            不提交旧创作字段、图片编号、网址或编辑器节点。整条时长遵守本次服务端分镜上限。
            """;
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
