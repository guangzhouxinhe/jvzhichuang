package com.antshorttv.workflowagent.agent;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class StoryboardAgentBootstrap extends AbstractAnalysisAgentBootstrap {
    public static final String AGENT_CODE = "short-drama-storyboard";
    public static final String SKILL_CODE = "short-drama-storyboard-production";
    public static final List<String> SKILLS = List.of(SKILL_CODE);
    public static final List<String> TOOLS = List.of(
        "read_current_episode",
        "read_adjacent_episodes",
        "read_script_analysis",
        "read_project_context",
        "read_script_assets",
        "search_project_video_frames",
        "search_voice_references",
        "save_episode_storyboards");

    public StoryboardAgentBootstrap(
        WorkflowAgentRepository repository,
        WorkflowAgentService service,
        JdbcTemplate jdbc
    ) {
        super(repository, service, jdbc);
    }

    @Override protected String agentCode() { return AGENT_CODE; }

    @Override protected WorkflowAgentCommand definition(Long modelId) {
        return new WorkflowAgentCommand(
            AGENT_CODE, "分镜规划", "按当前有效剧集规划并正式保存完整多镜头视频分镜。",
            "服务端已准备完整可信上下文。严格按项目所选 Skill 用 schemaVersion 3 完成整集分镜；每条提交 sourceTo，按所选 Skill 提交逐镜 sourceAnchor，组织站位、动作、表演、情绪和运镜。用 assetKey、可选 variantKey、role 和 sourceName 提交实际使用的结构化素材引用。编号、锚点、时长和声音归属由后端规范化，可信原文由后端派生，不要枚举 soundSegmentIds。需要已有截图时可调用 search_project_video_frames，明确选定的sourceId写入对应分镜videoFrameIds；不凭元数据猜测画面，不编造ID。需要明确指定音色时可调用 search_voice_references，将查询所得resourceType/resourceId与原文声音段sourceSegmentId写入对应分镜voiceReferences；无明确需求则省略并继承，不凭元数据声称已试听，不修改角色默认音色。最后调用 save_episode_storyboards，并以保存成功作为终止动作。",
            modelId, new BigDecimal("0.300"), 16384, 14, "ENABLED", SKILLS, TOOLS);
    }
}
