package com.antshorttv.workflowagent.tool;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.antshorttv.rbac.ProjectPermissionGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class VideoFrameCatalogServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ProjectPermissionGuard permissions = mock(ProjectPermissionGuard.class);
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
        "jdbc:h2:mem:frames" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
    private final VideoFrameCatalogService service = new VideoFrameCatalogService(jdbc, json, permissions);
    private final ToolExecutionContext context = new ToolExecutionContext(1L, 2L, 3L, 4L, 5L, Set.of());

    @BeforeEach void setup() {
        jdbc.execute("create table storyboard(id bigint,tenant_id bigint,project_id bigint,episode_no int,shot_no int,deleted_at timestamp)");
        jdbc.execute("create table ai_image_result(id bigint,tenant_id bigint,project_id bigint,target_type varchar,target_id bigint,status varchar,storage_path varchar)");
        jdbc.execute("create table video_frame_capture(image_result_id bigint,tenant_id bigint,project_id bigint,storyboard_id bigint,source_video_result_id bigint,frame_time_seconds decimal(10,3))");
        jdbc.update("insert into storyboard values(10,1,3,7,2,null),(11,1,9,8,3,null)");
        jdbc.update("insert into ai_image_result values(101,1,3,'VIDEO_FRAME',10,'ACTIVE','a'),(102,1,3,'VIDEO_FRAME',10,'ACTIVE','b'),(103,1,9,'VIDEO_FRAME',11,'ACTIVE','c'),(104,1,3,'VIDEO_FRAME',10,'DELETED','d')");
        jdbc.update("insert into video_frame_capture values(101,1,3,10,90,2.5),(102,1,3,10,91,3.2),(103,1,9,11,92,1),(104,1,3,10,93,1)");
    }

    @Test void pagesAcrossEpisodesAndKeepsHistoricalVideoIdentity() {
        var first = service.search(context, json.createObjectNode().put("pageSize", 1));
        assertThat(first.path("total").asInt()).isEqualTo(2);
        assertThat(first.path("hasMore").asBoolean()).isTrue();
        var second = service.search(context, json.createObjectNode().put("pageSize", 1).put("current", 2));
        assertThat(second.path("items").get(0).path("sourceId").asLong()).isEqualTo(101);
        assertThat(second.path("items").get(0).path("episodeNo").asInt()).isEqualTo(7);
        assertThat(second.path("items").get(0).path("sourceVideoResultId").asLong()).isEqualTo(90);
        assertThat(second.path("items").get(0).path("frameTimeSeconds").asDouble()).isEqualTo(2.5);
        assertThat(second.path("hasMore").asBoolean()).isFalse();
        var filtered = service.search(context, json.createObjectNode().put("episodeNo", 7).put("shotNo", 2).put("sourceVideoResultId", 91));
        assertThat(filtered.path("items").size()).isEqualTo(1);
        assertThat(filtered.path("items").get(0).path("sourceId").asLong()).isEqualTo(102);
    }

    @Test void rejectsCallerSuppliedProjectScope() {
        assertThatThrownBy(() -> service.search(context, json.createObjectNode().put("projectId", 9)))
            .hasMessageContaining("参数");
    }

    @Test void excludesFrameWhoseImageTargetDisagreesWithCaptureSource() {
        jdbc.update("update ai_image_result set target_id=999 where id=101");
        var result = service.search(context, json.createObjectNode());
        assertThat(result.path("total").asInt()).isEqualTo(1);
        assertThat(result.path("items").get(0).path("sourceId").asLong()).isEqualTo(102);
    }

    @Test void checksCurrentProjectPermissionBeforeReturningFrames() {
        doThrow(new com.antshorttv.common.BusinessException(com.antshorttv.common.ErrorCode.FORBIDDEN, "denied"))
            .when(permissions).require(1L, 3L, "AI_IMAGE_TASK:VIEW");
        assertThatThrownBy(() -> service.search(context, json.createObjectNode())).hasMessageContaining("denied");
    }

    @Test void excludesForeignTenantAndMissingStorageButKeepsRetiredSourceFrames() {
        jdbc.update("insert into storyboard values(12,2,3,9,1,null),(13,1,3,10,1,current_timestamp)");
        jdbc.update("insert into ai_image_result values(105,2,3,'VIDEO_FRAME',12,'ACTIVE','x'),(106,1,3,'VIDEO_FRAME',10,'ACTIVE',''),(107,1,3,'VIDEO_FRAME',13,'ACTIVE','x')");
        jdbc.update("insert into video_frame_capture values(105,2,3,12,94,1),(106,1,3,10,95,1),(107,1,3,13,96,1)");
        assertThat(service.search(context, json.createObjectNode()).path("total").asInt()).isEqualTo(3);
    }

    @Test void rejectsUnboundedOrMalformedPagination() {
        for (String value : new String[]{"{\"pageSize\":51}", "{\"current\":0}", "{\"current\":2147483648}",
            "{\"episodeNo\":1.5}", "{\"shotNo\":\"2\"}"}) {
            assertThatThrownBy(() -> service.search(context, json.readTree(value))).hasMessageContaining("参数");
        }
        verifyNoInteractions(permissions);
    }

    @Test void partialBackgroundIdentityCannotBypassCurrentPermissions() {
        var partial = new ToolExecutionContext(1L, 2L, 3L, 4L, 5L, 6L, null, 7L,
            100L, null, 1, Set.of("AI_IMAGE_TASK:VIEW"), null, new WorkflowToolRunState());
        service.search(partial, json.createObjectNode());
        verify(permissions).require(1L, 3L, "AI_IMAGE_TASK:VIEW");
    }
}
