package com.antshorttv.workflowagent.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class StoryboardVoiceMigrationTest {
    @Test
    void upgradesOnlyStoryboardAgentsWithoutDuplicatingBindingsOrInstructions() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:voiceMigration" + UUID.randomUUID(), "sa", "");
        try (var connection = source.getConnection()) {
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("create table ai_workflow_agent(id bigint primary key,code varchar,revision int,max_steps int,updated_at timestamp,system_prompt varchar)");
            jdbc.execute("create table ai_workflow_agent_tool(agent_id bigint,tool_code varchar,created_at timestamp,unique(agent_id,tool_code))");
            jdbc.update("insert into ai_workflow_agent values(1,'short-drama-storyboard',3,8,null,'Custom creative rules'),(2,'other-agent',5,9,null,'Other rules')");
            jdbc.update("insert into ai_workflow_agent_tool values(1,'save_episode_storyboards',current_timestamp)");
            var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V189__storyboard_voice_reference_tool.sql"));
            migration.execute(source);
            String prompt = jdbc.queryForObject("select system_prompt from ai_workflow_agent where id=1", String.class);
            assertThat(prompt).startsWith("Custom creative rules").contains("voiceReferences");
            assertThat(jdbc.queryForObject("select revision from ai_workflow_agent where id=1", Integer.class)).isEqualTo(4);
            assertThat(jdbc.queryForObject("select max_steps from ai_workflow_agent where id=1", Integer.class)).isEqualTo(14);
            assertThat(jdbc.queryForList("select tool_code from ai_workflow_agent_tool where agent_id=1", String.class))
                .containsExactlyInAnyOrder("save_episode_storyboards", "search_voice_references");
            migration.execute(source);
            assertThat(jdbc.queryForObject("select system_prompt from ai_workflow_agent where id=1", String.class)).isEqualTo(prompt);
            assertThat(jdbc.queryForObject("select revision from ai_workflow_agent where id=1", Integer.class)).isEqualTo(4);
            assertThat(jdbc.queryForObject("select count(*) from ai_workflow_agent_tool where agent_id=1", Integer.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select system_prompt from ai_workflow_agent where id=2", String.class)).isEqualTo("Other rules");
            assertThat(jdbc.queryForObject("select count(*) from ai_workflow_agent_tool where agent_id=2", Integer.class)).isZero();
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
