package com.antshorttv.video;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.antshorttv.ai.AiSecretCodec;
import com.antshorttv.user.UserEntity;
import com.antshorttv.user.UserMapper;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.antshorttv.execution.AiExecutionPools;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.annotation.DirtiesContext;

@SpringBootTest(properties = {
    "ai.video.max-concurrent-per-tenant=1",
    "ai.video.task-timeout-minutes=20",
    "app.public-base-url=https://app.example",
    "ark.avatar.worker-enabled=false"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class AiVideoTaskControllerTest extends com.antshorttv.support.RegistrationTestSupport {

    @org.springframework.test.context.DynamicPropertySource
    static void isolatedDatabase(org.springframework.test.context.DynamicPropertyRegistry registry) {
        String url = "jdbc:h2:mem:video-task-" + java.util.UUID.randomUUID()
            + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=0";
        registry.add("spring.datasource.url", () -> url);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private AiVideoTaskService aiVideoTaskService;
    @Autowired private VideoContinuationRunRepository continuationRuns;
    @Autowired private VideoContinuationRunService continuationRunService;
    @Autowired private VideoContinuationReferences continuationReferences;
    @Autowired private VideoTailClipRepository tailClips;
    @Autowired private VideoTailPreparationRepository tailPreparations;
    @Autowired private com.qcloud.cos.COS cos;

    @Autowired
    private AiSecretCodec aiSecretCodec;

    @MockBean
    private AiExecutionPools executionPools;

    @MockBean
    private com.antshorttv.avatar.ArkAssetPool avatarAssets;
    @Autowired
    private SeedanceAvatarRecoveryService avatarRecovery;
    @SpyBean
    private AiVideoProviderAdapter providerAdapter;

    @BeforeEach
    void executeReservedVideoSlotsDeterministically() throws Exception {
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return invocation.callRealMethod();
        }).when(providerAdapter).submit(any(), any(), any(), any());
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return invocation.callRealMethod();
        }).when(providerAdapter).poll(any(), any(), any(), any());
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return invocation.callRealMethod();
        }).when(providerAdapter).downloadTo(any(), any());
        when(executionPools.tryAcquire(any())).thenAnswer(invocation -> {
            AiExecutionPools.Slot slot = mock(AiExecutionPools.Slot.class);
            when(slot.canContinue()).thenReturn(true);
            doAnswer(submission -> {
                submission.getArgument(0, Runnable.class).run();
                return null;
            }).when(slot).submit(any(Runnable.class));
            return slot;
        });
    }

    @Test
    void skipsOneMissingImageButKeepsAvailableReferencesAndPublishesAnExtractedCover() throws Exception {
        String token = registerUser("13800016029", "Partial Image Owner");
        Long tenantId = createTenant(token, "缺图跳过团队");
        Long ownerId = userIdByMobile("13800016029");
        Long projectId = createProject(token, tenantId, ownerId, "缺图跳过项目", "PARTIAL_VIDEO_IMAGES");
        Long modelId = enableSeedanceMini();
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        long availableId = seedStoryboardImageReference(tenantId, projectId, storyboardId, ownerId);
        jdbc.update("""
            insert into storyboard_asset_reference
              (tenant_id, project_id, storyboard_id, asset_type, asset_id, variant_id,
               reference_role, sort_order, resolution_status, source_type, source_name,
               created_by, created_at, updated_at)
            values (?, ?, ?, 'CHARACTER', 88, null, 'VISIBLE', 0, 'ASSET_PENDING', 'MANUAL', '缺图客人', ?, now(), now())
            """, tenantId, projectId, storyboardId, ownerId);
        String document = """
            {"version":2,"nodes":[
              {"type":"mention","mediaType":"IMAGE","sourceType":"ASSET_VISUAL_VARIANT","sourceId":999999,"variantId":999999,"displayName":"缺图客人"},
              {"type":"text","text":"看向"},
              {"type":"mention","mediaType":"IMAGE","sourceType":"ASSET_VISUAL_VARIANT","sourceId":%d,"variantId":%d,"displayName":"林晚"}]}
            """.formatted(availableId, availableId);
        jdbc.update("update storyboard set prompt_document_json=? where id=?", document, storyboardId);
        String data = """
            {"storyboardId":%d,"modelId":%d,"prompt":"缺图客人看向林晚","durationSeconds":5,
             "aspectRatio":"9:16","resolution":"720p","skipUnavailableImages":true}
            """.formatted(storyboardId, modelId);
        grantTeamPoints(tenantId, 10);
        String estimate = "{\"operations\":[{\"url\":\"/api/projects/" + projectId
            + "/ai-video-tasks\",\"data\":" + data + "}]}";
        mockMvc.perform(post("/api/tenants/%d/points/estimate".formatted(tenantId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON).content(estimate))
            .andExpect(status().isOk());
        MvcResult created = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON).content(data))
            .andExpect(status().isOk()).andReturn();
        Long taskId = readLong(created, "$.data.id");
        String snapshot = jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?", String.class, taskId);
        assertThat(snapshot).contains("\"textOnly\":false", "缺图客人看向图片1", "IMAGE_UNAVAILABLE");
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task_reference where task_id=?", Integer.class, taskId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, storyboardId)).isEqualTo(document);
        pollVideoTask(token, tenantId, projectId, taskId).andExpect(status().isOk());
        pollVideoTask(token, tenantId, projectId, taskId).andExpect(jsonPath("$.data.status", is("SUCCEEDED")));
        Long imageId = jdbc.queryForObject("select id from ai_image_result where target_type='VIDEO_COVER' and target_id=?", Long.class, taskId);
        String cover = jdbc.queryForObject("select cover_url from ai_video_result where task_id=?", String.class, taskId);
        assertThat(cover).isEqualTo("/api/projects/" + projectId + "/ai-image-results/" + imageId + "/display");
        assertThat(jdbc.queryForObject("select status from ai_image_result where id=?", String.class, imageId)).isEqualTo("ACTIVE");
        String original = jdbc.queryForObject("select storage_path from ai_image_result where id=?", String.class, imageId);
        assertThat(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(storedObjectBytes(original)))).isNotNull();
        String coverEndpoint = "/api/projects/%d/ai-video-results/%d/cover".formatted(projectId,
            jdbc.queryForObject("select id from ai_video_result where task_id=?", Long.class, taskId));
        mockMvc.perform(get(coverEndpoint).with(com.antshorttv.support.SessionTestSupport.authenticated(token)))
            .andExpect(status().isFound());
        completePendingImageJobs(mockMvc);
        mockMvc.perform(get(coverEndpoint).with(com.antshorttv.support.SessionTestSupport.authenticated(token)))
            .andExpect(status().isFound());
        pollVideoTask(token, tenantId, projectId, taskId).andExpect(jsonPath("$.data.status", is("SUCCEEDED")));
        assertThat(jdbc.queryForObject("select count(*) from ai_image_result where target_type='VIDEO_COVER' and target_id=?", Integer.class, taskId)).isEqualTo(1);
        Long resultId = jdbc.queryForObject("select id from ai_video_result where task_id=?", Long.class, taskId);
        MvcResult material = mockMvc.perform(post("/api/projects/%d/ai-video-results/%d/save-material".formatted(projectId, resultId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk()).andReturn();
        Long materialId = readLong(material, "$.data.materialId");
        String imageEndpoint = "/api/projects/%d/ai-image-results/%d".formatted(projectId, imageId);
        mockMvc.perform(delete(imageEndpoint).with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenantId))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode", is("AI_IMAGE_RESULT_IN_USE")));
        mockMvc.perform(delete(imageEndpoint + "?force=true").with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select cover_url from ai_video_result where id=?", String.class, resultId)).isNull();
        assertThat(jdbc.queryForObject("select cover_url from material where id=?", String.class, materialId)).isNull();
    }

    @Test
    void regenerationRechecksAvailableImagesAfterAllMissingImagesWereSkipped() throws Exception {
        String token = registerUser("13800016030", "Recovered Image Owner");
        Long tenantId = createTenant(token, "参考图恢复团队");
        Long ownerId = userIdByMobile("13800016030");
        Long projectId = createProject(token, tenantId, ownerId, "参考图恢复项目", "RECOVER_VIDEO_IMAGES");
        Long modelId = enableSeedanceMini();
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        long variantId = seedStoryboardImageReference(tenantId, projectId, storyboardId, ownerId);
        Long imageId = jdbc.queryForObject("select current_image_result_id from asset_visual_variant where id=?", Long.class, variantId);
        jdbc.update("update asset_visual_variant set current_image_result_id=null, current_image_url=null where id=?", variantId);
        grantTeamPoints(tenantId, 10);
        String operation = "/api/projects/%d/ai-video-tasks".formatted(projectId);
        MvcResult created = mockMvc.perform(post(operation)
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON).content("""
                {"storyboardId":%d,"modelId":%d,"prompt":"林晚完成广告","durationSeconds":5,
                 "aspectRatio":"9:16","resolution":"720p","skipUnavailableImages":true}
                """.formatted(storyboardId, modelId)))
            .andExpect(status().isOk()).andReturn();
        Long taskId = readLong(created, "$.data.id");
        assertThat(jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?", String.class, taskId))
            .contains("\"textOnly\":true", "\"references\":[]");
        jdbc.update("update ai_video_task set status='CANCELED' where id=?", taskId);
        jdbc.update("update asset_visual_variant set current_image_result_id=?, current_image_url='https://cdn.example/recovered.png' where id=?", imageId, variantId);
        MvcResult regenerated = mockMvc.perform(post(operation + "/" + taskId + "/regenerate")
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk()).andReturn();
        Long nextId = readLong(regenerated, "$.data.id");
        assertThat(jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?", String.class, nextId))
            .contains("\"textOnly\":false", "\"skipUnavailableImages\":true");
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task_reference where task_id=?", Integer.class, nextId)).isEqualTo(1);
    }

    @Test
    void pendingFormalImagesExplainHowToUnblockVideoWithoutSubmittingOrReservingPoints() throws Exception {
        String token = registerUser("13800016023", "Pending Image Owner");
        Long tenantId = createTenant(token, "待生成参考图片团队");
        Long ownerId = userIdByMobile("13800016023");
        Long projectId = createProject(token, tenantId, ownerId, "待生成参考图片项目", "SEEDANCE_PENDING_IMAGE");
        Long modelId = enableSeedanceMini();
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        long variantId = seedStoryboardImageReference(tenantId, projectId, storyboardId, ownerId);
        Long imageId = jdbc.queryForObject(
            "select current_image_result_id from asset_visual_variant where id = ?", Long.class, variantId);
        jdbc.update("update asset_visual_variant set current_image_result_id = null, current_image_url = null where id = ?", variantId);
        jdbc.update("""
            insert into storyboard_asset_reference
              (tenant_id, project_id, storyboard_id, asset_type, asset_id, variant_id,
               reference_role, sort_order, resolution_status, source_type, source_name,
               created_by, created_at, updated_at)
            values (?, ?, ?, 'CHARACTER', 1, ?, 'VISIBLE', 0, 'ASSET_PENDING', 'MANUAL', '林晚', ?, now(), now())
            """, tenantId, projectId, storyboardId, variantId, ownerId);
        String document = jdbc.queryForObject("select prompt_document_json from storyboard where id = ?", String.class, storyboardId)
            .replace("\"displayName\":\"林晚\"", "\"displayName\":\"林晚\",\"bindingSource\":\"FORMAL\"");
        jdbc.update("update storyboard set prompt_document_json = ? where id = ?", document, storyboardId);
        String data = """
            {"storyboardId":%d,"modelId":%d,"prompt":"林晚完成广告","durationSeconds":11,
             "aspectRatio":"9:16","resolution":"720p"}
            """.formatted(storyboardId, modelId);
        String operationUrl = "/api/projects/%d/ai-video-tasks".formatted(projectId);
        String reason = "参考图片尚不可用，请先生成或重新绑定图片，或确认跳过缺图继续生成。";
        String estimate = "{\"operations\":[{\"url\":\"" + operationUrl + "\",\"data\":" + data + "}]}";
        for (Long pendingVariantId : java.util.Arrays.asList(variantId, null)) {
            jdbc.update("update storyboard_asset_reference set variant_id=? where storyboard_id=?", pendingVariantId, storyboardId);
            jdbc.update("update storyboard set prompt_document_json=? where id=?", pendingVariantId == null
                ? "{\"version\":2,\"nodes\":[{\"type\":\"text\",\"text\":\"林晚完成广告\"}]}" : document, storyboardId);
            for (String url : java.util.List.of("/api/tenants/%d/points/estimate".formatted(tenantId), operationUrl)) {
                mockMvc.perform(post(url)
                        .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                        .header("X-Tenant-Id", tenantId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(url.equals(operationUrl) ? data : estimate))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode", is("AI_VIDEO_STORYBOARD_FIRST_FRAME_REQUIRED")))
                    .andExpect(jsonPath("$.errorMessage", is(reason)));
            }
        }
        jdbc.update("update storyboard_asset_reference set variant_id=? where storyboard_id=?", variantId, storyboardId);
        jdbc.update("update storyboard set prompt_document_json=? where id=?", document, storyboardId);
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task where tenant_id = ?", Integer.class, tenantId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id = ?", Integer.class, tenantId)).isZero();
        grantTeamPoints(tenantId, 5);
        String fallbackData = data.trim().replaceFirst("\\}\\s*$", ",\"textOnly\":true}");
        mockMvc.perform(post("/api/tenants/%d/points/estimate".formatted(tenantId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"operations\":[{\"url\":\"" + operationUrl + "\",\"data\":" + fallbackData + "}]}"))
            .andExpect(status().isOk());
        MvcResult fallback = mockMvc.perform(post(operationUrl)
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON).content(fallbackData))
            .andExpect(status().isOk()).andReturn();
        Long fallbackId = readLong(fallback, "$.data.id");
        assertThat(jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?", String.class, fallbackId))
            .contains("\"textOnly\":true", "\"references\":[]").doesNotContain("图片1");
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, storyboardId)).isEqualTo(document);
        assertThat(jdbc.queryForObject("select resolution_status from storyboard_asset_reference where storyboard_id=?", String.class, storyboardId))
            .isEqualTo("ASSET_PENDING");
        mockMvc.perform(post(operationUrl + "/" + fallbackId + "/regenerate")
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk());
        jdbc.update("update ai_video_task set status='CANCELED' where id=?", fallbackId);
        int taskCount = jdbc.queryForObject("select count(*) from ai_video_task where tenant_id=?", Integer.class, tenantId);
        int reservationCount = jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId);
        jdbc.update("update asset_visual_variant set current_image_result_id = ?, current_image_url = 'https://cdn.example/seedance-frame.png' where id = ?", imageId, variantId);
        jdbc.update("update storyboard_asset_reference set resolution_status = 'RESOLVED' where storyboard_id = ?", storyboardId);
        mockMvc.perform(post("/api/tenants/%d/points/estimate".formatted(tenantId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(estimate))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.lines[0].label", is("生成分镜视频")));
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task where tenant_id = ?", Integer.class, tenantId)).isEqualTo(taskCount);
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id = ?", Integer.class, tenantId)).isEqualTo(reservationCount);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"SCENE,3", "PROP,2"})
    void estimatesAndCreatesWithDeletedFormalLook(String type, int version) throws Exception {
        String token = registerUser("13800016092", "Deleted look owner");
        Long tenant = createTenant(token, "Deleted look team");
        Long owner = userIdByMobile("13800016092");
        Long project = createProject(token, tenant, owner, "Deleted look project", "DELETED_LOOK");
        Long model = enableSeedanceMini();
        Long board = createStoryboard(tenant, project, owner);
        long old = seedStoryboardImageReference(tenant, project, board, owner);
        long current = seedStoryboardImageReference(tenant, project, board, owner);
        jdbc.update("SCENE".equals(type) ? """
            insert into scene_asset (id,tenant_id,project_id,name,scene_type,status,created_by,created_at,updated_at)
            values (96992,?,?,'Room','INTERIOR','CONFIRMED',?,now(),now())
            """ : """
            insert into prop_asset (id,tenant_id,project_id,name,prop_type,status,created_by,created_at,updated_at)
            values (96992,?,?,'Photo','KEY_PROP','CONFIRMED',?,now(),now())
            """, tenant, project, owner);
        jdbc.update("update asset_visual_variant set asset_type=?, asset_id=96992,deleted_at=now() where id=?", type, old);
        jdbc.update("update asset_visual_variant set asset_type=?, asset_id=96992,generation_status='COMPLETED',is_primary=true where id=?", type, current);
        jdbc.update("""
            insert into storyboard_asset_reference (tenant_id,project_id,storyboard_id,asset_type,asset_id,variant_id,
                reference_role,sort_order,resolution_status,source_type,source_name,locked_by_user,created_by,created_at,updated_at)
            values (?,?,?,?,96992,?,'VISIBLE',0,'ASSET_PENDING','AI','Subject',false,?,now(),now())
            """, tenant, project, board, type, old, owner);
        String document = """
            {"version":%d,"nodes":[{"type":"text","text":"Show "},
              {"type":"mention","mediaType":"IMAGE","sourceType":"ASSET_VISUAL_VARIANT","sourceId":%d,
               "variantId":%d,%s"displayName":"Subject","bindingSource":"FORMAL"}]}
            """.formatted(version, old, old, version == 3 ? "\"assetType\":\"SCENE\",\"assetId\":96992," : "");
        jdbc.update("update storyboard set prompt_document_json=? where id=?", document, board);
        grantTeamPoints(tenant, 10);
        String operation = "/api/projects/%d/ai-video-tasks".formatted(project);
        String data = """
            {"storyboardId":%d,"modelId":%d,"prompt":"Show subject","durationSeconds":5,
             "aspectRatio":"9:16","resolution":"720p"}
            """.formatted(board, model);
        mockMvc.perform(post("/api/tenants/%d/points/estimate".formatted(tenant))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant)
                .contentType(MediaType.APPLICATION_JSON).content("{\"operations\":[{\"url\":\"" + operation + "\",\"data\":" + data + "}]}"))
            .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenant)).isZero();
        var created = mockMvc.perform(post(operation)
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant)
                .contentType(MediaType.APPLICATION_JSON).content(data))
            .andExpect(status().isOk()).andReturn();
        assertThat(jdbc.queryForList("select source_id from ai_video_task_reference where task_id=?", Long.class,
            readLong(created, "$.data.id"))).containsExactly(current);
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, board)).isEqualTo(document);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void reconcilesChangedFormalBindingWithoutChangingExplicitVariant(boolean removeBinding, boolean freeform) throws Exception {
        String token = registerUser("13800016091", "Formal Binding Owner");
        Long tenant = createTenant(token, "Formal binding team");
        Long owner = userIdByMobile("13800016091");
        Long project = createProject(token, tenant, owner, "Formal binding project", "FORMAL_BINDING");
        Long model = enableSeedanceMini();
        Long board = createStoryboard(tenant, project, owner);
        long original = seedStoryboardImageReference(tenant, project, board, owner);
        long replacement = seedStoryboardImageReference(tenant, project, board, owner);
        jdbc.update("""
            insert into character_asset (id,tenant_id,project_id,name,role_type,status,created_by,created_at,updated_at)
            values (96991,?,?,'Actor','SUPPORTING','CONFIRMED',?,now(),now())
            """, tenant, project, owner);
        jdbc.update("update asset_visual_variant set asset_id=96991,generation_status='COMPLETED' where id in (?,?)", original, replacement);
        String document = """
            {"version":3,"nodes":[
              {"type":"mention","mediaType":"IMAGE","sourceType":"ASSET_VISUAL_VARIANT",
               "sourceId":%d,"variantId":%d,"assetType":"CHARACTER","assetId":96991,"displayName":"Formal actor","bindingSource":"FORMAL"},
              {"type":"text","text":" and "},
              {"type":"mention","mediaType":"IMAGE","sourceType":"ASSET_VISUAL_VARIANT",
               "sourceId":%d,"variantId":%d,"assetType":"CHARACTER","assetId":96991,"displayName":"Explicit actor"}]}
            """.formatted(original, original, original, original);
        if (freeform) {
            var doc = (com.fasterxml.jackson.databind.node.ObjectNode) new com.fasterxml.jackson.databind.ObjectMapper().readTree(document);
            var actor = doc.at("/nodes/0");
            var explicit = doc.at("/nodes/2");
            var nodes = doc.put("freeform", true).putArray("nodes");
            nodes.addObject().put("type", "text").put("text", "素材绑定：\n人物：");
            nodes.add(actor);
            nodes.addObject().put("type", "text").put("text", "\n\n镜头 1（");
            nodes.addObject().put("type", "duration").put("shotId", "a").put("seconds", 5);
            nodes.addObject().put("type", "text").put("text", "）\n[机位] 低机位\n[站位] ");
            nodes.add(actor);
            nodes.addObject().put("type", "text").put("text", "\n[动作] ");
            nodes.add(actor);
            nodes.addObject().put("type", "text").put("text", "回头\n[声音] 雨声\n参考：");
            nodes.add(explicit);
            document = doc.toString();
        }
        jdbc.update("update storyboard set prompt_document_json=? where id=?", document, board);
        String referenceUrl = "/api/projects/%d/storyboards/%d/asset-references".formatted(project, board);
        for (String references : java.util.List.of(
            """
            {"references":[{"assetType":"CHARACTER","assetId":96991,"variantId":%d,"referenceRole":"VISIBLE","sortOrder":0}]}
            """.formatted(original),
            removeBinding ? "{\"references\":[]}" : """
            {"references":[{"assetType":"CHARACTER","assetId":96991,"variantId":%d,"referenceRole":"VISIBLE","sortOrder":0}]}
            """.formatted(replacement))) {
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(referenceUrl)
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant)
                    .contentType(MediaType.APPLICATION_JSON).content(references))
                .andExpect(status().isOk());
        }
        grantTeamPoints(tenant, 10);
        String operation = "/api/projects/%d/ai-video-tasks".formatted(project);
        String data = """
            {"storyboardId":%d,"modelId":%d,"prompt":"Formal actor and Explicit actor","durationSeconds":5,
             "aspectRatio":"9:16","resolution":"720p"}
            """.formatted(board, model);
        mockMvc.perform(post("/api/tenants/%d/points/estimate".formatted(tenant))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant)
                .contentType(MediaType.APPLICATION_JSON).content("{\"operations\":[{\"url\":\"" + operation + "\",\"data\":" + data + "}]}"))
            .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenant)).isZero();
        var created = mockMvc.perform(post(operation)
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant)
                .contentType(MediaType.APPLICATION_JSON).content(data))
            .andExpect(status().isOk()).andReturn();
        Long task = readLong(created, "$.data.id");
        var snapshot = new com.fasterxml.jackson.databind.ObjectMapper().readTree(jdbc.queryForObject(
            "select request_snapshot_json from ai_video_task where id=?", String.class, task));
        if (freeform) {
            String actor = removeBinding ? "Formal actor" : "图片1";
            assertThat(snapshot.path("compiledPrompt").asText())
                .containsOnlyOnce("素材绑定：").doesNotContain("素材参考：", "[运镜]")
                .containsSubsequence("人物：" + actor, "镜头 1（5s）", "[机位] 低机位", "[站位] " + actor,
                    "[动作] " + actor + "回头", "[声音] 雨声", removeBinding ? "参考：图片1" : "参考：图片2");
        } else assertThat(snapshot.path("compiledPrompt").asText()).contains(removeBinding ? "Formal actor and 图片1" : "图片1 and 图片2");
        var sources = jdbc.queryForList("select source_id from ai_video_task_reference where task_id=? order by sort_order", Long.class, task);
        assertThat(sources).containsExactlyElementsOf(removeBinding ? java.util.List.of(original) : java.util.List.of(replacement, original));
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, board)).isEqualTo(document);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"false,false", "true,false", "true,true"})
    void freezesContinuationInputsWithoutCreatingTaskOrReservingPoints(boolean inlineTools, boolean registeredTail) throws Exception {
        String token = registerUser("13800016033", "Continuation Owner");
        Long tenantId = createTenant(token, "Continuation team");
        Long ownerId = userIdByMobile("13800016033");
        Long projectId = createProject(token, tenantId, ownerId, "Continuation project", "CONTINUATION_FREEZE");
        Long modelId = enableSeedanceMini();
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        if (inlineTools) jdbc.update("update storyboard set prompt_document_json=? where id=?", """
            {"version":3,"nodes":[{"type":"text","text":"Frozen action"},
              {"type":"duration","shotId":"queue-shot","seconds":2.5},
              {"type":"dialogue","shotId":"queue-shot","kind":"NARRATION","text":"Frozen queue narration"}]}
            """, storyboardId);
        var previous = org.springframework.security.core.context.SecurityContextHolder.getContext();
        var security = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        security.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
            new com.antshorttv.authsession.AuthenticatedUser(ownerId, "", "test-freeze",
                java.time.LocalDateTime.now().plusMinutes(1)), null, java.util.List.of()));
        org.springframework.security.core.context.SecurityContextHolder.setContext(security);
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(
                (Object) org.springframework.test.util.AopTestUtils.getUltimateTargetObject(continuationRunService), "enabled", true);
            var request = new CreateAiVideoTaskRequest(storyboardId, modelId, "Frozen action", null, null,
                null, null, null, 5, "9:16", "720p", false, false, null, null, null, !inlineTools, false);
            var frozen = aiVideoTaskService.freezeContinuation(tenantId, projectId, request);
            String frozenPrompt = frozen.path("snapshot").path("compiledPrompt").asText();
            if (inlineTools) {
                assertThat(frozenPrompt).contains("Frozen action", "2.5", "Frozen queue narration");
                assertThat(frozen.path("snapshot").path("promptDocument").path("version").asInt()).isEqualTo(3);
            } else assertThat(frozenPrompt).isEqualTo("Frozen action");
            assertThat(frozen.path("snapshot").path("modelId").asLong()).isEqualTo(modelId);
            assertThat(frozen.path("request").path("storyboardId").asLong()).isEqualTo(storyboardId);
            assertThat(frozen.path("tenantId").asLong()).isEqualTo(tenantId);
            assertThat(frozen.path("createdBy").asLong()).isEqualTo(ownerId);
            var estimate = aiVideoTaskService.pointEstimateFrozenContinuation(tenantId, projectId, frozen,
                new VideoContinuationSettingsService.Settings(false, null, false));
            assertThat(estimate.modelId()).isEqualTo(modelId);
            assertThat(estimate.dimensions().get("referenceVideo")).isEqualTo("false");
            assertThat(estimate.usage()).isNotEmpty();
            var pendingEstimate = aiVideoTaskService.pointEstimatePendingContinuation(tenantId, projectId, frozen);
            assertThat(pendingEstimate.dimensions().get("referenceVideo")).isEqualTo("true");
            assertThat(pendingEstimate.usage().get(com.antshorttv.accounting.AiUsageMetric.OUTPUT_TOKEN))
                .isGreaterThan(estimate.usage().get(com.antshorttv.accounting.AiUsageMetric.OUTPUT_TOKEN));
            assertThat(frozen.path("snapshot").path("references").size()).isZero();
            var wrongEstimateScope = frozen.deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode) wrongEstimateScope).put("projectId", projectId + 1);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> aiVideoTaskService.pointEstimateFrozenContinuation(
                tenantId, projectId, wrongEstimateScope, new VideoContinuationSettingsService.Settings(false, null, false)))
                .isInstanceOf(com.antshorttv.common.BusinessException.class);
            assertThat(jdbc.queryForObject("select count(*) from ai_video_task where tenant_id=?", Integer.class, tenantId)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isZero();
            grantTeamPoints(tenantId, 10);
            jdbc.update("update storyboard set prompt_document_json=?,first_frame_image_id=987654 where id=?",
                "{\"version\":2,\"nodes\":[{\"type\":\"text\",\"text\":\"Changed action\"}]}", storyboardId);
            var created = aiVideoTaskService.createFrozenContinuation(tenantId, projectId, frozen,
                new VideoContinuationSettingsService.Settings(false, null, false));
            var duplicate = aiVideoTaskService.createFrozenContinuation(tenantId, projectId, frozen,
                new VideoContinuationSettingsService.Settings(false, null, false));
            assertThat(duplicate.id()).isEqualTo(created.id());
            assertThat(jdbc.queryForObject("select compiled_prompt from ai_video_task where id=?", String.class, created.id()))
                .isEqualTo(frozenPrompt);
            if (inlineTools) assertThat(jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?",
                String.class, created.id())).contains("queue-shot", "Frozen queue narration", "2.5").doesNotContain("Changed action");
            assertThat(jdbc.queryForObject("select first_frame_image_id from ai_video_task where id=?", Long.class, created.id()))
                .isNull();
            assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId))
                .isEqualTo(1);
            var wrongScope = frozen.deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode) wrongScope).put("projectId", projectId + 1);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> aiVideoTaskService.createFrozenContinuation(
                tenantId, projectId, wrongScope, new VideoContinuationSettingsService.Settings(false, null, false)))
                .isInstanceOf(com.antshorttv.common.BusinessException.class);
            var nextRequest = new CreateAiVideoTaskRequest(storyboardId, modelId, "Queue action", null, null,
                null, null, null, 5, "9:16", "720p", false, false, null, null, null, true, false);
            var nextFrozen = aiVideoTaskService.freezeContinuation(tenantId, projectId, nextRequest);
            Long secondShot = createStoryboardWithShot(tenantId, projectId, ownerId, 2);
            if (inlineTools) {
                when(cos.generatePresignedUrl(any(com.qcloud.cos.model.GeneratePresignedUrlRequest.class), any(Boolean.class)))
                    .thenAnswer(call -> new java.net.URL("https://cos.example/" +
                        call.getArgument(0, com.qcloud.cos.model.GeneratePresignedUrlRequest.class).getKey() + "?signature=offline"));
                addContinuationReferenceDocument(tenantId, projectId, ownerId, secondShot);
            }
            var secondFrozen = aiVideoTaskService.freezeContinuation(tenantId, projectId,
                new CreateAiVideoTaskRequest(secondShot, modelId, "Second frozen action", null, null,
                    null, null, null, 5, "9:16", "720p", inlineTools, false, null, null, null, !inlineTools, false));
            if (inlineTools) {
                assertThat(secondFrozen.path("snapshot").path("references").size()).isEqualTo(2);
                assertThat(secondFrozen.path("snapshot").path("compiledPrompt").asText())
                    .contains("图片1", "音频1", "2.5", "Keep this continuation line.");
                jdbc.update("update storyboard set prompt_document_json=?,video_prompt='Changed queue action' where id=?",
                    "{\"version\":3,\"nodes\":[{\"type\":\"text\",\"text\":\"Changed queue action\"}]}", secondShot);
            }
            var now = java.time.LocalDateTime.now();
            long runId = continuationRuns.create(tenantId, projectId, 1, ownerId, java.math.BigDecimal.ZERO,
                java.util.List.of(new VideoContinuationRunRepository.Shot(storyboardId, null, null, true,
                    false, null, nextFrozen.toString(), null),
                    new VideoContinuationRunRepository.Shot(secondShot, storyboardId, null, false,
                        false, null, secondFrozen.toString(), null)), now);
            continuationRuns.claim(tenantId, projectId, runId, "owner", now);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> continuationRunService.submit(
                tenantId, projectId, runId, storyboardId, "stale"))
                .isInstanceOf(com.antshorttv.common.BusinessException.class);
            continuationRuns.pause(tenantId, projectId, runId, now);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> continuationRunService.submit(
                tenantId, projectId, runId, storyboardId, "owner"))
                .isInstanceOf(com.antshorttv.common.BusinessException.class);
            continuationRuns.resume(tenantId, projectId, runId, now);
            continuationRuns.claim(tenantId, projectId, runId, "owner", java.time.LocalDateTime.now());
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> continuationRunService.submit(
                tenantId, projectId, runId, storyboardId, "owner"))
                .isInstanceOf(com.antshorttv.common.BusinessException.class);
            assertThat(jdbc.queryForObject("select count(*) from ai_video_task where tenant_id=?", Integer.class, tenantId)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isEqualTo(1);
            jdbc.update("update video_continuation_run set budget_limit=100 where id=?", runId);
            Long queuedTask = continuationRunService.submit(tenantId, projectId, runId, storyboardId, "owner");
            assertThat(continuationRunService.submit(tenantId, projectId, runId, storyboardId, "owner")).isEqualTo(queuedTask);
            assertThat(jdbc.queryForObject("select task_id from video_continuation_step where run_id=? and storyboard_id=?",
                Long.class, runId, storyboardId)).isEqualTo(queuedTask);
            assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isEqualTo(2);
            // Model completion and clip bytes are fixtures; task creation, binding and reservations stay real.
            String sourceKey = "materials/" + tenantId + "/" + projectId + "/videos/continuation-source.mp4";
            jdbc.update("update ai_video_task set status='SUCCEEDED' where id=?", queuedTask);
            jdbc.update("update storyboard set current_video_result_id=null where id=?", storyboardId);
            jdbc.update("""
                insert into ai_video_result (tenant_id,project_id,task_id,storyboard_id,video_url,
                    storage_path,duration_seconds,is_selected,status,created_at,updated_at)
                values (?,?,?,?,?,?,5,false,'ACTIVE',now(),now())
                """, tenantId, projectId, queuedTask, storyboardId, "/" + sourceKey, sourceKey);
            long sourceResult = jdbc.queryForObject("select max(id) from ai_video_result where task_id=?", Long.class, queuedTask);
            assertThat(continuationRuns.reconcile(tenantId, projectId, runId, storyboardId, sourceResult,
                java.time.LocalDateTime.now())).isTrue();
            continuationRuns.bindPredecessor(tenantId, projectId, runId, secondShot);
            continuationRuns.claim(tenantId, projectId, runId, "second", java.time.LocalDateTime.now());
            assertThat(continuationRunService.submit(tenantId, projectId, runId, secondShot, "second")).isNull();
            assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isEqualTo(2);
            var utc = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
            long clip = tailClips.prepare(VideoTailClipSpec.of(tenantId, projectId, sourceResult, "fixture-etag",
                new java.math.BigDecimal("5"), false), sourceKey, ownerId, utc);
            var keys = new com.antshorttv.storage.ObjectStorageKeyFactory();
            String staging = keys.verifiedUploadOriginal(tenantId, projectId, "clip-" + clip + "-v1", utc.toLocalDate(), "mp4");
            String target = keys.projectOriginal(tenantId, projectId, "video-clips", clip, "v1", utc.toLocalDate(), "mp4");
            assertThat(tailClips.claim(clip, "fixture", utc, java.time.Duration.ofMinutes(10))).isTrue();
            assertThat(tailClips.uploaded(clip, "fixture", new com.antshorttv.storage.StoredObject(staging, 1000,
                "video/mp4", "tail-etag", "STANDARD"), "a".repeat(64),
                new VideoTailClipProcessor.MediaInfo(new java.math.BigDecimal("2"), 720, 1280, "24/1", false), utc)).isTrue();
            Long material = tailClips.complete(clip, "fixture", new com.antshorttv.storage.StoredObject(target, 1000,
                "video/mp4", "tail-etag", "STANDARD"), utc);
            assertThat(material).isNotNull();
            var preparation = tailPreparations.find(tenantId, projectId, secondShot, sourceResult, false);
            assertThat(tailPreparations.claim(preparation.id(), "fixture", utc)).isTrue();
            assertThat(tailPreparations.bind(preparation.id(), "fixture", clip, utc)).isTrue();
            org.springframework.test.util.ReflectionTestUtils.setField(continuationReferences, "enabled", true);
            if (registeredTail) {
                when(avatarAssets.activeTail(tenantId, projectId, clip)).thenReturn("offline-tail-asset");
                org.springframework.test.util.ReflectionTestUtils.setField(continuationReferences, "tailAssets",
                    new ContinuationTailAssets(jdbc, avatarAssets, tailClips));
            }
            when(cos.generatePresignedUrl(any(com.qcloud.cos.model.GeneratePresignedUrlRequest.class), any(Boolean.class)))
                .thenAnswer(call -> new java.net.URL("https://cos.example/" +
                    call.getArgument(0, com.qcloud.cos.model.GeneratePresignedUrlRequest.class).getKey() + "?signature=offline"));
            jdbc.update("update material set deleted_at=? where id=?", utc, material);
            continuationRuns.claim(tenantId, projectId, runId, "missing-material", java.time.LocalDateTime.now());
            assertThat(continuationRunService.submit(tenantId, projectId, runId, secondShot, "missing-material")).isNull();
            assertThat(continuationRunService.status(tenantId, projectId, runId).status()).isEqualTo("PAUSED");
            assertThat(continuationRunService.status(tenantId, projectId, runId).steps().get(1).preparationUnavailable()).isTrue();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> continuationRunService.control(
                tenantId, projectId, runId, VideoContinuationRunService.Action.RESUME))
                .isInstanceOf(com.antshorttv.common.BusinessException.class);
            assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isEqualTo(2);
            jdbc.update("update material set deleted_at=null where id=?", material);
            var readyEstimate = aiVideoTaskService.pointEstimateFrozenContinuation(tenantId, projectId, secondFrozen,
                new VideoContinuationSettingsService.Settings(true, sourceResult, false));
            assertThat(readyEstimate.dimensions().get("referenceVideo")).isEqualTo("true");
            assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isEqualTo(2);
            continuationRunService.control(tenantId, projectId, runId, VideoContinuationRunService.Action.RESUME);
            continuationRuns.claim(tenantId, projectId, runId, "second-ready", java.time.LocalDateTime.now());
            Long secondTask = continuationRunService.submit(tenantId, projectId, runId, secondShot, "second-ready");
            assertThat(secondTask).isNotNull();
            assertThat(continuationRunService.submit(tenantId, projectId, runId, secondShot, "second-ready")).isEqualTo(secondTask);
            var snapshot = new com.fasterxml.jackson.databind.ObjectMapper().readTree(jdbc.queryForObject(
                "select request_snapshot_json from ai_video_task where id=?", String.class, secondTask));
            assertThat(snapshot.path("textOnly").asBoolean()).isFalse();
            assertThat(snapshot.path("continuation").path("sourceResultId").asLong()).isEqualTo(sourceResult);
            assertThat(snapshot.path("continuation").path("objectKey").asText()).isEqualTo(target);
            assertThat(snapshot.path("references").size()).isEqualTo(inlineTools ? 3 : 1);
            assertThat(snapshot.path("references").get(inlineTools ? 2 : 0).path("reference").path("bindingRole").asText()).isEqualTo("CONTINUATION");
            assertThat(snapshot.path("compiledPrompt").asText()).contains("Second frozen action", "视频1");
            if (inlineTools) {
                assertThat(snapshot.path("promptDocument")).isEqualTo(secondFrozen.path("snapshot").path("promptDocument"));
                assertThat(snapshot.path("characterVoices")).isEqualTo(secondFrozen.path("snapshot").path("characterVoices"));
                assertThat(snapshot.path("compiledPrompt").asText())
                    .contains("图片1", "音频1", "2.5", "Keep this continuation line.").doesNotContain("Changed queue action");
                assertThat(jdbc.queryForList("select source_type from ai_video_task_reference where task_id=?", String.class, secondTask))
                    .containsExactlyInAnyOrder("VIDEO_FRAME", "SYSTEM_AUDIO_ASSET", "VIDEO_MATERIAL");
                var received = new java.util.concurrent.atomic.AtomicReference<String>();
                var submissions = new AtomicInteger();
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/api/v3/contents/generations/tasks", exchange -> {
                    received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    submissions.incrementAndGet();
                    writeJson(exchange, 200, "{\"id\":\"continuation-combined-local\"}");
                });
                server.start();
                try {
                    enableSeedanceMini("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v3");
                    var response = aiVideoTaskService.poll(tenantId, projectId, secondTask,
                        new org.springframework.mock.web.MockHttpServletRequest());
                    assertThat(response.status()).isEqualTo("GENERATING");
                    assertThat(submissions.get()).isEqualTo(1);
                    var content = new com.fasterxml.jackson.databind.ObjectMapper().readTree(received.get()).path("content");
                    assertThat(content.size()).isEqualTo(4);
                    assertThat(content.get(0).path("text").asText())
                        .contains("图片1", "音频1", "视频1", "2.5", "Keep this continuation line.")
                        .doesNotContain("Changed queue action");
                    assertThat(content.get(1).path("role").asText()).isEqualTo("reference_image");
                    assertThat(java.net.URI.create(content.get(1).path("image_url").path("url").asText()).getPath())
                        .isEqualTo("/materials/" + tenantId + "/" + projectId + "/continuation-frame.png");
                    assertThat(content.get(2).path("role").asText()).isEqualTo("reference_audio");
                    assertThat(java.net.URI.create(content.get(2).path("audio_url").path("url").asText()).getPath())
                        .isEqualTo("/materials/0/system_audio/202612/" + "b".repeat(64) + "/v1/original.wav");
                    assertThat(content.get(3).path("role").asText()).isEqualTo("reference_video");
                    if (registeredTail) {
                        assertThat(content.get(3).path("video_url").path("url").asText()).isEqualTo("asset://offline-tail-asset");
                        assertThat(snapshot.path("references").get(2).path("providerAssetId").asText()).isEqualTo("offline-tail-asset");
                    } else assertThat(java.net.URI.create(content.get(3).path("video_url").path("url").asText()).getPath())
                        .isEqualTo("/" + target);
                } finally {
                    server.stop(0);
                }
            }
            assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isEqualTo(3);
            var queueReservation = jdbc.queryForObject("""
                select sum(p.reserved_points) from ai_point_reservation p
                join ai_video_task t on t.execution_id=p.execution_id
                join video_continuation_step s on s.task_id=t.id where s.run_id=?
                """, java.math.BigDecimal.class, runId);
            assertThat(continuationRunService.status(tenantId, projectId, runId).reservedPoints())
                .isEqualByComparingTo(queueReservation);
            String secondKey = "materials/" + tenantId + "/" + projectId + "/videos/continuation-second.mp4";
            jdbc.update("update ai_video_task set status='SUCCEEDED' where id=?", secondTask);
            jdbc.update("""
                insert into ai_video_result (tenant_id,project_id,task_id,storyboard_id,video_url,
                    storage_path,duration_seconds,is_selected,status,created_at,updated_at)
                values (?,?,?,?,?,?,5,false,'ACTIVE',now(),now())
                """, tenantId, projectId, secondTask, secondShot, "/" + secondKey, secondKey);
            long secondResult = jdbc.queryForObject("select max(id) from ai_video_result where task_id=?", Long.class, secondTask);
            assertThat(continuationRuns.reconcile(tenantId, projectId, runId, secondShot, secondResult,
                java.time.LocalDateTime.now())).isTrue();
            assertThat(continuationRunService.status(tenantId, projectId, runId).status()).isEqualTo("SUCCEEDED");
            assertThat(continuationRuns.active(tenantId, projectId, 1)).isNull();
            assertThat(jdbc.queryForObject("select current_video_result_id from storyboard where id=?", Long.class, secondShot))
                .isEqualTo(secondResult);
            assertThat(continuationRuns.reconcile(tenantId, projectId, runId, secondShot, secondResult,
                java.time.LocalDateTime.now())).isFalse();
            assertThat(continuationRunService.status(tenantId, projectId, runId).reservedPoints())
                .isEqualByComparingTo(queueReservation);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.setContext(previous);
        }
    }

    private void addContinuationReferenceDocument(Long tenant, Long project, Long owner, Long board) {
        Long source = createStoryboardWithShot(tenant, project, owner, 3);
        jdbc.update("update storyboard set episode_no=2 where id=?", source);
        jdbc.update("""
            insert into character_asset(id,tenant_id,project_id,name,role_type,status,created_by,created_at,updated_at)
            values (96891,?,?,'Queue speaker','SUPPORTING','CONFIRMED',?,now(),now())
            """, tenant, project, owner);
        jdbc.update("""
            insert into system_audio_asset(id,name,source_path,content_sha256,storage_path,mime_type,
                file_size,duration_seconds,status,created_at,updated_at)
            values (96892,'Queue voice','test',?,?,'audio/wav',100,2,'ACTIVE',now(),now())
            """, "b".repeat(64), "materials/0/system_audio/202612/" + "b".repeat(64) + "/v1/original.wav");
        jdbc.update("""
            insert into ai_image_result(id,tenant_id,project_id,target_type,target_id,image_url,storage_path,
                mime_type,width,height,file_size,is_selected,status,created_at,updated_at)
            values (96893,?,?,'VIDEO_FRAME',?,'https://cdn.example/continuation-frame.png',?,
                'image/png',720,1280,1000,false,'ACTIVE',now(),now())
            """, tenant, project, source, "materials/" + tenant + "/" + project + "/continuation-frame.png");
        jdbc.update("""
            insert into video_frame_capture(image_result_id,tenant_id,project_id,source_video_result_id,
                storyboard_id,frame_time_seconds,session_token,created_by,created_at)
            values (96893,?,?,96894,?,2.5,'continuation-combined-frame',?,now())
            """, tenant, project, source, owner);
        jdbc.update("update storyboard set first_frame_url=null,prompt_document_json=? where id=?", """
            {"version":3,"nodes":[
              {"type":"text","text":"Second frozen action "},
              {"type":"mention","mediaType":"IMAGE","sourceType":"VIDEO_FRAME","sourceId":96893,"displayName":"Episode 2 frame"},
              {"type":"duration","shotId":"continuation-shot","seconds":2.5},
              {"type":"dialogue","shotId":"continuation-shot","kind":"DIALOGUE","text":"Keep this continuation line.",
               "speakerId":96891,"speakerName":"Queue speaker","voiceMode":"EXPLICIT",
               "voice":{"sourceProjectId":%d,"resourceType":"SYSTEM_AUDIO_ASSET","resourceId":96892,"name":"Queue voice"}}]}
            """.formatted(project), board);
    }

    @Test
    void rejectsToolDurationOverflowBeforeEstimationOrSubmission() throws Exception {
        String token = registerUser("13800016991", "Tool Duration Owner");
        Long tenantId = createTenant(token, "工具时长团队");
        Long ownerId = userIdByMobile("13800016991");
        Long projectId = createProject(token, tenantId, ownerId, "工具时长项目", "TOOL_DURATION");
        Long modelId = enableSeedanceMini();
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        jdbc.update("update storyboard set first_frame_url=null,prompt_document_json=? where id=?", """
            {"version":3,"nodes":[
              {"type":"duration","shotId":"a","seconds":2.5},
              {"type":"duration","shotId":"b","seconds":3}
            ]}
            """, storyboardId);
        grantTeamPoints(tenantId, 5);
        String data = """
            {"storyboardId":%d,"modelId":%d,"prompt":"镜头安排","durationSeconds":5,
             "aspectRatio":"9:16","resolution":"720p"}
            """.formatted(storyboardId, modelId);
        String operation = "/api/projects/" + projectId + "/ai-video-tasks";
        for (String url : java.util.List.of("/api/tenants/" + tenantId + "/points/estimate", operation)) {
            mockMvc.perform(post(url).with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON)
                .content(url.equals(operation) ? data : "{\"operations\":[{\"url\":\"" + operation + "\",\"data\":" + data + "}]}"))
                .andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task where tenant_id=?", Integer.class, tenantId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isZero();
    }

    @Test
    void rejectsUnavailableCapturedFrameBeforeEstimateOrReservation() throws Exception {
        String token = registerUser("13800016042", "Unavailable Frame Owner");
        Long tenant = createTenant(token, "Unavailable frame team");
        Long owner = userIdByMobile("13800016042");
        Long project = createProject(token, tenant, owner, "Unavailable frame project", "UNAVAILABLE_FRAME");
        Long model = enableSeedanceMini();
        Long board = createStoryboard(tenant, project, owner);
        jdbc.update("update storyboard set first_frame_url=null,prompt_document_json=? where id=?", """
            {"version":3,"nodes":[
              {"type":"mention","mediaType":"IMAGE","sourceType":"VIDEO_FRAME","sourceId":9999999,"displayName":"Unavailable captured frame"},
              {"type":"duration","shotId":"missing-frame-shot","seconds":2.5}
            ]}
            """, board);
        grantTeamPoints(tenant, 5);
        String data = """
            {"storyboardId":%d,"modelId":%d,"prompt":"Captured frame scene","durationSeconds":5,
             "aspectRatio":"9:16","resolution":"720p"}
            """.formatted(board, model);
        String operation = "/api/projects/" + project + "/ai-video-tasks";
        for (String url : java.util.List.of("/api/tenants/" + tenant + "/points/estimate", operation)) {
            mockMvc.perform(post(url).with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenant).contentType(MediaType.APPLICATION_JSON)
                .content(url.equals(operation) ? data : "{\"operations\":[{\"url\":\"" + operation + "\",\"data\":" + data + "}]}"))
                .andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task where tenant_id=?", Integer.class, tenant)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenant)).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"false,dialogue", "true,dialogue", "false,voice", "true,voice"})
    void rejectsExplicitVoiceWhenAudioIsDisabledBeforeEstimateOrSubmission(boolean legacy, String type) throws Exception {
        String token = registerUser("13800016992", "Inline Voice Owner");
        Long tenantId = createTenant(token, "音色冲突团队");
        Long ownerId = userIdByMobile("13800016992");
        Long projectId = createProject(token, tenantId, ownerId, "音色冲突项目", "INLINE_VOICE_OFF");
        Long modelId = legacy ? createVideoService(token, tenantId) : enableSeedanceMini();
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        var document = new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
            {"version":3,"nodes":[{"type":"dialogue","shotId":"a","kind":"DIALOGUE","text":"原话",
             "speakerId":1,"speakerName":"角色","voiceMode":"EXPLICIT",
             "voice":{"sourceProjectId":%d,"resourceType":"PROJECT_AUDIO_ASSET","resourceId":1}}]}
            """.formatted(projectId));
        if ("voice".equals(type)) {
            var nodes = (com.fasterxml.jackson.databind.node.ArrayNode) document.path("nodes");
            var dialogue = (com.fasterxml.jackson.databind.node.ObjectNode) nodes.get(0);
            var voice = dialogue.deepCopy().put("type", "voice");
            voice.remove(java.util.List.of("shotId", "kind", "text"));
            nodes.add(voice);
            dialogue.remove(java.util.List.of("voiceMode", "voice"));
        }
        jdbc.update("update storyboard set first_frame_url=null,prompt_document_json=? where id=?", document.toString(), storyboardId);
        grantTeamPoints(tenantId, 5);
        String data = """
            {"storyboardId":%d,"modelId":%d,"prompt":"镜头安排","durationSeconds":5,
             "aspectRatio":"9:16","resolution":"720p","generateAudio":false}
            """.formatted(storyboardId, modelId);
        String operation = "/api/projects/" + projectId + "/ai-video-tasks";
        for (String url : java.util.List.of("/api/tenants/" + tenantId + "/points/estimate", operation)) {
            mockMvc.perform(post(url).with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON)
                .content(url.equals(operation) ? data : "{\"operations\":[{\"url\":\"" + operation + "\",\"data\":" + data + "}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorMessage").value(org.hamcrest.Matchers.containsString("指定音色")));
        }
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task where tenant_id=?", Integer.class, tenantId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void estimatesAndCreatesTextOnlySeedanceVideoWithoutAnAssetOrFirstFrame(boolean inlineTools) throws Exception {
        String token = registerUser("13800016024", "Text Only Owner");
        Long tenantId = createTenant(token, "纯文生视频团队");
        Long ownerId = userIdByMobile("13800016024");
        Long projectId = createProject(token, tenantId, ownerId, "纯文生视频项目", "SEEDANCE_TEXT_ONLY");
        Long modelId = enableSeedanceMini();
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        jdbc.update("update storyboard set first_frame_url = null, prompt_document_json = null where id = ?", storyboardId);
        if (inlineTools) {
            jdbc.update("""
                insert into character_asset(id,tenant_id,project_id,name,role_type,status,created_by,created_at,updated_at)
                values (96991,?,?,'Narrator','SUPPORTING','CONFIRMED',?,now(),now())
                """, tenantId, projectId, ownerId);
            jdbc.update("update storyboard set prompt_document_json=? where id=?", """
                {"version":3,"nodes":[
                  {"type":"text","text":"王大山在卧室醒来"},
                  {"type":"duration","shotId":"estimate-shot","seconds":2.5},
                  {"type":"dialogue","shotId":"estimate-shot","kind":"NARRATION",
                   "text":"Exact narration survives submission.","speakerId":96991,"speakerName":"Narrator","voiceMode":"NONE"}
                ]}
                """, storyboardId);
        }
        grantTeamPoints(tenantId, 5);
        String data = """
            {"storyboardId":%d,"modelId":%d,"prompt":"王大山在卧室醒来","durationSeconds":11,
             "aspectRatio":"9:16","resolution":"720p"}
            """.formatted(storyboardId, modelId);
        mockMvc.perform(post("/api/tenants/%d/points/estimate".formatted(tenantId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"operations\":[{\"url\":\"/api/projects/" + projectId + "/ai-video-tasks\",\"data\":" + data + "}]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.lines[0].label", is("生成分镜视频")));
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task where tenant_id=?", Integer.class, tenantId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isZero();
        for (String invalid : java.util.List.of(data.replace("\"durationSeconds\":11", "\"durationSeconds\":3"),
                data.replace("\"resolution\":\"720p\"", "\"resolution\":\"1080p\""))) {
            mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                    .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest());
        }
        MvcResult created = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON).content(data))
            .andExpect(status().isOk()).andReturn();
        Long taskId = readLong(created, "$.data.id");
        assertThat(jdbc.queryForObject("select first_frame_url from ai_video_task where id=?", String.class, taskId)).isNull();
        String snapshot = jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?", String.class, taskId);
        assertThat(snapshot).contains("\"textOnly\":true", "\"references\":[]", "王大山在卧室醒来");
        if (inlineTools) {
            assertThat(snapshot).contains("estimate-shot", "Exact narration survives submission.", "2.5", "NONE");
            assertThat(jdbc.queryForObject("select compiled_prompt from ai_video_task where id=?", String.class, taskId))
                .contains("Exact narration survives submission.", "2.5").doesNotContain("音频1");
        }
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task_reference where task_id=?", Integer.class, taskId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isEqualTo(1);
        pollVideoTask(token, tenantId, projectId, taskId).andExpect(jsonPath("$.data.status", is("GENERATING")));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void rejectsImageLimitBeforeEstimateAndSubmissionWithoutReservingPoints(boolean formal) throws Exception {
        String token = registerUser("13800016996", "Reference Limit Owner");
        Long tenantId = createTenant(token, "Reference Limit Team");
        Long ownerId = userIdByMobile("13800016996");
        Long projectId = createProject(token, tenantId, ownerId, "Reference Limit", "REFERENCE_LIMIT");
        Long modelId = enableSeedanceMini();
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        long variantId = seedStoryboardImageReference(tenantId, projectId, storyboardId, ownerId);
        if (formal) {
            jdbc.update("""
                insert into storyboard_asset_reference
                  (tenant_id,project_id,storyboard_id,asset_type,asset_id,variant_id,
                   reference_role,sort_order,resolution_status,source_type,source_name,
                   created_by,created_at,updated_at)
                values (?,?,?,'CHARACTER',1,?,'VISIBLE',0,'RESOLVED','MANUAL','林晚',?,now(),now())
                """, tenantId, projectId, storyboardId, variantId, ownerId);
        }
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var config = mapper.readTree(jdbc.queryForObject("select config_json from ai_model where id=?", String.class, modelId));
        ((com.fasterxml.jackson.databind.node.ObjectNode) config.path("videoGeneration").path("image")).put("maxCount", 0);
        jdbc.update("update ai_model set config_json=? where id=?", mapper.writeValueAsString(config), modelId);
        grantTeamPoints(tenantId, 5);
        String data = """
            {"storyboardId":%d,"modelId":%d,"prompt":"Reference limit","durationSeconds":5,
             "aspectRatio":"9:16","resolution":"720p"}
            """.formatted(storyboardId, modelId);
        String operation = "/api/projects/" + projectId + "/ai-video-tasks";
        for (String url : java.util.List.of("/api/tenants/" + tenantId + "/points/estimate", operation)) {
            mockMvc.perform(post(url).with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                    .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON)
                    .content(url.equals(operation) ? data : "{\"operations\":[{\"url\":\"" + operation + "\",\"data\":" + data + "}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorMessage", org.hamcrest.Matchers.containsString("林晚")))
                .andExpect(jsonPath("$.errorMessage", org.hamcrest.Matchers.containsString("限制")));
        }
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task where tenant_id=?", Integer.class, tenantId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenantId)).isZero();
    }

    @Test
    void compilesAndFreezesSeedanceReferencesBeforeCreatingExecution() throws Exception {
        String token = registerUser("13800016021", "Seedance Owner");
        Long tenantId = createTenant(token, "Seedance 多模态团队");
        Long ownerId = userIdByMobile("13800016021");
        Long projectId = createProject(token, tenantId, ownerId, "Seedance 多模态项目", "SEEDANCE_MULTIMODAL");
        Long modelId = enableSeedanceMini();
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        long variantId = seedStoryboardImageReference(tenantId, projectId, storyboardId, ownerId);
        grantTeamPoints(tenantId, 5);

        MvcResult created = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "storyboardId":%d,
                      "modelId":%d,
                      "prompt":"界面展示提示词",
                      "durationSeconds":5,
                      "aspectRatio":"9:16",
                      "resolution":"720p",
                      "generateAudio":true,
                      "watermark":false
                    }
                    """.formatted(storyboardId, modelId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status", is("PENDING")))
            .andReturn();
        Long taskId = readLong(created, "$.data.id");
        assertThat(jdbc.queryForObject("select count(*) from ai_execution_attempt where execution_id = (select execution_id from ai_video_task where id = ?)", Integer.class, taskId)).isZero();
        pollVideoTask(token, tenantId, projectId, taskId)
            .andExpect(jsonPath("$.data.status", is("GENERATING")));

        var task = jdbc.queryForMap("""
            select compiled_prompt, request_snapshot_json, generate_audio, watermark, execution_id
              from ai_video_task where id = ?
            """, taskId);
        assertThat(task.get("compiled_prompt")).isEqualTo("首帧使用图片1完成广告");
        assertThat(task.get("request_snapshot_json").toString())
            .contains("\"compiledPrompt\":\"首帧使用图片1完成广告\"", "\"resolution\":\"720p\"");
        assertThat(task.get("generate_audio")).isEqualTo(true);
        assertThat(task.get("watermark")).isEqualTo(false);
        assertThat(task.get("execution_id")).isNotNull();
        var reference = jdbc.queryForMap("select * from ai_video_task_reference where task_id = ?", taskId);
        assertThat(reference.get("source_id")).isEqualTo(variantId);
        assertThat(reference.get("compiled_label")).isEqualTo("图片1");
        assertThat(reference.get("provider_role")).isEqualTo("reference_image");
        assertThat(reference.get("provider_url").toString()).contains("seedance-frame.png");
        jdbc.update("update ai_image_result set image_url = 'https://cdn.example/replaced.png' where id = 1");
        assertThat(jdbc.queryForObject(
            "select provider_url from ai_video_task_reference where task_id = ?", String.class, taskId))
            .contains("seedance-frame.png");
        mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/poll".formatted(projectId, taskId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status", is("SUCCEEDED")));
        assertThat(jdbc.queryForObject(
            "select provider_result_metadata_json from ai_video_task where id = ?", String.class, taskId))
            .contains("\"resolution\":\"720p\"", "\"generateAudio\":true");
        assertThat(jdbc.queryForObject(
            "select duration_seconds from ai_video_result where task_id = ?", java.math.BigDecimal.class, taskId))
            .isEqualByComparingTo("5");

        Long invalidStoryboardId = createStoryboardWithShot(tenantId, projectId, ownerId, 2);
        jdbc.update("""
            update storyboard
               set prompt_document_json = '{"version":2,"nodes":[
                 {"type":"text","text":"无效"},
                 {"type":"mention","mediaType":"IMAGE","sourceType":"ASSET_VISUAL_VARIANT",
                  "sourceId":999999,"displayName":"不存在图片"}]}'
             where id = ?
            """, invalidStoryboardId);
        int taskCount = jdbc.queryForObject("select count(*) from ai_video_task", Integer.class);
        int executionCount = jdbc.queryForObject("select count(*) from ai_execution_task", Integer.class);

        mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"storyboardId":%d,"modelId":%d,"prompt":"无效引用",
                     "durationSeconds":5,"aspectRatio":"9:16","resolution":"720p"}
                    """.formatted(invalidStoryboardId, modelId)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode", is("VALIDATION_ERROR")));
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task", Integer.class)).isEqualTo(taskCount);
        assertThat(jdbc.queryForObject("select count(*) from ai_execution_task", Integer.class)).isEqualTo(executionCount);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void estimatesAndFreezesCapturedFrameExplicitVoiceAndDecimalToolsTogether(boolean standaloneVoice) throws Exception {
        var received = new java.util.concurrent.atomic.AtomicReference<String>();
        var submissions = new java.util.concurrent.atomic.AtomicInteger();
        var queries = new java.util.concurrent.atomic.AtomicInteger();
        var failQuery = new java.util.concurrent.atomic.AtomicBoolean();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/contents/generations/tasks", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                received.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                submissions.incrementAndGet();
                writeJson(exchange, 200, "{\"id\":\"combined-local-task\"}");
            } else if (failQuery.get()) {
                writeJson(exchange, 200, "{\"id\":\"combined-local-task\",\"status\":\"failed\",\"error\":{\"code\":\"GenerationFailed\",\"message\":\"Generation failed\"}}");
            } else if (queries.incrementAndGet() == 1) {
                writeJson(exchange, 503, "{\"error\":{\"code\":\"ServiceUnavailable\",\"message\":\"temporary\"}}");
            } else writeJson(exchange, 200, "{\"id\":\"combined-local-task\",\"status\":\"running\"}");
        });
        server.start();
        try {
        when(cos.generatePresignedUrl(any(com.qcloud.cos.model.GeneratePresignedUrlRequest.class), any(Boolean.class)))
            .thenAnswer(call -> new java.net.URL("https://cos.example/" +
                call.getArgument(0, com.qcloud.cos.model.GeneratePresignedUrlRequest.class).getKey() + "?signature=offline"));
        String token = registerUser("13800016041", "Combined Owner");
        Long tenant = createTenant(token, "Combined reference team");
        Long owner = userIdByMobile("13800016041");
        Long project = createProject(token, tenant, owner, "Combined project", "COMBINED_REFERENCES");
        Long model = enableSeedanceMini("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v3");
        Long board = createStoryboard(tenant, project, owner);
        Long source = createStoryboardWithShot(tenant, project, owner, 2);
        jdbc.update("update storyboard set episode_no=2 where id=?", source);
        jdbc.update("""
            insert into character_asset(id,tenant_id,project_id,name,role_type,status,created_by,created_at,updated_at)
            values (96991,?,?,'Speaker','SUPPORTING','CONFIRMED',?,now(),now())
            """, tenant, project, owner);
        String audioPath = "materials/0/system_audio/202612/" + "a".repeat(64) + "/v1/original.wav";
        jdbc.update("""
            insert into system_audio_asset(id,name,source_path,content_sha256,storage_path,mime_type,
              file_size,duration_seconds,status,created_at,updated_at)
            values (96992,'Combined voice','test',?,?,'audio/wav',100,2,'ACTIVE',now(),now())
            """, "a".repeat(64), audioPath);
        jdbc.update("""
            insert into ai_image_result(id,tenant_id,project_id,target_type,target_id,image_url,storage_path,
              mime_type,width,height,file_size,is_selected,status,created_at,updated_at)
            values (96993,?,?,'VIDEO_FRAME',?,'https://cdn.example/captured.png',?,
              'image/png',720,1280,1000,false,'ACTIVE',now(),now())
            """, tenant, project, source, "materials/" + tenant + "/" + project + "/captured.png");
        jdbc.update("""
            insert into video_frame_capture(image_result_id,tenant_id,project_id,source_video_result_id,
              storyboard_id,frame_time_seconds,session_token,created_by,created_at)
            values (96993,?,?,96994,?,2.5,'combined-frame',?,now())
            """, tenant, project, source, owner);
        jdbc.update("update storyboard set first_frame_url=null,prompt_document_json=? where id=?", """
            {"version":3,"nodes":[
              {"type":"mention","mediaType":"IMAGE","sourceType":"VIDEO_FRAME","sourceId":96993,"displayName":"Captured frame"},
              {"type":"duration","shotId":"combined-shot","seconds":2.5},
              {"type":"dialogue","shotId":"combined-shot","kind":"DIALOGUE","text":"Keep this exact line.",
               "speakerId":96991,"speakerName":"Speaker","voiceMode":"EXPLICIT",
               "voice":{"sourceProjectId":%d,"resourceType":"SYSTEM_AUDIO_ASSET","resourceId":96992,"name":"Combined voice"}}
            ]}
            """.formatted(project), board);
        if (standaloneVoice) {
            var document = new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, board));
            var nodes = (com.fasterxml.jackson.databind.node.ArrayNode) document.path("nodes");
            var dialogue = (com.fasterxml.jackson.databind.node.ObjectNode) nodes.get(2);
            var voice = dialogue.deepCopy().put("type", "voice");
            voice.remove(java.util.List.of("shotId", "kind", "text"));
            nodes.add(voice);
            dialogue.put("voiceMode", "INHERIT").remove("voice");
            jdbc.update("update storyboard set prompt_document_json=? where id=?", document.toString(), board);
        }
        grantTeamPoints(tenant, 10);
        String data = """
            {"storyboardId":%d,"modelId":%d,"prompt":"Combined reference scene","durationSeconds":5,"aspectRatio":"9:16","resolution":"720p","generateAudio":true}
            """.formatted(board, model);
        mockMvc.perform(post("/api/tenants/%d/points/estimate".formatted(tenant))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant)
                .contentType(MediaType.APPLICATION_JSON).content("{\"operations\":[{\"url\":\"/api/projects/" + project + "/ai-video-tasks\",\"data\":" + data + "}]}"))
            .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenant)).isZero();
        MvcResult created = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(project))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant)
                .contentType(MediaType.APPLICATION_JSON).content(data)).andExpect(status().isOk()).andReturn();
        Long task = readLong(created, "$.data.id");
        String snapshot = jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?", String.class, task);
        assertThat(snapshot).contains("combined-shot", "2.5", "Keep this exact line.", "EXPLICIT", "SYSTEM_AUDIO_ASSET", "VIDEO_FRAME");
        assertThat(jdbc.queryForObject("select compiled_prompt from ai_video_task where id=?", String.class, task))
            .contains("图片1", "音频1", "2.5", "Keep this exact line.");
        assertThat(jdbc.queryForList("select source_type from ai_video_task_reference where task_id=?", String.class, task))
            .containsExactlyInAnyOrder("VIDEO_FRAME", "SYSTEM_AUDIO_ASSET");
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenant)).isEqualTo(1);
        String originalDocument = jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, board);
        jdbc.update("update storyboard set prompt_document_json=null where id=?", board);
        assertThat(jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?", String.class, task)).isEqualTo(snapshot);
        pollVideoTask(token, tenant, project, task).andExpect(jsonPath("$.data.status", is("GENERATING")));
        assertThat(submissions.get()).isEqualTo(1);
        var request = new com.fasterxml.jackson.databind.ObjectMapper().readTree(received.get());
        var content = request.path("content");
        assertThat(content.size()).isEqualTo(3);
        assertThat(content.get(0).path("text").asText()).contains("图片1", "音频1", "2.5", "Keep this exact line.");
        assertThat(content.get(1).path("role").asText()).isEqualTo("reference_image");
        assertThat(java.net.URI.create(content.get(1).path("image_url").path("url").asText()).getPath()).endsWith("/captured.png");
        assertThat(content.get(2).path("role").asText()).isEqualTo("reference_audio");
        assertThat(java.net.URI.create(content.get(2).path("audio_url").path("url").asText()).getPath()).isEqualTo("/" + audioPath);
        jdbc.update("update ai_video_task set next_poll_at=now() where id=?", task);
        pollVideoTask(token, tenant, project, task).andExpect(jsonPath("$.data.status", is("GENERATING")));
        jdbc.update("update ai_video_task set next_poll_at=now() where id=?", task);
        pollVideoTask(token, tenant, project, task).andExpect(jsonPath("$.data.status", is("GENERATING")));
        assertThat(queries.get()).isEqualTo(2);
        assertThat(submissions.get()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenant)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?", String.class, task)).isEqualTo(snapshot);
        failQuery.set(true);
        jdbc.update("update ai_video_task set next_poll_at=now() where id=?", task);
        pollVideoTask(token, tenant, project, task).andExpect(jsonPath("$.data.status", is("FAILED")));
        jdbc.update("update storyboard set prompt_document_json=? where id=?",
            originalDocument.replace("2.5", "3.5").replace("Keep this exact line.", "Use the revised line."), board);
        Long regenerated = null;
        for (int click = 0; click < 2; click++) {
            MvcResult result = mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/regenerate".formatted(project, task))
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant))
                .andExpect(status().isOk()).andReturn();
            Long id = readLong(result, "$.data.id");
            assertThat(id).isNotEqualTo(task);
            if (regenerated != null) assertThat(id).isEqualTo(regenerated);
            regenerated = id;
        }
        assertThat(jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?", String.class, task)).isEqualTo(snapshot);
        assertThat(jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?", String.class, regenerated))
            .contains("3.5", "Use the revised line.", "VIDEO_FRAME", "SYSTEM_AUDIO_ASSET")
            .doesNotContain("Keep this exact line.");
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id=?", Integer.class, tenant)).isEqualTo(2);
        failQuery.set(false);
        pollVideoTask(token, tenant, project, regenerated).andExpect(jsonPath("$.data.status", is("GENERATING")));
        assertThat(submissions.get()).isEqualTo(2);
        assertThat(new com.fasterxml.jackson.databind.ObjectMapper().readTree(received.get()).path("content").get(0).path("text").asText())
            .contains("3.5", "Use the revised line.", "图片1", "音频1").doesNotContain("Keep this exact line.");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void createsCompletesSavesBindsAndProtectsStoryboardVideoResult() throws Exception {
        String token = registerUser("13800016001", "Video Owner");
        Long tenantId = createTenant(token, "视频生成团队");
        Long ownerId = userIdByMobile("13800016001");
        Long projectId = createProject(token, tenantId, ownerId, "分镜视频项目", "AI_VIDEO_TASK_FLOW");
        Long modelId = createVideoService(token, tenantId);
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        grantTeamPoints(tenantId, 5);

        MvcResult createResult = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "storyboardId":%d,
                      "modelId":%d,
                      "prompt":"雨夜中女主缓慢推门进入，镜头轻微推近，情绪紧张",
                      "negativePrompt":"画面扭曲，人物畸形",
                      "firstFrameUrl":"https://cdn.example.com/first-frame.jpg",
                      "durationSeconds":5,
                      "aspectRatio":"9:16",
                      "resolution":"STANDARD",
                      "cameraMovement":"PUSH_IN",
                      "motionStrength":"MEDIUM"
                    }
                    """.formatted(storyboardId, modelId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.id", notNullValue()))
            .andExpect(jsonPath("$.data.executionId", notNullValue()))
            .andExpect(jsonPath("$.data.status", is("PENDING")))
            .andReturn();

        Long taskId = readLong(createResult, "$.data.id");
        pollVideoTask(token, tenantId, projectId, taskId)
            .andExpect(jsonPath("$.data.status", is("GENERATING")));
        var inflight = jdbc.queryForMap("select status, phase, claim_token, claim_expires_at from ai_execution_task where id = (select execution_id from ai_video_task where id = ?)", taskId);
        assertThat(inflight.get("status")).isEqualTo("RUNNING");
        assertThat(inflight.get("phase")).isEqualTo("VIDEO_QUERY");
        assertThat(inflight.get("claim_token")).isNull();
        assertThat(inflight.get("claim_expires_at")).isNull();

        mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/poll".formatted(projectId, taskId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status", is("SUCCEEDED")))
            .andExpect(jsonPath("$.data.results", hasSize(1)))
            .andExpect(jsonPath("$.data.results[0].videoUrl", containsString("/playback")));

        MvcResult detailResult = mockMvc.perform(get("/api/projects/%d/ai-video-tasks/%d".formatted(projectId, taskId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status", is("SUCCEEDED")))
            .andExpect(jsonPath("$.data.results", hasSize(1)))
            .andReturn();
        Long resultId = readLong(detailResult, "$.data.results[0].id");

        mockMvc.perform(post("/api/projects/%d/ai-video-results/%d/save-material".formatted(projectId, resultId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.materialId", notNullValue()));

        mockMvc.perform(post("/api/projects/%d/ai-video-results/%d/bind-storyboard".formatted(projectId, resultId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.isSelected", is(true)));

        mockMvc.perform(delete("/api/projects/%d/ai-video-results/%d".formatted(projectId, resultId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode", is("AI_VIDEO_RESULT_IN_USE")));

        mockMvc.perform(get("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .param("status", "SUCCEEDED"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total", is(1)))
            .andExpect(jsonPath("$.data.data", hasSize(1)))
            .andExpect(jsonPath("$.data.data[0].id", is(taskId.intValue())));

        String storagePath = jdbc.queryForObject(
            "select storage_path from ai_video_result where task_id = ?",
            String.class,
            taskId
        );
        assertThat(storedObjectBytes(storagePath)).isNotEmpty();
    }

    @Test
    void returnsExistingActiveTaskForDuplicateCreateRequest() throws Exception {
        String token = registerUser("13800016004", "Idempotent Owner");
        Long tenantId = createTenant(token, "幂等视频团队");
        Long ownerId = userIdByMobile("13800016004");
        Long projectId = createProject(token, tenantId, ownerId, "幂等视频项目", "AI_VIDEO_IDEMPOTENT");
        Long modelId = createVideoService(token, tenantId);
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        grantTeamPoints(tenantId, 1);

        Long firstTaskId = createVideoTask(token, tenantId, projectId, storyboardId, modelId, "同一条视频提示词");
        Long secondTaskId = createVideoTask(token, tenantId, projectId, storyboardId, modelId, "同一条视频提示词");

        assert firstTaskId.equals(secondTaskId);
        Integer taskCount = jdbc.queryForObject(
            "select count(*) from ai_video_task where tenant_id = ? and project_id = ?",
            Integer.class,
            tenantId,
            projectId
        );
        assert taskCount == 1;
        Integer balance = jdbc.queryForObject("select balance from team_point_account where tenant_id = ?", Integer.class, tenantId);
        assert balance == 0;
    }

    @Test
    void queuesNewTaskWhenTenantConcurrencyLimitIsReached() throws Exception {
        String token = registerUser("13800016005", "Concurrency Owner");
        Long tenantId = createTenant(token, "并发视频团队");
        Long ownerId = userIdByMobile("13800016005");
        Long projectId = createProject(token, tenantId, ownerId, "并发视频项目", "AI_VIDEO_CONCURRENCY");
        Long modelId = createVideoService(token, tenantId);
        Long firstStoryboardId = createStoryboard(tenantId, projectId, ownerId);
        Long secondStoryboardId = createStoryboardWithShot(tenantId, projectId, ownerId, 2);
        grantTeamPoints(tenantId, 2);
        Long firstTaskId = createVideoTask(token, tenantId, projectId, firstStoryboardId, modelId, "第一条视频提示词");
        jdbc.update("update ai_video_task set next_poll_at = dateadd('minute', 10, now()) where id = ?", firstTaskId);

        mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(videoTaskPayload(secondStoryboardId, modelId, "第二条视频提示词")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status", is("PENDING")));
        aiVideoTaskService.pollDueTasks();
        assertThat(jdbc.queryForObject("select count(*) from ai_execution_task where tenant_id = ? and status = 'RUNNING'", Integer.class, tenantId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from ai_execution_task where tenant_id = ? and status = 'PENDING'", Integer.class, tenantId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from ai_execution_attempt where execution_id in (select execution_id from ai_video_task where tenant_id = ?)", Integer.class, tenantId)).isEqualTo(1);
    }

    @Test
    void ambiguousSubmissionFailureIsNotResubmittedByBackgroundPolling() throws Exception {
        AtomicInteger submissions = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/video/generations", exchange -> {
            submissions.incrementAndGet();
            writeJson(exchange, 503, "{\"message\":\"upstream outcome unknown\"}");
        });
        server.start();
        try {
            String token = registerUser("13800016024", "Unknown Submit Owner");
            Long tenantId = createTenant(token, "提交结果未知团队");
            Long ownerId = userIdByMobile("13800016024");
            Long projectId = createProject(token, tenantId, ownerId, "未知提交项目", "UNKNOWN_SUBMIT");
            Long modelId = createVideoService(token, tenantId, "http://127.0.0.1:" + server.getAddress().getPort());
            Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
            grantTeamPoints(tenantId, 1);
            Long taskId = createVideoTask(token, tenantId, projectId, storyboardId, modelId, "只允许提交一次");
            aiVideoTaskService.pollDueTasks();
            aiVideoTaskService.pollDueTasks();
            assertThat(submissions.get()).isEqualTo(1);
            assertThat(jdbc.queryForObject("select status from ai_video_task where id = ?", String.class, taskId)).isEqualTo("FAILED");
            Long executionId = jdbc.queryForObject("select execution_id from ai_video_task where id = ?", Long.class, taskId);
            assertThat(jdbc.queryForObject("select status from ai_execution_task where id = ?", String.class, executionId)).isEqualTo("FAILED");
            assertThat(jdbc.queryForObject("select claim_token from ai_execution_task where id = ?", String.class, executionId)).isNull();
            assertThat(jdbc.queryForObject("select status from ai_point_reservation where execution_id = ?", String.class, executionId)).isEqualTo("SETTLEMENT_REVIEW_REQUIRED");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void cancelingQueuedVideoReleasesReservationWithoutProviderAttempt() throws Exception {
        String token = registerUser("13800016023", "Queued Cancel Owner");
        Long tenantId = createTenant(token, "排队取消团队");
        Long ownerId = userIdByMobile("13800016023");
        Long projectId = createProject(token, tenantId, ownerId, "排队取消项目", "QUEUED_CANCEL");
        Long modelId = createVideoService(token, tenantId);
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        grantTeamPoints(tenantId, 1);
        MvcResult created = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON)
                .content(videoTaskPayload(storyboardId, modelId, "尚未提交的视频")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status", is("PENDING"))).andReturn();
        Long taskId = readLong(created, "$.data.id");
        mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/cancel".formatted(projectId, taskId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status", is("CANCELED")));
        aiVideoTaskService.pollDueTasks();
        Long executionId = jdbc.queryForObject("select execution_id from ai_video_task where id = ?", Long.class, taskId);
        assertThat(jdbc.queryForObject("select count(*) from ai_execution_attempt where execution_id = ?", Integer.class, executionId)).isZero();
        assertThat(jdbc.queryForObject("select status from ai_point_reservation where execution_id = ?", String.class, executionId)).isEqualTo("RELEASED");
        assertThat(jdbc.queryForObject("select claim_token from ai_execution_task where id = ?", String.class, executionId)).isNull();
        MvcResult regenerated = mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/regenerate".formatted(projectId, taskId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status", is("PENDING"))).andReturn();
        Long newTaskId = readLong(regenerated, "$.data.id");
        Long newExecutionId = readLong(regenerated, "$.data.executionId");
        assertThat(newTaskId).isNotEqualTo(taskId);
        assertThat(newExecutionId).isNotEqualTo(executionId);
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id = ?", Integer.class, tenantId)).isEqualTo(2);
        pollVideoTask(token, tenantId, projectId, newTaskId).andExpect(jsonPath("$.data.status", is("GENERATING")));
        assertThat(jdbc.queryForObject("select status from ai_execution_task where id = ?", String.class, newExecutionId)).isEqualTo("RUNNING");
        assertThat(jdbc.queryForObject("select status from ai_point_reservation where execution_id = ?", String.class, newExecutionId)).isEqualTo("RESERVED");
    }

    @Test
    void regeneratingSuccessfulVideoCreatesFreshExecutionAndReservation() throws Exception {
        String token = registerUser("13800016025", "Successful Regenerate Owner");
        Long tenantId = createTenant(token, "成功重生成团队");
        Long ownerId = userIdByMobile("13800016025");
        Long projectId = createProject(token, tenantId, ownerId, "成功重生成项目", "SUCCESS_REGENERATE");
        Long modelId = createVideoService(token, tenantId);
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        grantTeamPoints(tenantId, 3);
        Long taskId = createVideoTask(token, tenantId, projectId, storyboardId, modelId, "重生成相同内容");
        pollVideoTask(token, tenantId, projectId, taskId).andExpect(jsonPath("$.data.status", is("SUCCEEDED")));
        Long oldExecutionId = jdbc.queryForObject("select execution_id from ai_video_task where id = ?", Long.class, taskId);
        MvcResult regenerated = mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/regenerate".formatted(projectId, taskId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status", is("PENDING"))).andReturn();
        Long newTaskId = readLong(regenerated, "$.data.id");
        Long newExecutionId = readLong(regenerated, "$.data.executionId");
        assertThat(newExecutionId).isNotEqualTo(oldExecutionId);
        assertThat(jdbc.queryForObject("select request_hash from ai_video_task where id = ?", String.class, newTaskId))
            .isEqualTo(jdbc.queryForObject("select request_hash from ai_video_task where id = ?", String.class, taskId));
        assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where tenant_id = ?", Integer.class, tenantId)).isEqualTo(2);
        pollVideoTask(token, tenantId, projectId, newTaskId).andExpect(jsonPath("$.data.status", is("GENERATING")));
    }

    @Test
    void expiredQueuedCancellationClaimDoesNotStrandPendingVideo() throws Exception {
        String token = registerUser("13800016026", "Expired Cancel Owner");
        Long tenantId = createTenant(token, "取消恢复团队");
        Long ownerId = userIdByMobile("13800016026");
        Long projectId = createProject(token, tenantId, ownerId, "取消恢复项目", "EXPIRED_CANCEL");
        Long modelId = createVideoService(token, tenantId);
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        grantTeamPoints(tenantId, 1);
        MvcResult queued = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON)
                .content(videoTaskPayload(storyboardId, modelId, "恢复取消中断的排队任务")))
            .andExpect(status().isOk()).andReturn();
        Long taskId = readLong(queued, "$.data.id");
        jdbc.update("update ai_video_task set execution_token = 'dead-cancel', execution_phase = 'VIDEO_CANCEL', execution_timeout_at = dateadd('minute', -1, now()) where id = ?", taskId);
        when(executionPools.tryAcquire(com.antshorttv.execution.AiExecutionPoolType.VIDEO_QUERY)).thenReturn(null);
        aiVideoTaskService.pollDueTasks();
        assertThat(jdbc.queryForObject("select status from ai_video_task where id = ?", String.class, taskId)).isEqualTo("GENERATING");
        assertThat(jdbc.queryForObject("select execution_token from ai_video_task where id = ?", String.class, taskId)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from ai_execution_attempt where execution_id = (select execution_id from ai_video_task where id = ?)", Integer.class, taskId)).isEqualTo(1);
    }

    @Test
    void rejectsVideoTaskWhenTeamPointsAreInsufficient() throws Exception {
        String token = registerUser("13800016008", "Video Point Owner");
        Long tenantId = createTenant(token, "视频积分团队");
        Long ownerId = userIdByMobile("13800016008");
        Long projectId = createProject(token, tenantId, ownerId, "视频积分项目", "AI_VIDEO_NO_POINTS");
        Long modelId = createVideoService(token, tenantId);
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);

        mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(videoTaskPayload(storyboardId, modelId, "积分不足的视频提示词")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode", is("TEAM_POINTS_INSUFFICIENT")));
    }

    @Test
    void rejectsVideoTaskBeforeProviderWhenCallBillingIsMissing() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/video/generations", exchange -> {
            calls.incrementAndGet();
            writeJson(exchange, 200, "{\"externalTaskId\":\"unexpected\",\"status\":\"ACCEPTED\"}");
        });
        server.start();
        try {
            String token = registerUser("13800016015", "Missing Video Billing Owner");
            Long tenantId = createTenant(token, "视频缺价团队");
            Long ownerId = userIdByMobile("13800016015");
            Long projectId = createProject(token, tenantId, ownerId, "视频缺价项目", "AI_VIDEO_MISSING_CALL_PRICE");
            Long modelId = createVideoService(
                token, tenantId, "http://127.0.0.1:%d".formatted(server.getAddress().getPort()));
            Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
            grantTeamPoints(tenantId, 5);
            jdbc.update("""
                delete from ai_model_price_component
                 where price_version_id in (select id from ai_model_price_version where model_id = ?)
                   and metric = 'CALL'
                """, modelId);
            jdbc.update("""
                delete from ai_model_point_price_component
                 where price_version_id in (select id from ai_model_point_price_version where model_id = ?)
                   and metric = 'CALL'
                """, modelId);

            mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                    .header("X-Tenant-Id", tenantId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(videoTaskPayload(storyboardId, modelId, "缺少调用价格")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode", is("AI_MODEL_BILLING_MISSING")));

            assertThat(calls.get()).isZero();
            assertThat(jdbc.queryForObject(
                "select count(*) from ai_video_task where tenant_id = ?", Integer.class, tenantId)).isZero();
            assertThat(jdbc.queryForObject(
                "select count(*) from ai_point_reservation where tenant_id = ?", Integer.class, tenantId)).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void backgroundPollingCompletesDueGeneratingTasks() throws Exception {
        String token = registerUser("13800016006", "Polling Owner");
        Long tenantId = createTenant(token, "轮询视频团队");
        Long ownerId = userIdByMobile("13800016006");
        Long projectId = createProject(token, tenantId, ownerId, "轮询视频项目", "AI_VIDEO_POLLING");
        Long modelId = createVideoService(token, tenantId);
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        grantTeamPoints(tenantId, 1);
        Long taskId = createVideoTask(token, tenantId, projectId, storyboardId, modelId, "后台轮询视频提示词");

        aiVideoTaskService.pollDueTasks();
        aiVideoTaskService.pollDueTasks();

        mockMvc.perform(get("/api/projects/%d/ai-video-tasks/%d".formatted(projectId, taskId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status", is("SUCCEEDED")))
            .andExpect(jsonPath("$.data.results", hasSize(1)));
        Integer resultCount = jdbc.queryForObject("select count(*) from ai_video_result where task_id = ?", Integer.class, taskId);
        Integer attemptCount = jdbc.queryForObject("""
            select count(*)
              from ai_execution_attempt a
              join ai_video_task t on t.execution_id = a.execution_id
             where t.id = ?
            """, Integer.class, taskId);
        var task = jdbc.queryForMap("select * from ai_video_task where id = ?", taskId);
        Long executionId = ((Number) task.get("execution_id")).longValue();
        org.assertj.core.api.Assertions.assertThat(resultCount).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(attemptCount).isEqualTo(2);
        org.assertj.core.api.Assertions.assertThat(task.get("execution_token")).isNull();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "select count(*) from ai_usage_cost_line where execution_id = ?",
            Integer.class,
            executionId
        )).isEqualTo(2);
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "select count(*) from point_ledger where execution_id = ? and entry_type = 'SETTLE'",
            Integer.class,
            executionId
        )).isEqualTo(1);
    }

    @Test
    void backgroundPollingFailsTimedOutTasks() throws Exception {
        String token = registerUser("13800016007", "Timeout Owner");
        Long tenantId = createTenant(token, "超时视频团队");
        Long ownerId = userIdByMobile("13800016007");
        Long projectId = createProject(token, tenantId, ownerId, "超时视频项目", "AI_VIDEO_TIMEOUT");
        Long modelId = createVideoService(token, tenantId);
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        grantTeamPoints(tenantId, 1);
        Long taskId = createVideoTask(token, tenantId, projectId, storyboardId, modelId, "超时视频提示词");
        jdbc.update("""
            update ai_video_task
            set submitted_at = dateadd('minute', -25, now()),
                started_at = dateadd('minute', -25, now())
            where id = ?
            """, taskId);

        aiVideoTaskService.pollDueTasks();
        aiVideoTaskService.pollDueTasks();

        mockMvc.perform(get("/api/projects/%d/ai-video-tasks/%d".formatted(projectId, taskId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status", is("FAILED")))
            .andExpect(jsonPath("$.data.errorMessage", containsString("超时")));
        Long executionId = jdbc.queryForObject(
            "select execution_id from ai_video_task where id = ?", Long.class, taskId);
        assertThat(jdbc.queryForObject(
            "select status from ai_point_reservation where execution_id = ?",
            String.class,
            executionId
        )).isEqualTo("SETTLEMENT_REVIEW_REQUIRED");
        assertThat(jdbc.queryForObject(
            "select count(*) from point_ledger where execution_id = ? and entry_type = 'SETTLEMENT_REVIEW'",
            Integer.class,
            executionId
        )).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from point_ledger where execution_id = ? and entry_type = 'SETTLE'",
            Integer.class, executionId)).isZero();
        assertThat(jdbc.queryForObject("select reserved_points - settled_points - released_points from ai_point_reservation where execution_id = ?",
            java.math.BigDecimal.class, executionId)).isEqualByComparingTo("1");
    }

    @Test
    void rejectsCreationWhenStoryboardHasNoFirstFrame() throws Exception {
        String token = registerUser("13800016002", "No Frame Owner");
        Long tenantId = createTenant(token, "无首帧团队");
        Long ownerId = userIdByMobile("13800016002");
        Long projectId = createProject(token, tenantId, ownerId, "无首帧项目", "AI_VIDEO_NO_FRAME");
        createVideoService(token, tenantId);
        Long storyboardId = createStoryboardWithoutFirstFrame(tenantId, projectId, ownerId);

        mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "storyboardId":%d,
                      "prompt":"女主走入大厅",
                      "durationSeconds":5,
                      "aspectRatio":"9:16"
                    }
                    """.formatted(storyboardId)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode", is("AI_VIDEO_STORYBOARD_FIRST_FRAME_REQUIRED")));
        Long readyStoryboardId = createStoryboardWithShot(tenantId, projectId, ownerId, 2);
        grantTeamPoints(tenantId, 5);
        mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"storyboardId":%d,"prompt":"女主走入大厅","durationSeconds":5,
                     "aspectRatio":"9:16","textOnly":true}
                    """.formatted(readyStoryboardId)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode", is("VALIDATION_ERROR")))
            .andExpect(jsonPath("$.errorMessage", is("所选视频模型暂不支持纯文生视频，请选择 Seedance 模型。")));

    }

    @Test
    void rejectsCreationWhenTenantHasNoVideoService() throws Exception {
        String token = registerUser("13800016003", "No Service Owner");
        Long tenantId = createTenant(token, "无视频服务团队");
        Long ownerId = userIdByMobile("13800016003");
        Long projectId = createProject(token, tenantId, ownerId, "无服务项目", "AI_VIDEO_NO_SERVICE");
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "storyboardId":%d,
                      "prompt":"女主走入大厅",
                      "durationSeconds":5,
                      "aspectRatio":"9:16"
                    }
                    """.formatted(storyboardId)))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode", is("AI_MODEL_NOT_FOUND")));
    }

    @Test
    void rejectsVideoTaskWhenServiceKeyCannotBeDecrypted() throws Exception {
        String token = registerUser("13800016009", "Decrypt Owner");
        Long tenantId = createTenant(token, "解密失败团队");
        Long ownerId = userIdByMobile("13800016009");
        Long projectId = createProject(token, tenantId, ownerId, "解密失败项目", "AI_VIDEO_DECRYPT");
        Long modelId = createVideoService(token, tenantId, "http://127.0.0.1:0/v1");
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        grantTeamPoints(tenantId, 1);

        AtomicInteger callCount = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/video/generations", exchange -> handleVideoServerRequest(exchange, callCount));
        server.start();
        int port = server.getAddress().getPort();
        jdbc.update(
            "update ai_provider_config set base_url = ?, api_key_cipher = ? where provider_id = (select provider_id from ai_model where id = ?)",
            "http://127.0.0.1:" + port + "/v1",
            "not-a-valid-cipher",
            modelId
        );

        try {
            MvcResult queued = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                    .header("X-Tenant-Id", tenantId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(videoTaskPayload(storyboardId, modelId, "密钥坏掉的视频提示词")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("PENDING"))).andReturn();
            pollVideoTask(token, tenantId, projectId, readLong(queued, "$.data.id"))
                .andExpect(jsonPath("$.data.status", is("FAILED")))
                .andExpect(jsonPath("$.data.errorMessage", containsString("AI 服务密钥解密失败")));
            org.junit.jupiter.api.Assertions.assertEquals(0, callCount.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsUndecryptableVideoServiceKeyWithoutCallingProvider() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/video/generations", exchange -> {
            calls.incrementAndGet();
            byte[] body = "{\"externalTaskId\":\"unexpected\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            String token = registerUser("13800016010", "Broken Key Owner");
            Long tenantId = createTenant(token, "坏密钥视频团队");
            Long ownerId = userIdByMobile("13800016010");
            Long projectId = createProject(token, tenantId, ownerId, "坏密钥视频项目", "AI_VIDEO_BROKEN_KEY");
            Long modelId = createVideoService(token, tenantId, "http://127.0.0.1:%d".formatted(server.getAddress().getPort()));
            jdbc.update(
                "update ai_provider_config set api_key_cipher = ? where provider_id = (select provider_id from ai_model where id = ?)",
                new com.antshorttv.ai.AiSecretCodec("other-secret").encrypt("sk-real-qwen"),
                modelId
            );
            Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
            grantTeamPoints(tenantId, 5);

            MvcResult result = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                    .header("X-Tenant-Id", tenantId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "storyboardId":%d,
                          "modelId":%d,
                          "prompt":"雨夜中女主缓慢推门进入",
                          "firstFrameUrl":"https://cdn.example.com/first-frame.jpg",
                          "durationSeconds":5,
                          "aspectRatio":"9:16",
                          "resolution":"STANDARD",
                          "cameraMovement":"PUSH_IN",
                          "motionStrength":"MEDIUM"
                        }
                      """.formatted(storyboardId, modelId)))
                .andExpect(status().isOk())
                .andReturn();

            assertThat(calls.get()).isZero();
            assertThat((String) JsonPath.read(result.getResponse().getContentAsString(), "$.data.status")).isEqualTo("PENDING");
            pollVideoTask(token, tenantId, projectId, readLong(result, "$.data.id"))
                .andExpect(jsonPath("$.data.status", is("FAILED")));
            assertThat(calls.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retainsArkSourceAndExpiryBeforeTransferRetryAndSwitchesPlaybackAtTwoHours() throws Exception {
        java.time.Instant completed = java.time.Instant.now().minusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        AtomicInteger downloads = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String sourceUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/generated.mp4?signature=source";
        server.createContext("/api/v3/contents/generations/tasks", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                writeJson(exchange, 200, "{\"id\":\"ark-source-task\",\"status\":\"queued\"}");
            } else {
                writeJson(exchange, 200, """
                    {"id":"ark-source-task","status":"succeeded","content":{"video_url":"%s"},
                     "updated_at":%d,"resolution":"720p","ratio":"9:16","duration":5,
                     "usage":{"completion_tokens":1,"total_tokens":1}}
                    """.formatted(sourceUrl, completed.getEpochSecond()));
            }
        });
        server.createContext("/generated.mp4", exchange -> {
            if (downloads.incrementAndGet() == 1) {
                writeJson(exchange, 502, "{\"message\":\"temporary transfer failure\"}");
                return;
            }
            byte[] body = "video".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        try {
            String token = registerUser("13800016030", "Ark Source Owner");
            Long tenantId = createTenant(token, "火山源视频团队");
            Long ownerId = userIdByMobile("13800016030");
            Long projectId = createProject(token, tenantId, ownerId, "火山源视频项目", "ARK_SOURCE_PLAYBACK");
            Long modelId = enableSeedanceMini("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v3");
            Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
            jdbc.update("update storyboard set first_frame_url=null, prompt_document_json=null where id=?", storyboardId);
            grantTeamPoints(tenantId, 5);
            var created = mockMvc.perform(post("/api/projects/" + projectId + "/ai-video-tasks")
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                    .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"storyboardId":%d,"modelId":%d,"prompt":"山间日出","durationSeconds":5,
                         "aspectRatio":"9:16","resolution":"720p"}
                        """.formatted(storyboardId, modelId)))
                .andExpect(status().isOk()).andReturn();
            Long taskId = readLong(created, "$.data.id");
            pollVideoTask(token, tenantId, projectId, taskId).andExpect(jsonPath("$.data.status", is("GENERATING")));
            pollVideoTask(token, tenantId, projectId, taskId).andExpect(jsonPath("$.data.status", is("GENERATING")));
            String metadata = jdbc.queryForObject("select provider_result_metadata_json from ai_video_task where id=?", String.class, taskId);
            assertThat(metadata).contains(sourceUrl, completed.plusSeconds(86400).toString());
            assertThat(jdbc.queryForObject("select count(*) from ai_video_result where task_id=?", Integer.class, taskId)).isZero();

            pollVideoTask(token, tenantId, projectId, taskId).andExpect(jsonPath("$.data.status", is("SUCCEEDED")));
            var result = jdbc.queryForMap("select * from ai_video_result where task_id=?", taskId);
            assertThat(result.get("source_video_url")).isEqualTo(sourceUrl);
            assertThat(((java.sql.Timestamp) result.get("source_video_expires_at")).toLocalDateTime())
                .isEqualTo(java.time.LocalDateTime.ofInstant(completed.plusSeconds(86400), java.time.ZoneOffset.UTC));
            assertThat(result.get("video_url").toString()).doesNotContain("127.0.0.1");
            String playback = "/api/projects/" + projectId + "/ai-video-results/" + result.get("id") + "/playback";
            mockMvc.perform(get(playback).with(com.antshorttv.support.SessionTestSupport.authenticated(token)))
                .andExpect(status().isFound())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Location", sourceUrl))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control", "no-store"));
            jdbc.update("update ai_video_result set source_video_expires_at=? where id=?",
                java.time.LocalDateTime.ofInstant(java.time.Instant.now().plusSeconds(7199), java.time.ZoneOffset.UTC), result.get("id"));
            mockMvc.perform(get(playback).with(com.antshorttv.support.SessionTestSupport.authenticated(token)))
                .andExpect(status().isFound())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Location", containsString("antvcdn.aixmax.cn")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retriesProviderPollingWithoutSubmittingTheVideoTwice() throws Exception {
        AtomicInteger submissions = new AtomicInteger();
        AtomicInteger queries = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/video/generations", exchange -> {
            submissions.incrementAndGet();
            writeJson(exchange, 200, "{\"externalTaskId\":\"retry-task\",\"status\":\"ACCEPTED\"}");
        });
        server.createContext("/video/tasks", exchange -> {
            if (queries.incrementAndGet() == 1) {
                writeJson(exchange, 503, "{\"message\":\"temporary\"}");
                return;
            }
            writeJson(exchange, 200, """
                {"status":"SUCCEEDED","videoUrl":"http://127.0.0.1:%d/generated.mp4"}
                """.formatted(server.getAddress().getPort()));
        });
        server.createContext("/generated.mp4", exchange -> {
            byte[] body = "video".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        try {
            String token = registerUser("13800016011", "Polling Retry Owner");
            Long tenantId = createTenant(token, "轮询重试团队");
            Long ownerId = userIdByMobile("13800016011");
            Long projectId = createProject(token, tenantId, ownerId, "轮询重试项目", "AI_VIDEO_POLL_RETRY");
            Long modelId = createVideoService(token, tenantId, "http://127.0.0.1:" + server.getAddress().getPort());
            Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
            grantTeamPoints(tenantId, 1);
            Long taskId = createVideoTask(token, tenantId, projectId, storyboardId, modelId, "轮询失败后恢复");

            pollVideoTask(token, tenantId, projectId, taskId);
            pollVideoTask(token, tenantId, projectId, taskId)
                .andExpect(jsonPath("$.data.status", is("SUCCEEDED")));

            assertThat(submissions.get()).isEqualTo(1);
            assertThat(queries.get()).isEqualTo(2);
            assertThat(jdbc.queryForObject(
                """
                    select count(*)
                      from ai_execution_attempt a
                      join ai_video_task t on t.execution_id = a.execution_id
                     where t.id = ?
                    """,
                Integer.class,
                taskId
            )).isEqualTo(3);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void cancellationPreventsFurtherProviderPolling() throws Exception {
        AtomicInteger queries = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/video/generations", exchange ->
            writeJson(exchange, 200, "{\"externalTaskId\":\"cancel-task\",\"status\":\"ACCEPTED\"}"));
        server.createContext("/video/tasks", exchange -> {
            queries.incrementAndGet();
            writeJson(exchange, 200, "{\"status\":\"RUNNING\"}");
        });
        server.start();
        try {
            String token = registerUser("13800016012", "Cancel Owner");
            Long tenantId = createTenant(token, "取消视频团队");
            Long ownerId = userIdByMobile("13800016012");
            Long projectId = createProject(token, tenantId, ownerId, "取消视频项目", "AI_VIDEO_CANCEL");
            Long modelId = createVideoService(token, tenantId, "http://127.0.0.1:" + server.getAddress().getPort());
            Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
            grantTeamPoints(tenantId, 1);
            Long taskId = createVideoTask(token, tenantId, projectId, storyboardId, modelId, "取消后不查询");

            mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/cancel".formatted(projectId, taskId))
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                    .header("X-Tenant-Id", tenantId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("CANCELED")));
            aiVideoTaskService.pollDueTasks();

            assertThat(queries.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void recordsRetryAttemptsWhenCompletedVideoCannotBeDownloaded() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/video/generations", exchange ->
            writeJson(exchange, 200, "{\"externalTaskId\":\"download-task\",\"status\":\"ACCEPTED\"}"));
        server.createContext("/video/tasks", exchange -> writeJson(exchange, 200, """
            {"status":"SUCCEEDED","videoUrl":"http://127.0.0.1:%d/missing.mp4"}
            """.formatted(server.getAddress().getPort())));
        server.createContext("/missing.mp4", exchange -> writeJson(exchange, 502, "{\"message\":\"missing\"}"));
        server.start();
        try {
            String token = registerUser("13800016013", "Download Failure Owner");
            Long tenantId = createTenant(token, "下载失败团队");
            Long ownerId = userIdByMobile("13800016013");
            Long projectId = createProject(token, tenantId, ownerId, "下载失败项目", "AI_VIDEO_DOWNLOAD_FAIL");
            Long modelId = createVideoService(token, tenantId, "http://127.0.0.1:" + server.getAddress().getPort());
            Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
            grantTeamPoints(tenantId, 1);
            Long taskId = createVideoTask(token, tenantId, projectId, storyboardId, modelId, "下载失败重试");

            pollVideoTask(token, tenantId, projectId, taskId);
            pollVideoTask(token, tenantId, projectId, taskId);
            pollVideoTask(token, tenantId, projectId, taskId)
                .andExpect(jsonPath("$.data.status", is("FAILED")));

            assertThat(jdbc.queryForObject(
                """
                    select count(*)
                      from ai_execution_attempt a
                      join ai_video_task t on t.execution_id = a.execution_id
                     where t.id = ?
                    """,
                Integer.class,
                taskId
            )).isEqualTo(4);
            assertThat(jdbc.queryForObject(
                "select count(*) from ai_video_result where task_id = ?",
                Integer.class,
                taskId
            )).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void correlatesSuccessfulVideoWithExecutionCallAndSettlement() throws Exception {
        String token = registerUser("13800016014", "Settlement Owner");
        Long tenantId = createTenant(token, "视频结算团队");
        Long ownerId = userIdByMobile("13800016014");
        Long projectId = createProject(token, tenantId, ownerId, "视频结算项目", "AI_VIDEO_SETTLEMENT");
        Long modelId = createVideoService(token, tenantId);
        Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
        grantTeamPoints(tenantId, 2);
        Long taskId = createVideoTask(token, tenantId, projectId, storyboardId, modelId, "视频结算关联");

        pollVideoTask(token, tenantId, projectId, taskId);

        Long executionId = jdbc.queryForObject(
            "select execution_id from ai_video_task where id = ?",
            Long.class,
            taskId
        );
        assertThat(executionId).isNotNull();
        assertThat(jdbc.queryForObject(
            "select count(*) from ai_call_log where execution_id = ?",
            Integer.class,
            executionId
        )).isGreaterThan(0);
        assertThat(jdbc.queryForObject(
            "select count(*) from ai_execution_attempt where execution_id = ?",
            Integer.class,
            executionId
        )).isEqualTo(2);
        assertThat(jdbc.queryForObject(
            "select count(*) from ai_call_log where execution_id = ? and attempt_id is not null",
            Integer.class,
            executionId
        )).isEqualTo(2);
        assertThat(jdbc.queryForList(
            "select metric from ai_usage_line where execution_id = ? order by metric",
            String.class,
            executionId
        )).containsExactly("CALL", "VIDEO_SECOND");
        assertThat(jdbc.queryForObject(
            "select count(*) from ai_usage_cost_line where execution_id = ?",
            Integer.class,
            executionId
        )).isEqualTo(2);
        var billing = jdbc.queryForMap("""
            select cost_price_version_id, point_price_version_id, usage_cost_status
              from ai_execution_task where id = ?
            """, executionId);
        assertThat(billing.get("cost_price_version_id")).isNotNull();
        assertThat(billing.get("point_price_version_id")).isNotNull();
        assertThat(billing.get("usage_cost_status")).isEqualTo("PRICED");
        assertThat(jdbc.queryForObject(
            "select count(*) from ai_usage_cost_line where execution_id = ? and pricing_status = 'PRICED'",
            Integer.class,
            executionId
        )).isEqualTo(2);
        assertThat(jdbc.queryForObject(
            "select status from ai_point_reservation where execution_id = ?",
            String.class,
            executionId
        )).isEqualTo("SETTLED");
    }

    private Long createStoryboard(Long tenantId, Long projectId, Long createdBy) {
        return createStoryboardWithShot(tenantId, projectId, createdBy, 1);
    }

    private org.springframework.test.web.servlet.ResultActions pollVideoTask(
        String token,
        Long tenantId,
        Long projectId,
        Long taskId
    ) throws Exception {
        return mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/poll".formatted(projectId, taskId))
            .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
            .header("X-Tenant-Id", tenantId));
    }

    private void writeJson(HttpExchange exchange, int statusCode, String json) throws java.io.IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(statusCode, body.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }

    private Long createStoryboardWithShot(Long tenantId, Long projectId, Long createdBy, int shotNo) {
        jdbc.update("""
            insert into storyboard
              (tenant_id, project_id, episode_no, shot_no, shot_type, visual_description,
               characters, actions, scene, duration_seconds, image_prompt, video_prompt,
               first_frame_url, status, created_by, created_at, updated_at)
            values
              (?, ?, 1, ?, 'MEDIUM', '雨夜中女主站在豪宅门口', '女主',
               '缓慢推门', '豪宅门口', 5, '雨夜豪宅首帧', '镜头推近女主',
               'https://cdn.example.com/first-frame.jpg', 'READY', ?, now(), now())
            """, tenantId, projectId, shotNo, createdBy);
        return jdbc.queryForObject("select max(id) from storyboard where tenant_id = ? and project_id = ?", Long.class, tenantId, projectId);
    }

    private Long createStoryboardWithoutFirstFrame(Long tenantId, Long projectId, Long createdBy) {
        jdbc.update("""
            insert into storyboard
              (tenant_id, project_id, episode_no, shot_no, shot_type, visual_description,
               characters, actions, scene, duration_seconds, image_prompt, video_prompt,
               status, created_by, created_at, updated_at)
            values
              (?, ?, 1, 2, 'MEDIUM', '女主走入大厅', '女主',
               '走入大厅', '大厅', 5, '大厅首帧', '镜头跟随女主',
               'READY', ?, now(), now())
            """, tenantId, projectId, createdBy);
        return jdbc.queryForObject("select max(id) from storyboard where tenant_id = ? and project_id = ?", Long.class, tenantId, projectId);
    }

    private Long createVideoService(String token, Long tenantId) throws Exception {
        return createVideoService(token, tenantId, "https://example.com/v1");
    }

    private Long createVideoService(String token, Long tenantId, String baseUrl) throws Exception {
        Long providerId = jdbc.queryForObject(
            "select id from ai_provider where code = '火山'",
            Long.class
        );
        jdbc.update("update ai_provider set status = 'ENABLED' where id = ?", providerId);
        jdbc.update(
            "update ai_provider_config set api_key_cipher = ?, base_url = ?, status = 'ENABLED' where provider_id = ?",
            aiSecretCodec.encrypt("sk-test-1234"),
            baseUrl,
            providerId
        );
        Long modelId = jdbc.query(
            "select id from ai_model where code = 'TEST_VOLCENGINE_VIDEO'",
            rs -> rs.next() ? rs.getLong(1) : null
        );
        if (modelId == null) {
            jdbc.update(
                """
                    insert into ai_model
                      (provider_id, code, name, model_code, service_type, status, is_default, sort, config_json, created_at, updated_at)
                    values (?, 'TEST_VOLCENGINE_VIDEO', '测试视频模型', 'seedance-test', 'VIDEO', 'ENABLED', true, 100,
                      '{"submitEndpoint":"/video/generations","queryEndpoint":"/video/tasks"}', now(), now())
                    """,
                providerId
            );
            modelId = jdbc.queryForObject(
                "select id from ai_model where code = 'TEST_VOLCENGINE_VIDEO'",
                Long.class
            );
            jdbc.update(
                """
                    insert into ai_model_capability
                      (model_id, capability, status, created_at, updated_at)
                    values (?, 'VIDEO_GENERATION', 'ENABLED', now(), now())
                    """,
                modelId
            );
        } else {
            jdbc.update("update ai_model set status = 'ENABLED', is_default = true where id = ?", modelId);
        }
        com.antshorttv.support.ModelBillingTestSupport.publish(
            jdbc, modelId, "VIDEO_SECOND", java.math.BigDecimal.valueOf(5), java.math.BigDecimal.ONE
        );
        com.antshorttv.support.ModelBillingTestSupport.publish(
            jdbc, modelId, "CALL", java.math.BigDecimal.ONE, java.math.BigDecimal.ZERO
        );
        return modelId;
    }

    private Long createVideoTask(
        String token,
        Long tenantId,
        Long projectId,
        Long storyboardId,
        Long modelId,
        String prompt
    ) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(videoTaskPayload(storyboardId, modelId, prompt)))
            .andExpect(status().isOk())
            .andReturn();
        Long id = readLong(result, "$.data.id");
        if ("PENDING".equals(JsonPath.read(result.getResponse().getContentAsString(), "$.data.status"))) {
            pollVideoTask(token, tenantId, projectId, id);
        }
        return id;
    }

    private void grantTeamPoints(Long tenantId, int amount) {
        jdbc.update("""
            insert into team_point_account
              (tenant_id, balance, total_granted, total_consumed, created_at, updated_at)
            values (?, ?, ?, 0, now(), now())
            """, tenantId, amount, amount);
    }

    private String videoTaskPayload(Long storyboardId, Long modelId, String prompt) {
        return """
            {
              "storyboardId":%d,
              "modelId":%d,
              "prompt":"%s",
              "firstFrameUrl":"https://cdn.example.com/first-frame.jpg",
              "durationSeconds":5,
              "aspectRatio":"9:16",
              "resolution":"STANDARD",
              "cameraMovement":"PUSH_IN",
              "motionStrength":"MEDIUM"
            }
            """.formatted(storyboardId, modelId, prompt);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"400,true", "403,true", "408,false", "500,false"})
    void rejectedSeedanceSubmissionReleasesPointsWhileUnknownSubmissionStaysForReview(
        int providerStatus, boolean releaseExpected
    ) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/contents/generations/tasks", exchange -> writeJson(exchange,
            providerStatus, "{\"error\":{\"code\":\"InputImageSensitiveContentDetected.PrivacyInformation\","
                + "\"message\":\"input image 'content[1]' may contain real person\"}}"));
        server.start();
        try {
            String mobile = "13800017" + providerStatus;
            String token = registerUser(mobile, "Rejected Video Owner");
            Long tenantId = createTenant(token, "Video rejection team " + providerStatus);
            Long ownerId = userIdByMobile(mobile);
            Long projectId = createProject(token, tenantId, ownerId, "Rejected video", "REJECT_" + providerStatus);
            Long modelId = enableSeedanceMini("http://127.0.0.1:%d/api/v3".formatted(server.getAddress().getPort()));
            Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
            seedStoryboardImageReference(tenantId, projectId, storyboardId, ownerId);
            grantTeamPoints(tenantId, 5);
            java.math.BigDecimal before = jdbc.queryForObject(
                "select balance from team_point_account where tenant_id=?", java.math.BigDecimal.class, tenantId);
            MvcResult created = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                    .header("X-Tenant-Id", tenantId).contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"storyboardId":%d,"modelId":%d,"prompt":"Rejected reference image",
                         "durationSeconds":5,"aspectRatio":"9:16","resolution":"720p"}
                        """.formatted(storyboardId, modelId)))
                .andExpect(status().isOk()).andReturn();
            Long taskId = readLong(created, "$.data.id");
            boolean preparing=providerStatus==400;
            var polled=pollVideoTask(token, tenantId, projectId, taskId)
                .andExpect(jsonPath("$.data.status", is(preparing?"GENERATING":"FAILED")));
            if(preparing) polled.andExpect(jsonPath("$.data.executionPhase",is("AVATAR_PREPARING")))
                .andExpect(jsonPath("$.data.errorMessage").isEmpty());
            else polled.andExpect(jsonPath("$.data.errorMessage", org.hamcrest.Matchers.containsString("图片1（林晚）")))
                .andExpect(jsonPath("$.data.referenceDiagnostics.failedImages[0].imageUrl",is("https://cdn.example/seedance-frame.png")));
            var listed=mockMvc.perform(get("/api/projects/%d/ai-video-tasks".formatted(projectId))
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                    .header("X-Tenant-Id", tenantId).param("storyboardId", storyboardId.toString()))
                .andExpect(status().isOk());
            if(preparing) listed.andExpect(jsonPath("$.data.data[0].errorMessage").isEmpty());
            else listed.andExpect(jsonPath("$.data.data[0].errorMessage", org.hamcrest.Matchers.containsString("图片1（林晚）")))
                .andExpect(jsonPath("$.data.data[0].referenceDiagnostics.failedImages[0].imageUrl",
                    is("https://cdn.example/seedance-frame.png")));
            String settlement = releaseExpected ? "RELEASED" : "SETTLEMENT_REVIEW_REQUIRED";
            assertThat(jdbc.queryForObject("""
                select r.status from ai_point_reservation r join ai_video_task v on v.execution_id=r.execution_id
                 where v.id=?
                """, String.class, taskId)).isEqualTo(settlement);
            assertThat(jdbc.queryForObject("""
                select e.point_settlement_status from ai_execution_task e join ai_video_task v on v.execution_id=e.id
                 where v.id=?
                """, String.class, taskId)).isEqualTo(settlement);
            java.math.BigDecimal reserved = jdbc.queryForObject(
                "select reserved_balance from team_point_account where tenant_id=?", java.math.BigDecimal.class, tenantId);
            java.math.BigDecimal after = jdbc.queryForObject(
                "select balance from team_point_account where tenant_id=?", java.math.BigDecimal.class, tenantId);
            if (releaseExpected) {
                assertThat(reserved).isZero();
                assertThat(after).isEqualByComparingTo(before);
                aiVideoTaskService.pollDueTasks();
                assertThat(jdbc.queryForObject("""
                    select count(*) from point_ledger l join ai_video_task v on v.execution_id=l.execution_id
                     where v.id=? and l.entry_type='RELEASE'
                    """, Integer.class, taskId)).isEqualTo(1);
            } else {
                assertThat(reserved).isPositive();
                assertThat(after.add(reserved)).isEqualByComparingTo(before);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void cancelsSeedanceTaskRemotelyAndKeepsRepeatedCancellationIdempotent() throws Exception {
        AtomicInteger deletes = new AtomicInteger();
        AtomicInteger queries = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/v3/contents/generations/tasks", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                writeJson(exchange, 200, "{\"id\":\"ark-cancel-task\",\"status\":\"queued\"}");
            } else if ("DELETE".equals(exchange.getRequestMethod())) {
                deletes.incrementAndGet();
                writeJson(exchange, 200, "{\"Result\":{}}");
            } else {
                queries.incrementAndGet();
                writeJson(exchange, 200, "{\"id\":\"ark-cancel-task\",\"status\":\"running\"}");
            }
        });
        server.start();
        try {
            String token = registerUser("13800016022", "Seedance Cancel Owner");
            Long tenantId = createTenant(token, "Seedance 取消团队");
            Long ownerId = userIdByMobile("13800016022");
            Long projectId = createProject(token, tenantId, ownerId, "Seedance 取消项目", "SEEDANCE_CANCEL");
            Long modelId = enableSeedanceMini("http://127.0.0.1:%d/api/v3".formatted(server.getAddress().getPort()));
            Long storyboardId = createStoryboard(tenantId, projectId, ownerId);
            seedStoryboardImageReference(tenantId, projectId, storyboardId, ownerId);
            grantTeamPoints(tenantId, 5);
            MvcResult createResult = mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(projectId))
                    .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                    .header("X-Tenant-Id", tenantId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"storyboardId":%d,"modelId":%d,"prompt":"Seedance 取消",
                         "durationSeconds":5,"aspectRatio":"9:16","resolution":"720p"}
                        """.formatted(storyboardId, modelId)))
                .andExpect(status().isOk())
                .andReturn();
            Long taskId = readLong(createResult, "$.data.id");
            pollVideoTask(token, tenantId, projectId, taskId)
                .andExpect(jsonPath("$.data.status", is("GENERATING")));

            for (int attempt = 0; attempt < 2; attempt++) {
                mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/cancel".formatted(projectId, taskId))
                        .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                        .header("X-Tenant-Id", tenantId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status", is("CANCELED")));
            }
            aiVideoTaskService.pollDueTasks();

            assertThat(deletes.get()).isEqualTo(1);
            assertThat(queries.get()).isZero();
            assertThat(jdbc.queryForObject(
                "select status from ai_point_reservation where execution_id = (select execution_id from ai_video_task where id = ?)",
                String.class, taskId)).isEqualTo("SETTLEMENT_REVIEW_REQUIRED");
            assertThat(jdbc.queryForObject("select reserved_points - settled_points - released_points from ai_point_reservation where execution_id = (select execution_id from ai_video_task where id = ?)",
                java.math.BigDecimal.class, taskId)).isPositive();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void recoversRealPersonRejectionFromFrozenImagesOnceAndCreatesOneBilledChild() throws Exception {
        var json=new com.fasterxml.jackson.databind.ObjectMapper();
        AtomicInteger submissions=new AtomicInteger();
        var requests=new java.util.ArrayList<com.fasterxml.jackson.databind.JsonNode>();
        HttpServer server=HttpServer.create(new InetSocketAddress(0),0);
        server.createContext("/api/v3/contents/generations/tasks",exchange -> {
            if("POST".equals(exchange.getRequestMethod())) {
                requests.add(json.readTree(exchange.getRequestBody()));
                if(submissions.incrementAndGet()==1) writeJson(exchange,400,"{\"error\":{\"code\":\"InputImageSensitiveContentDetected\",\"message\":\"The image may contain real person.\"}}");
                else writeJson(exchange,200,"{\"id\":\"recovered-video\",\"status\":\"queued\"}");
            } else writeJson(exchange,200,"{\"id\":\"recovered-video\",\"status\":\"failed\",\"error\":{\"message\":\"The image may contain realperson.\"}}");
        });
        server.start();
        try {
            String token=registerUser("13800016071","Avatar Recovery Owner");
            Long tenant=createTenant(token,"自动素材恢复团队");Long owner=userIdByMobile("13800016071");
            Long project=createProject(token,tenant,owner,"自动素材恢复项目","AVATAR_RECOVERY");
            Long model=enableSeedanceMini("http://127.0.0.1:%d/api/v3".formatted(server.getAddress().getPort()));
            Long storyboard=createStoryboard(tenant,project,owner);
            long recoveryVariant = seedStoryboardImageReference(tenant,project,storyboard,owner);grantTeamPoints(tenant,20);
            jdbc.update("update storyboard set prompt_document_json=? where id=?", """
                {"version":3,"nodes":[
                  {"type":"text","text":"Frozen recovery action"},
                  {"type":"mention","mediaType":"IMAGE","sourceType":"ASSET_VISUAL_VARIANT",
                   "sourceId":%d,"assetType":"CHARACTER","assetId":1,"variantId":%d,"displayName":"林晚"},
                  {"type":"duration","shotId":"recovery-shot","seconds":2.5},
                  {"type":"dialogue","shotId":"recovery-shot","kind":"NARRATION","text":"Frozen recovery narration"}
                ]}
                """.formatted(recoveryVariant, recoveryVariant), storyboard);
            when(avatarAssets.configured()).thenReturn(true);
            when(avatarAssets.prepareImage(org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),any(),any(),any(),any()))
                .thenReturn(new com.antshorttv.avatar.ArkAssetPool.PreparedAsset(null,"asset-recovered","Processing"))
                .thenReturn(new com.antshorttv.avatar.ArkAssetPool.PreparedAsset(null,"asset-recovered","Active"));
            var created=mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(project))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id",tenant)
                .contentType(MediaType.APPLICATION_JSON).content("{\"storyboardId\":%d,\"modelId\":%d,\"prompt\":\"冻结的提示词\",\"durationSeconds\":5,\"aspectRatio\":\"9:16\",\"resolution\":\"720p\"}".formatted(storyboard,model)))
                .andExpect(status().isOk()).andReturn();
            Long source=readLong(created,"$.data.id");
            String frozen=jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?",String.class,source);
            assertThat(frozen).contains("recovery-shot", "Frozen recovery narration", "2.5");
            jdbc.update("update storyboard set prompt_document_json=? where id=?", """
                {"version":3,"nodes":[{"type":"text","text":"Changed after submission"}]}
                """, storyboard);
            pollVideoTask(token,tenant,project,source).andExpect(jsonPath("$.data.status",is("GENERATING"))).andExpect(jsonPath("$.data.executionPhase",is("AVATAR_PREPARING")));
            long recovery=jdbc.queryForObject("select id from seedance_avatar_recovery where source_task_id=?",Long.class,source);
            mockMvc.perform(get("/api/projects/%d/ai-video-tasks/%d/avatar-recovery".formatted(project,source))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id",tenant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.sourceTaskId",is(source.intValue())));
            jdbc.update("update ai_image_result set image_url='https://example.com/replaced-after-failure.png' where tenant_id=? and project_id=?",tenant,project);
            avatarRecovery.process(recovery);
            assertThat(jdbc.queryForObject("select retry_task_id from seedance_avatar_recovery where id=?",Long.class,recovery)).isNull();
            avatarRecovery.process(recovery);avatarRecovery.process(recovery);
            Long child=jdbc.queryForObject("select retry_task_id from seedance_avatar_recovery where id=?",Long.class,recovery);
            assertThat(child).withFailMessage("Recovery row: %s",jdbc.queryForMap("select * from seedance_avatar_recovery where id=?",recovery)).isNotNull().isNotEqualTo(source);
            assertThat(jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?",String.class,source)).isEqualTo(frozen);
            String prepared=jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?",String.class,child);
            assertThat(prepared).contains("asset-recovered").doesNotContain("replaced-after-failure");
            assertThat(json.readTree(prepared).path("compiledPrompt")).isEqualTo(json.readTree(frozen).path("compiledPrompt"));
            assertThat(prepared).contains("recovery-shot", "Frozen recovery narration", "2.5")
                .doesNotContain("Changed after submission");
            avatarRecovery.process(recovery);
            assertThat(jdbc.queryForObject("select count(*) from ai_video_task where avatar_recovery_source_task_id=?",Long.class,source)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from ai_point_reservation where execution_id in (select execution_id from ai_video_task where id in (?,?))",Long.class,source,child)).isEqualTo(2);
            mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/regenerate".formatted(project,source))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id",tenant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id",is(child.intValue())));
            pollVideoTask(token,tenant,project,child).andExpect(jsonPath("$.data.status",is("GENERATING")));
            assertThat(requests.get(1).path("content").toString()).contains("asset://asset-recovered");
            jdbc.update("update ai_video_task set next_poll_at=now() where id=?",child);
            pollVideoTask(token,tenant,project,child).andExpect(jsonPath("$.data.status",is("FAILED")));
            assertThat(jdbc.queryForObject("select count(*) from seedance_avatar_recovery where tenant_id=?",Long.class,tenant)).isEqualTo(1);
            var manual=mockMvc.perform(post("/api/projects/%d/ai-video-tasks/%d/regenerate".formatted(project,source))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id",tenant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status",is("PENDING"))).andReturn();
            assertThat(readLong(manual,"$.data.id")).isNotEqualTo(source).isNotEqualTo(child);

        } finally {server.stop(0);}
    }

    @Test
    void startsRecoveryWhenSeedanceAsynchronouslyRejectsTheOriginalVideo() throws Exception {
        HttpServer server=HttpServer.create(new InetSocketAddress(0),0);
        server.createContext("/api/v3/contents/generations/tasks",exchange -> {
            if("POST".equals(exchange.getRequestMethod()))writeJson(exchange,200,"{\"id\":\"async-original\",\"status\":\"queued\"}");
            else writeJson(exchange,200,"{\"id\":\"async-original\",\"status\":\"failed\",\"error\":{\"code\":\"InputImageSensitiveContentDetected\",\"message\":\"The image may contain real person.\"}}");
        });
        server.start();
        try {
            String token=registerUser("13800016072","Async Avatar Owner");Long tenant=createTenant(token,"异步素材团队");Long owner=userIdByMobile("13800016072");
            Long project=createProject(token,tenant,owner,"异步恢复项目","ASYNC_AVATAR_RECOVERY");Long storyboard=createStoryboard(tenant,project,owner);
            Long model=enableSeedanceMini("http://127.0.0.1:%d/api/v3".formatted(server.getAddress().getPort()));
            seedStoryboardImageReference(tenant,project,storyboard,owner);grantTeamPoints(tenant,20);
            var created=mockMvc.perform(post("/api/projects/%d/ai-video-tasks".formatted(project))
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token)).header("X-Tenant-Id",tenant)
                .contentType(MediaType.APPLICATION_JSON).content("{\"storyboardId\":%d,\"modelId\":%d,\"prompt\":\"异步拒绝\",\"durationSeconds\":5,\"aspectRatio\":\"9:16\",\"resolution\":\"720p\"}".formatted(storyboard,model)))
                .andExpect(status().isOk()).andReturn();
            Long source=readLong(created,"$.data.id");
            pollVideoTask(token,tenant,project,source).andExpect(jsonPath("$.data.status",is("GENERATING")));
            jdbc.update("update ai_video_task set next_poll_at=now() where id=?",source);
            pollVideoTask(token,tenant,project,source).andExpect(jsonPath("$.data.status",is("GENERATING"))).andExpect(jsonPath("$.data.executionPhase",is("AVATAR_PREPARING")));
            assertThat(jdbc.queryForObject("select count(*) from seedance_avatar_recovery where source_task_id=?",Long.class,source)).isEqualTo(1);
        } finally {server.stop(0);}
    }

    private Long enableSeedanceMini() {
        return enableSeedanceMini("mock://seedance");
    }

    private Long enableSeedanceMini(String baseUrl) {
        Long providerId = jdbc.queryForObject(
            "select id from ai_provider where code = 'VOLCENGINE_ARK'", Long.class);
        jdbc.update("update ai_provider set status = 'ENABLED' where id = ?", providerId);
        jdbc.update("""
            update ai_provider_config
               set api_key_cipher = ?, base_url = ?, status = 'ENABLED'
             where provider_id = ?
            """, aiSecretCodec.encrypt("ark-test-key"), baseUrl, providerId);
        Long modelId = jdbc.queryForObject(
            "select id from ai_model where code = 'SEEDANCE_2_0_MINI'", Long.class);
        jdbc.update("""
            update ai_model
               set model_code = 'ep-test-mini', status = 'ENABLED', is_default = true
             where id = ?
            """, modelId);
        jdbc.update("""
            update ai_model_capability set status = 'ENABLED'
             where model_id = ? and capability = 'VIDEO_GENERATION'
            """, modelId);
        com.antshorttv.support.ModelBillingTestSupport.publish(
            jdbc, modelId, "OUTPUT_TOKEN", java.math.BigDecimal.valueOf(1000000), java.math.BigDecimal.ONE);
        com.antshorttv.support.ModelBillingTestSupport.publish(
            jdbc, modelId, "CALL", java.math.BigDecimal.ONE, java.math.BigDecimal.ZERO);
        return modelId;
    }

    private long seedStoryboardImageReference(
        Long tenantId,
        Long projectId,
        Long storyboardId,
        Long createdBy
    ) {
        jdbc.update("""
            insert into ai_image_result
              (tenant_id, project_id, task_id, target_type, target_id, image_url,
               storage_path, mime_type, width, height, file_size, is_selected, status,
               created_at, updated_at)
            values (?, ?, 1, 'VISUAL_VARIANT', 1, 'https://cdn.example/seedance-frame.png',
                    null, 'image/png', 720, 1280, 1000, true, 'ACTIVE', now(), now())
            """, tenantId, projectId);
        Long resultId = jdbc.queryForObject("select max(id) from ai_image_result", Long.class);
        jdbc.update("""
            insert into asset_visual_variant
              (tenant_id, project_id, asset_type, asset_id, name, source_type,
               generation_status, current_image_result_id, current_image_url, is_primary,
               created_by, created_at, updated_at)
            values (?, ?, 'CHARACTER', 1, '林晚', 'USER', 'SUCCEEDED', ?,
                    'https://cdn.example/seedance-frame.png', false, ?, now(), now())
            """, tenantId, projectId, resultId, createdBy);
        Long variantId = jdbc.queryForObject("select max(id) from asset_visual_variant", Long.class);
        jdbc.update("""
            update storyboard
               set prompt_document_json = ?, video_prompt = '首帧使用林晚完成广告'
             where id = ?
            """, """
            {"version":2,"nodes":[
              {"type":"text","text":"首帧使用"},
              {"type":"mention","mediaType":"IMAGE","sourceType":"ASSET_VISUAL_VARIANT",
               "sourceId":%d,"assetType":"CHARACTER","assetId":1,"variantId":%d,"displayName":"林晚"},
              {"type":"text","text":"完成广告"}
            ]}
            """.formatted(variantId, variantId), storyboardId);
        return variantId;
    }

    private String registerUser(String mobile, String nickname) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"mobile":"%s","verificationCode":"%s","nickname":"%s","password":"Password123"}
                    """.formatted(mobile, registrationVerificationCode(mockMvc, mobile), nickname)))
            .andExpect(status().isOk())
            .andReturn();
        return com.antshorttv.support.SessionTestSupport.sessionCredential(result);
    }

    private Long createTenant(String token, String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/tenants")
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s","type":"STUDIO","description":"视频生成测试"}
                    """.formatted(name)))
            .andExpect(status().isOk())
            .andReturn();
        return readLong(result, "$.data.id");
    }

    private Long createProject(String token, Long tenantId, Long ownerId, String name, String code) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/projects")
                .with(com.antshorttv.support.SessionTestSupport.authenticated(token))
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s","code":"%s","description":"视频生成项目","ownerId":%d}
                    """.formatted(name, code, ownerId)))
            .andExpect(status().isOk())
            .andReturn();
        return readLong(result, "$.data.id");
    }

    private Long userIdByMobile(String mobile) {
        UserEntity user = userMapper.selectByMobile(mobile);
        return user.getId();
    }

    private Long readLong(MvcResult result, String path) throws Exception {
        Number value = JsonPath.read(result.getResponse().getContentAsString(), path);
        return value.longValue();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private void handleVideoServerRequest(HttpExchange exchange, AtomicInteger callCount) throws java.io.IOException {
        callCount.incrementAndGet();
        byte[] body = """
            {"externalTaskId":"server-task-1","status":"ACCEPTED"}
            """.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream outputStream = exchange.getResponseBody()) {
            outputStream.write(body);
        }
    }
}
