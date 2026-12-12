package com.antshorttv.workflowagent.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.antshorttv.rbac.ProjectPermissionGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

@EnabledIfSystemProperty(named = "references.mysql", matches = "true")
class StoryboardReferenceMySqlTest {
    private static final String SCHEMA = "reference_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String URL = "jdbc:mysql://127.0.0.1:13317/";
    private static final String OPTIONS = "?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8";
    private static JdbcTemplate admin;
    private static JdbcTemplate jdbc;
    private static DriverManagerDataSource source;
    private static boolean created;

    @BeforeAll
    static void migrateRealSchema() {
        admin = new JdbcTemplate(new DriverManagerDataSource(URL + "mysql" + OPTIONS, "root", ""));
        // Refuse to create or remove schemas on anything other than the isolated workspace instance.
        Path expectedData = Path.of("../.temp/reference-mysql-data").toAbsolutePath().normalize();
        Path actualData = Path.of(admin.queryForObject("select @@datadir", String.class)).toAbsolutePath().normalize();
        assertThat(actualData).isEqualTo(expectedData);
        assertThat(admin.queryForObject("select @@sql_mode", String.class))
            .contains("ONLY_FULL_GROUP_BY", "STRICT_TRANS_TABLES");
        admin.execute("create database `" + SCHEMA + "` character set utf8mb4 collate utf8mb4_0900_ai_ci");
        created = true;
        source = new DriverManagerDataSource(URL + SCHEMA + OPTIONS, "root", "");
        jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).locations("classpath:db/migration").target("187").load().migrate();
        jdbc.update("""
            insert into ai_workflow_agent
              (code,name,system_prompt,model_id,status,revision,max_steps,created_at,updated_at)
            values ('short-drama-storyboard','Reference test','CUSTOM RULE',
              (select min(id) from ai_model),'DISABLED',3,20,now(),now()),
              ('reference-other','Other test','OTHER RULE',
              (select min(id) from ai_model),'DISABLED',5,9,now(),now())
            """);
        jdbc.update("""
            insert into ai_workflow_agent_tool(agent_id,tool_code,created_at)
            select id,'save_episode_storyboards',now() from ai_workflow_agent where code='short-drama-storyboard'
            """);
        assertThat(Flyway.configure().dataSource(source).locations("classpath:db/migration")
            .target("190").load().migrate().migrationsExecuted).isEqualTo(3);
    }

    @AfterAll
    static void removeOnlyCreatedTestSchema() {
        if (created) admin.execute("drop database `" + SCHEMA + "`");
    }

    @Test
    void upgradesCustomAgentOnceWithoutChangingOtherAgents() {
        String prompt = jdbc.queryForObject(
            "select system_prompt from ai_workflow_agent where code='short-drama-storyboard'", String.class);
        assertThat(prompt).startsWith("CUSTOM RULE")
            .contains("[storyboard-reference-tools:v1]", "[storyboard-voice-reference:v1]");
        assertThat(jdbc.queryForObject(
            "select revision from ai_workflow_agent where code='short-drama-storyboard'", Long.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject(
            "select max_steps from ai_workflow_agent where code='short-drama-storyboard'", Integer.class)).isEqualTo(20);
        assertThat(jdbc.queryForList("""
            select t.tool_code from ai_workflow_agent_tool t join ai_workflow_agent a on a.id=t.agent_id
            where a.code='short-drama-storyboard'
            """, String.class)).containsExactlyInAnyOrder(
                "save_episode_storyboards", "search_project_video_frames", "search_voice_references");
        new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V188__storyboard_reference_tools.sql"),
            new ClassPathResource("db/migration/V189__storyboard_voice_reference_tool.sql")).execute(source);
        assertThat(jdbc.queryForObject(
            "select system_prompt from ai_workflow_agent where code='short-drama-storyboard'", String.class)).isEqualTo(prompt);
        assertThat(jdbc.queryForObject(
            "select revision from ai_workflow_agent where code='short-drama-storyboard'", Long.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("""
            select count(*) from ai_workflow_agent_tool t join ai_workflow_agent a on a.id=t.agent_id
            where a.code='short-drama-storyboard'
            """, Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject(
            "select system_prompt from ai_workflow_agent where code='reference-other'", String.class)).isEqualTo("OTHER RULE");
        assertThat(jdbc.queryForObject(
            "select revision from ai_workflow_agent where code='reference-other'", Long.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("""
            select count(*) from ai_workflow_agent_tool t join ai_workflow_agent a on a.id=t.agent_id
            where a.code='reference-other'
            """, Integer.class)).isZero();
        assertThat(Flyway.configure().dataSource(source).locations("classpath:db/migration")
            .target("190").load().migrate().migrationsExecuted).isZero();
    }

    @Test
    void filtersUnsafeVoicePathsBeforeCountingAndPagingWithCaseInsensitiveCollation() {
        insertProjectAudio(1, 1, 3, "ACTIVE", "materials/1/3/audio/original.wav");
        insertProjectAudio(2, 1, 4, "ACTIVE", "materials/1/4/audio/original.wav");
        insertProjectAudio(3, 1, 3, "DELETED", "materials/1/3/audio/deleted.wav");
        insertProjectAudio(4, 2, 3, "ACTIVE", "materials/2/3/audio/original.wav");
        int id = 100;
        for (String invalid : new String[] {
            "materials/1/4/audio.wav", "materials/2/3/audio.wav", "materials/1/3/../audio.wav",
            "materials/1/3/audio.wav?secret=value", "https://example.test/audio.wav",
            "materials/1/3/audio#fragment.wav", "materials/1/3/a\\b.wav", "Materials/1/3/audio.wav",
            "//materials/1/3/audio.wav", "materials/1/30/audio.wav"
        }) insertProjectAudio(id++, 1, 3, "ACTIVE", invalid);
        insertSystemAudio(10, "materials/0/system_audio/202612/" + "a".repeat(64) + "/v1/original.wav");
        insertSystemAudio(11, "materials/0/system_audio/202612/" + "b".repeat(64) + "/v1/original.WAV");
        insertSystemAudio(12, "materials/0/system_audio/202612/" + "C".repeat(64) + "/v1/original.wav");
        insertBoard(1000, 3, 4, 1);
        jdbc.update("""
            insert into ai_voice_task(id,tenant_id,project_id,storyboard_id,provider_code,model,voice_type,
              speaker_name,voice_id,text_content,speed,pitch,volume,status,created_by,created_at,updated_at)
            values(20,1,3,1000,'LOCAL','local','DIALOGUE','Speaker','local','Line',1,1,1,'SUCCESS',1,now(),now())
            """);
        jdbc.update("""
            insert into ai_voice_result(id,tenant_id,project_id,task_id,storyboard_id,audio_url,storage_path,
              duration_seconds,is_selected,status,created_at,updated_at)
            values(30,1,3,20,1000,'/audio','/materials/1/3/voice/original.wav',3,false,'ACTIVE',now(),now())
            """);
        var json = new ObjectMapper();
        var service = new VoiceReferenceCatalogService(jdbc, json, mock(ProjectPermissionGuard.class));
        var context = new ToolExecutionContext(1L, 2L, 3L, 4L, 5L, Set.of());
        String[] types = {"AI_VOICE_RESULT", "PROJECT_AUDIO_ASSET", "SYSTEM_AUDIO_ASSET"};
        long[] ids = {30, 1, 10};
        for (int page = 1; page <= 3; page++) {
            var result = service.search(context, json.createObjectNode().put("pageSize", 1).put("current", page));
            assertThat(result.path("total").asInt()).isEqualTo(3);
            assertThat(result.path("items").size()).isEqualTo(1);
            assertThat(result.path("items").get(0).path("resourceType").asText()).isEqualTo(types[page - 1]);
            assertThat(result.path("items").get(0).path("resourceId").asLong()).isEqualTo(ids[page - 1]);
            assertThat(result.path("hasMore").asBoolean()).isEqualTo(page < 3);
            assertThat(result.toString()).doesNotContain("storage_path", "materials/", "secret=value");
        }
        assertThat(service.search(context, json.createObjectNode().put("current", 4).put("pageSize", 1))
            .path("items").size()).isZero();
        assertThat(service.search(context, json.createObjectNode().put("resourceType", "AI_VOICE_RESULT")
            .put("resourceId", 30)).path("total").asInt()).isEqualTo(1);
        assertThat(service.search(context, json.createObjectNode().put("resourceType", "SYSTEM_AUDIO_ASSET")
            .put("resourceId", 30)).path("total").asInt()).isZero();
        jdbc.update("update ai_voice_task set deleted_at=now() where id=20");
        assertThat(service.search(context, json.createObjectNode()).path("total").asInt()).isEqualTo(2);
        jdbc.update("update ai_voice_task set deleted_at=null where id=20");
        jdbc.update("update storyboard set deleted_at=now() where id=1000");
        assertThat(service.search(context, json.createObjectNode()).path("total").asInt()).isEqualTo(2);
    }

    @Test
    void completeRunRequiresEveryCurrentMemberAndDocument() {
        var service = new StoryboardToolDataService(jdbc, new ObjectMapper(), null, null);
        assertThat(service.hasCompleteRunSet(1L, 7L, 8L, 9L)).isFalse();
        insertBoard(2000, 7, 8, 1);
        insertBoard(2001, 7, 8, 2);
        jdbc.update("""
            insert into storyboard_run_member(tenant_id,project_id,episode_id,run_id,storyboard_id,created_at)
            values(1,7,8,9,2000,now()),(1,7,8,9,2001,now())
            """);
        assertThat(service.hasCompleteRunSet(1L, 7L, 8L, 9L)).isTrue();
        assertThat(service.hasCompleteRunSet(2L, 7L, 8L, 9L)).isFalse();
        jdbc.update("update storyboard set prompt_document_json=null where id=2001");
        assertThat(service.hasCompleteRunSet(1L, 7L, 8L, 9L)).isFalse();
        jdbc.update("update storyboard set prompt_document_json='{}',deleted_at=now() where id=2001");
        assertThat(service.hasCompleteRunSet(1L, 7L, 8L, 9L)).isFalse();
        jdbc.update("update storyboard set deleted_at=null where id=2001");
        insertBoard(2002, 7, 8, 3);
        assertThat(service.hasCompleteRunSet(1L, 7L, 8L, 9L)).isFalse();
    }

    private void insertProjectAudio(int id, int tenant, int project, String status, String path) {
        jdbc.update("""
            insert into project_audio_asset(id,tenant_id,project_id,name,upload_session_token,storage_path,
              mime_type,file_size,duration_seconds,status,created_by,created_at,updated_at)
            values(?,?,?,'Local',?,?,'audio/wav',100,2,?,1,now(),now())
            """, id, tenant, project, "upload-" + id, path, status);
    }

    private void insertSystemAudio(int id, String path) {
        jdbc.update("""
            insert into system_audio_asset(id,name,source_path,content_sha256,storage_path,mime_type,
              file_size,duration_seconds,status,created_at,updated_at)
            values(?,'System','fixture',?,?,'audio/wav',100,3,'ACTIVE',now(),now())
            """, id, String.format("%064d", id), path);
    }

    private void insertBoard(int id, int project, int episode, int shot) {
        jdbc.update("""
            insert into storyboard(id,tenant_id,project_id,episode_id,episode_no,shot_no,visual_description,
              status,shot_plan_json,prompt_document_json,created_by,created_at,updated_at)
            values(?,1,?,?,2,?,'Frame','DRAFT','{}','{}',1,now(),now())
            """, id, project, episode, shot);
    }
}
