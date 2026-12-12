package com.antshorttv.workflowagent.agent;

import static org.assertj.core.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class StoryboardReferenceMigrationTest {
    @Test void upgradesExistingStoryboardAgentWithoutReplacingCustomPromptOrDuplicatingGrant() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:upgrade" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("create table ai_workflow_agent(id bigint,code varchar,system_prompt varchar,revision int,max_steps int,updated_at timestamp)");
        jdbc.execute("create table ai_workflow_agent_tool(agent_id bigint,tool_code varchar,created_at timestamp)");
        jdbc.update("insert into ai_workflow_agent values(1,'short-drama-storyboard','CUSTOM RULE',3,20,now()),(2,'other','OTHER RULE',1,5,now())");
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V188__storyboard_reference_tools.sql"));
        migration.execute(source);
        migration.execute(source);
        assertThat(jdbc.queryForObject("select count(*) from ai_workflow_agent_tool where agent_id=1 and tool_code='search_project_video_frames'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select system_prompt from ai_workflow_agent where id=1", String.class)).startsWith("CUSTOM RULE");
        assertThat(jdbc.queryForObject("select max_steps from ai_workflow_agent where id=1", Integer.class)).isEqualTo(20);
        assertThat(jdbc.queryForObject("select revision from ai_workflow_agent where id=1", Integer.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject("select system_prompt from ai_workflow_agent where id=2", String.class)).isEqualTo("OTHER RULE");
    }
}
