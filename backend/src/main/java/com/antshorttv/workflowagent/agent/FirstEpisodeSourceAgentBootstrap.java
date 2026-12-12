package com.antshorttv.workflowagent.agent;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class FirstEpisodeSourceAgentBootstrap extends AbstractAnalysisAgentBootstrap {
    public static final String AGENT_CODE = "short-drama-first-episode-source-classifier";

    public FirstEpisodeSourceAgentBootstrap(WorkflowAgentRepository repository, WorkflowAgentService service, JdbcTemplate jdbc) {
        super(repository, service, jdbc);
    }

    @Override protected String agentCode() { return AGENT_CODE; }

    @Override protected WorkflowAgentCommand definition(Long modelId) {
        return new WorkflowAgentCommand(AGENT_CODE, "首集剧本段落分类",
            "仅用于首集分镜生成和重生时的模糊开头；默认停用。模型须与该次分镜任务一致。",
            """
            判断开头连续的非剧情资料在哪里结束。简介、梗概、人物设定等不属于表演正文，不能把人名加冒号的介绍误判成对白。
            必须保留最早实际发生的剧情，包括集标题前的序幕、冷开场、动作、对白、旁白和内心独白，即使没有标题。
            如果从第一行起就是剧情，选择第一行；无法可靠定位则弃权。
            """, modelId, BigDecimal.ZERO, 256, 1, "DISABLED", List.of(), List.of());
    }
}
