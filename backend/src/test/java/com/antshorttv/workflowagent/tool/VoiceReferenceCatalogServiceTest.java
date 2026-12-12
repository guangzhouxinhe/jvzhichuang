package com.antshorttv.workflowagent.tool;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.antshorttv.rbac.ProjectPermissionGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class VoiceReferenceCatalogServiceTest {
    @Test
    void scopesAndPagesStableIdentitiesWithoutExposingStorage() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:voices" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("create table project_audio_asset(id bigint,tenant_id bigint,project_id bigint,name varchar,duration_seconds decimal,status varchar,storage_path varchar)");
        jdbc.execute("create table system_audio_asset(id bigint,name varchar,duration_seconds decimal,status varchar,storage_path varchar)");
        jdbc.execute("create table ai_voice_result(id bigint,tenant_id bigint,project_id bigint,task_id bigint,storyboard_id bigint,duration_seconds decimal,status varchar,storage_path varchar)");
        jdbc.execute("create table ai_voice_task(id bigint,tenant_id bigint,project_id bigint,speaker_name varchar,deleted_at timestamp)");
        jdbc.execute("create table storyboard(id bigint,tenant_id bigint,project_id bigint,episode_no int,shot_no int,deleted_at timestamp)");
        jdbc.update("insert into project_audio_asset values(1,1,3,'Local',2,'ACTIVE','private.wav'),(2,1,4,'Foreign',2,'ACTIVE','foreign.wav'),(3,1,3,'Deleted',2,'DELETED','deleted.wav')");
        jdbc.update("insert into system_audio_asset values(4,'System',3,'ACTIVE','system.wav')");
        jdbc.update("update project_audio_asset set storage_path='materials/1/3/audio/original.wav' where id=1");
        jdbc.update("update system_audio_asset set storage_path=? where id=4",
            "materials/0/system_audio/202612/" + "a".repeat(64) + "/v1/original.wav");
        for (String invalid : new String[] {"materials/1/4/audio.wav", "materials/2/3/audio.wav",
            "materials/1/3/../audio.wav", "materials/1/3/audio.wav?token=private",
            "https://example.test/audio.wav", "materials/1/3/audio#fragment.wav", "materials/1/3/a\\b.wav"}) {
            jdbc.update("insert into project_audio_asset values(99,1,3,'Invalid',2,'ACTIVE',?)", invalid);
        }
        jdbc.update("insert into system_audio_asset values(99,'Invalid system',3,'ACTIVE','materials/1/3/audio.wav')");
        var permissions = mock(ProjectPermissionGuard.class);
        var json = new ObjectMapper();
        var service = new VoiceReferenceCatalogService(jdbc, json, permissions);
        var context = new ToolExecutionContext(1L, 2L, 3L, 4L, 5L, Set.of());
        var first = service.search(context, json.createObjectNode().put("pageSize", 1));
        assertThat(first.path("total").asInt()).isEqualTo(2);
        assertThat(first.path("hasMore").asBoolean()).isTrue();
        assertThat(first.path("items").get(0).path("resourceId").asLong()).isEqualTo(1);
        assertThat(first.toString()).doesNotContain("private.wav", "Foreign", "Deleted");
        var second = service.search(context, json.createObjectNode().put("pageSize", 1).put("current", 2));
        assertThat(second.path("items").get(0).path("resourceType").asText()).isEqualTo("SYSTEM_AUDIO_ASSET");
        assertThat(second.path("hasMore").asBoolean()).isFalse();
        jdbc.update("insert into storyboard values(10,1,3,2,4,null),(11,1,3,2,5,current_timestamp)");
        jdbc.update("insert into ai_voice_task values(20,1,3,'Speaker',null),(21,1,3,'Retired task',current_timestamp)");
        jdbc.update("insert into ai_voice_result values(30,1,3,20,10,3,'ACTIVE','voice.wav'),(31,1,3,21,10,3,'ACTIVE','retired.wav'),(32,1,3,20,11,3,'ACTIVE','retired-board.wav'),(33,2,3,20,10,3,'ACTIVE','foreign.wav')");
        jdbc.update("update ai_voice_result set storage_path='/materials/1/3/voice/original.wav' where id=30");
        var generated = service.search(context, json.createObjectNode());
        assertThat(generated.path("total").asInt()).isEqualTo(3);
        assertThat(generated.path("items").get(0).path("resourceType").asText()).isEqualTo("AI_VOICE_RESULT");
        assertThat(generated.path("items").get(0).path("resourceId").asLong()).isEqualTo(30);
        assertThat(generated.path("items").get(0).path("name").asText()).contains("Speaker", "EP2", "4");
        var exact = service.search(context, json.createObjectNode()
            .put("resourceType", "AI_VOICE_RESULT").put("resourceId", 30));
        assertThat(exact.path("total").asInt()).isEqualTo(1);
        assertThat(exact.path("items").get(0).path("resourceId").asLong()).isEqualTo(30);
        assertThat(service.search(context, json.createObjectNode()
            .put("resourceType", "PROJECT_AUDIO_ASSET").put("resourceId", 30)).path("total").asInt()).isZero();
        assertThatThrownBy(() -> service.search(context, json.createObjectNode().put("resourceType", "OTHER")))
            .hasMessageContaining("参数");
        assertThatThrownBy(() -> service.search(context, json.createObjectNode().put("projectId", 4)))
            .hasMessageContaining("参数");
        doThrow(new IllegalStateException("denied")).when(permissions).require(1L, 3L, "AI_VOICE_TASK:VIEW");
        assertThatThrownBy(() -> service.search(context, json.createObjectNode())).hasMessage("denied");
        var background = new ToolExecutionContext(1L, 2L, 3L, 4L, 5L, 6L, null, 7L,
            8L, 9L, 1, Set.of("MENU:SHORT_DRAMA_CREATION"), null, new WorkflowToolRunState());
        assertThat(service.search(background, json.createObjectNode()).path("total").asInt()).isEqualTo(3);
        var incomplete = new ToolExecutionContext(1L, 2L, 3L, 4L, 5L, 6L, null, 7L,
            8L, null, 1, Set.of("MENU:SHORT_DRAMA_CREATION"), null, new WorkflowToolRunState());
        assertThatThrownBy(() -> service.search(incomplete, json.createObjectNode())).hasMessage("denied");
        var unauthorized = new ToolExecutionContext(1L, 2L, 3L, 4L, 5L, 6L, null, 7L,
            8L, 9L, 1, Set.of(), null, new WorkflowToolRunState());
        assertThatThrownBy(() -> service.search(unauthorized, json.createObjectNode())).hasMessage("denied");
        var operationOnly = new ToolExecutionContext(1L, 2L, 3L, 4L, 5L, 6L, null, 7L,
            8L, 9L, 1, Set.of("AI_VOICE_TASK:VIEW"), null, new WorkflowToolRunState());
        assertThatThrownBy(() -> service.search(operationOnly, json.createObjectNode())).hasMessage("denied");
    }
}
