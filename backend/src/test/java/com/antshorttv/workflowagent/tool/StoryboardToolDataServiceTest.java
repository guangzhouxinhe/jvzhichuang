package com.antshorttv.workflowagent.tool;

import com.antshorttv.workflowagent.run.WorkflowAgentSkillSnapshot;
import com.antshorttv.workflowagent.skill.StoryboardPromptLayout;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.antshorttv.script.StoryboardPromptCompiler;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class StoryboardToolDataServiceTest {
    @Autowired private StoryboardToolDataService service;
    @Autowired private ScreenplayToolDataService screenplay;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private EpisodeSourceSegmenter segmenter;
    @Autowired private org.springframework.transaction.PlatformTransactionManager transactions;
    @Autowired private StoryboardPromptCompiler promptCompiler;
    @Autowired private com.antshorttv.video.CharacterVoiceVideoReferences voiceReferences;
    @Autowired private com.antshorttv.video.AiVideoTaskService videoTasks;
    @Autowired private WorkflowToolRegistry tools;
    @Autowired private com.antshorttv.workflowagent.run.WorkflowAgentRunRepository runs;
    @Autowired private com.antshorttv.workflowagent.agent.WorkflowAgentService agents;
    @Autowired private com.antshorttv.workflowagent.skill.WorkflowSkillService skills;
    @org.springframework.boot.test.mock.mockito.SpyBean
    private com.antshorttv.rbac.ProjectPermissionGuard projectPermissions;
    @org.springframework.boot.test.mock.mockito.SpyBean
    private com.antshorttv.storage.ObjectStorageService objectStorage;

    @org.springframework.boot.test.mock.mockito.SpyBean
    private com.antshorttv.script.StoryboardAssetReferenceRepository referenceRepository;

    private long tenantId;
    private long projectId;
    private long scriptId;
    private long episodeId;
    private long userId;
    private final String source = "开场\nSerena: No...\n结束";

    @BeforeEach
    void setUp() {
        tenantId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000) + 50_000;
        projectId = tenantId + 1;
        userId = tenantId + 2;
        jdbc.update("""
            insert into project
              (id, tenant_id, name, code, owner_id, status, visual_style, created_by, created_at, updated_at)
            values (?, ?, 'Storyboard Project', ?, ?, 'ACTIVE', '现代都市通用', ?, now(), now())
            """, projectId, tenantId, "SB_" + tenantId, userId, userId);
        jdbc.update("""
            insert into script
              (tenant_id, project_id, title, source_type, content, status, created_by, created_at, updated_at)
            values (?, ?, 'Storyboard Script', 'MANUAL_EDIT', ?, 'DRAFT', ?, now(), now())
            """, tenantId, projectId, source, userId);
        scriptId = jdbc.queryForObject("select id from script where project_id = ?", Long.class, projectId);
        jdbc.update("""
            insert into script_episode
              (tenant_id, project_id, script_id, stable_key, episode_no, title, content,
               content_fingerprint, reconciliation_status, status, created_at, updated_at)
            values (?, ?, ?, 'episode-1', 1, 'Episode 1', ?, 'fp-1', 'MATCHED', 'ACTIVE', now(), now())
            """, tenantId, projectId, scriptId, source);
        episodeId = jdbc.queryForObject(
            "select id from script_episode where project_id = ?", Long.class, projectId);
        jdbc.update("""
            insert into storyboard
              (tenant_id, project_id, script_id, episode_id, episode_no, shot_no, storyboard_no,
               visual_description, status, created_by, created_at, updated_at)
            values (?, ?, ?, ?, 1, 1, 1, 'old storyboard', 'CONFIRMED', ?, now(), now())
            """, tenantId, projectId, scriptId, episodeId, userId);
    }

    @Test
    void freshStoryboardsDoNotRetireReferencesForNewIds() throws Exception {
        JsonNode saved = service.saveEpisodeStoryboards(context(), validPayload());
        assertThat(saved.path("storyboardCount").asInt()).isGreaterThan(0);
        new WorkflowToolSchemaValidator().validate(new ScreenplayToolConfiguration()
            .saveEpisodeStoryboardsTool(null, json).outputSchema(), saved);
        org.mockito.Mockito.verify(referenceRepository, org.mockito.Mockito.never()).replace(
            org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
            org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any());
    }

    @Test
    void openingReferenceBlockDoesNotReachSavedSourceOrVideoPrompt() throws Exception {
        String text = "故事梗概：\n姐姐雨夜逃离旧屋。\n人物小传：\nSerena：古堡继承人。\n第一集\n"
            + "▲Serena推开门。\nSerena：别动。\n▲门在身后关上。";
        insertCharacter("Serena", "serena");
        jdbc.update("update script_episode set content = ? where id = ?", text, episodeId);
        ToolExecutionContext run = context();
        run.runState().put(ScreenplayToolDataService.STORYBOARD_SOURCE_ONLY, true);
        screenplay.readCurrentEpisode(run);
        JsonNode payload = validPayload();
        ((ObjectNode) payload.path("storyboards").get(0)).put("sourceTo", "S0008");

        long id = service.saveEpisodeStoryboards(run, payload).path("storyboardIds").get(0).asLong();
        var saved = jdbc.queryForMap("select shot_plan_json, video_prompt, dialogue from storyboard where id = ?", id);
        assertThat(json.readTree(saved.get("shot_plan_json").toString()).path("sourceText").asText())
            .isEqualTo("▲Serena推开门。\nSerena：别动。\n▲门在身后关上。");
        assertThat(saved.get("video_prompt").toString()).contains("别动。").doesNotContain("继承人", "逃离旧屋");
        assertThat(saved.get("dialogue").toString()).contains("别动。").doesNotContain("继承人");
    }

    @Test
    void rejectsUnknownVideoFrameWithoutReplacingExistingStoryboards() throws Exception {
        JsonNode payload = validPayload();
        ((ObjectNode) payload.path("storyboards").get(0)).putArray("videoFrameIds").add(999999999L);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload)).hasMessageContaining("视频帧不存在");
        assertThat(jdbc.queryForObject("select visual_description from storyboard where episode_id=? and deleted_at is null",
            String.class, episodeId)).isEqualTo("old storyboard");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"2,false", "2,true", "3,false", "3,true"})
    void materialOverwriteDoesNotAuthorizeDiscardingManualPromptEdits(int version, boolean overwrite) throws Exception {
        String nodes = version == 2
            ? "[{\"type\":\"text\",\"text\":\"Manually revised prompt\"}]"
            : "[{\"type\":\"duration\",\"shotId\":\"manual\",\"seconds\":2.5}]";
        String document = "{\"version\":" + version + ",\"manuallyEdited\":true,\"nodes\":" + nodes + "}";
        jdbc.update("update storyboard set prompt_document_json=? where episode_id=?", document, episodeId);
        JsonNode payload = validPayload();
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(overwrite), payload))
            .hasMessageContaining("人工编辑");
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where episode_id=? and deleted_at is null",
            String.class, episodeId)).isEqualTo(document);
        assertThat(jdbc.queryForObject("select count(*) from storyboard where episode_id=?", Integer.class, episodeId)).isEqualTo(1);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"{", "", "null", "[]", "{}"})
    void malformedExistingDocumentCannotBeOverwrittenByReparse(String document) throws Exception {
        jdbc.update("update storyboard set prompt_document_json=? where episode_id=?", document, episodeId);
        JsonNode payload = validPayload();
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload))
            .hasMessageContaining("无法读取");
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where episode_id=? and deleted_at is null",
            String.class, episodeId)).isEqualTo(document);
    }

    @Test
    void explicitPromptOverwriteReplacesManualBoardAndBuildsFreshTags() throws Exception {
        JsonNode first = service.saveEpisodeStoryboards(context(), validPayload());
        long oldId = first.path("storyboardIds").get(0).asLong();
        jdbc.update("update storyboard set prompt_document_json=?,video_prompt='Manual prompt' where id=?",
            "{\"version\":3,\"manuallyEdited\":true,\"nodes\":[{\"type\":\"text\",\"text\":\"Manual prompt\"}]}", oldId);
        var overwrite = context();
        overwrite.runState().put("overwritePrompts", true);
        JsonNode result = service.saveEpisodeStoryboards(overwrite, validPayload());
        long newId = result.path("storyboardIds").get(0).asLong();
        assertThat(newId).isNotEqualTo(oldId);
        assertThat(result.path("preservedStoryboardCount").asInt()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from storyboard where id=? and deleted_at is not null", Integer.class, oldId)).isEqualTo(1);
        String document = jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, newId);
        assertThat(document).contains("\"duration\"", "\"dialogue\"").doesNotContain("Manual prompt", "\"manuallyEdited\":true");
    }

    @Test
    void explicitPromptOverwriteRefreshesTheSameVideoBackedStoryboard() throws Exception {
        long id = service.saveEpisodeStoryboards(context(), validPayload()).path("storyboardIds").get(0).asLong();
        long videoId = addActiveVideo(id);
        jdbc.update("update storyboard set current_video_result_id=?, current_video_url='/existing.mp4', video_prompt='Old prompt' where id=?",
            videoId, id);
        var overwrite = context();
        overwrite.runState().put("overwritePrompts", true);
        JsonNode payload = validPayload();
        ((ObjectNode) payload.path("storyboards").get(0).path("shots").get(0)).put("action", "固定镜头拍摄安静的开场");
        long sceneId = insertScene("走廊", "走廊");
        ((ArrayNode) payload.path("storyboards").get(0).path("usedAssetKeys").path("scenes")).add("s_" + sceneId);

        JsonNode result = service.saveEpisodeStoryboards(overwrite, payload);

        assertThat(result.path("storyboardIds").get(0).asLong()).isEqualTo(id);
        assertThat(jdbc.queryForObject("select current_video_result_id from storyboard where id=? and deleted_at is null",
            Long.class, id)).isEqualTo(videoId);
        assertThat(jdbc.queryForObject("select current_video_url from storyboard where id=?", String.class, id)).isEqualTo("/existing.mp4");
        assertThat(jdbc.queryForObject("select video_prompt from storyboard where id=?", String.class, id)).contains("安静的开场");
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, id)).contains("安静的开场");
        assertThat(jdbc.queryForObject("select asset_id from storyboard_asset_reference where storyboard_id=? and retired_at is null",
            Long.class, id)).isEqualTo(sceneId);
        assertThat(jdbc.queryForObject("select storyboard_id from ai_video_result where id=? and status='ACTIVE'",
            Long.class, videoId)).isEqualTo(id);
        assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, 700L)).isTrue();
    }

    @Test
    void historyWithoutSelectedVideoRejectsChangedSourceBoundaryWithoutReplacingAnyStoryboard() throws Exception {
        var original = validPayload();
        ArrayNode boards = (ArrayNode) original.path("storyboards");
        ObjectNode first = (ObjectNode) boards.get(0);
        ObjectNode second = first.deepCopy();
        first.put("sourceTo", "S0002");
        second.put("storyboardNo", 2);
        boards.add(second);
        var saved = service.saveEpisodeStoryboards(context(), original);
        long firstId = saved.path("storyboardIds").get(0).asLong();
        long secondId = saved.path("storyboardIds").get(1).asLong();
        long videoId = addActiveVideo(firstId);
        var overwrite = context();
        overwrite.runState().put("overwritePrompts", true);

        assertThatThrownBy(() -> service.saveEpisodeStoryboards(overwrite, validPayload())).hasMessageContaining("来源范围");

        assertThat(jdbc.queryForList("select id from storyboard where episode_id=? and deleted_at is null order by storyboard_no",
            Long.class, episodeId)).containsExactly(firstId, secondId);
        assertThat(jdbc.queryForObject("select storyboard_id from ai_video_result where id=? and status='ACTIVE'",
            Long.class, videoId)).isEqualTo(firstId);
        assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, 700L)).isTrue();
    }

    private long addActiveVideo(long storyboardId) {
        jdbc.update("""
            insert into ai_video_task
              (tenant_id,project_id,storyboard_id,provider_code,model,prompt,duration_seconds,aspect_ratio,status,created_by,created_at,updated_at)
            values (?,?,?,'test','test','prompt',4,'16:9','SUCCEEDED',?,now(),now())
            """, tenantId, projectId, storyboardId, userId);
        long taskId = jdbc.queryForObject("select id from ai_video_task where storyboard_id=?", Long.class, storyboardId);
        jdbc.update("""
            insert into ai_video_result (tenant_id,project_id,storyboard_id,task_id,video_url,storage_path,is_selected,status,created_at,updated_at)
            values (?,?,?,?,'/existing.mp4','existing.mp4',false,'ACTIVE',now(),now())
            """, tenantId, projectId, storyboardId, taskId);
        return jdbc.queryForObject("select id from ai_video_result where task_id=?", Long.class, taskId);
    }

    @Test
    void reparsingPreservesManualBoardIdentityAndTracksItWithoutChangingOriginalRun() throws Exception {
        service.saveEpisodeStoryboards(context(), validPayload());
        Long board = jdbc.queryForObject("select id from storyboard where episode_id=? and deleted_at is null", Long.class, episodeId);
        ObjectNode manual = (ObjectNode) json.readTree(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, board));
        manual.put("manuallyEdited", true);
        String original = json.writeValueAsString(manual);
        jdbc.update("update storyboard set prompt_document_json=?,video_prompt='User edited prompt' where id=?", original, board);
        var old = context();
        var next = new ToolExecutionContext(tenantId, userId, projectId, episodeId, scriptId,
            500L, null, 701L, 800L, 900L, 1, old.permissions(), old.deadline(), old.runState());
        service.requireReparseAllowed(tenantId, projectId, episodeId);
        assertThat(service.protectedSourceRanges(tenantId, projectId, episodeId))
            .containsExactly(java.util.Map.of("sourceFrom", "S0001", "sourceTo", "S0003"));
        JsonNode result = service.saveEpisodeStoryboards(next, validPayload());
        assertThat(result.path("storyboardIds").get(0).asLong()).isEqualTo(board);
        assertThat(result.path("preservedStoryboardCount").asInt()).isEqualTo(1);
        new WorkflowToolSchemaValidator().validate(new ScreenplayToolConfiguration()
            .saveEpisodeStoryboardsTool(null, json).outputSchema(), result);
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, board)).isEqualTo(original);
        assertThat(jdbc.queryForObject("select video_prompt from storyboard where id=?", String.class, board)).isEqualTo("User edited prompt");
        assertThat(jdbc.queryForObject("select generated_by_run_id from storyboard where id=?", Long.class, board)).isEqualTo(700L);
        assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, 701L)).isTrue();
        service.annotateRunDiagnostics(tenantId, projectId, episodeId, 701L, 1, 0);
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, board)).isEqualTo(original);
        String oldPlan = jdbc.queryForObject("select shot_plan_json from storyboard where id=?", String.class, board);
        ObjectNode changedRange = (ObjectNode) json.readTree(oldPlan);
        changedRange.put("sourceTo", "S0002");
        jdbc.update("update storyboard set shot_plan_json=? where id=?", json.writeValueAsString(changedRange), board);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(next, validPayload())).hasMessageContaining("来源范围");
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=? and deleted_at is null", String.class, board)).isEqualTo(original);
        jdbc.update("update storyboard set shot_plan_json=? where id=?", oldPlan, board);
        jdbc.update("update script_episode set content_fingerprint='changed' where id=?", episodeId);
        assertThatThrownBy(() -> service.requireReparseAllowed(tenantId, projectId, episodeId)).hasMessageContaining("原文已变化");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 1})
    void reparsesUneditedBoardWhileKeepingManualBoardInTheSameEpisode(int deletedMember) throws Exception {
        JsonNode payload = validPayload();
        ArrayNode boards = (ArrayNode) payload.path("storyboards");
        ObjectNode first = (ObjectNode) boards.get(0);
        ObjectNode second = first.deepCopy();
        first.put("sourceTo", "S0002");
        second.put("storyboardNo", 2);
        boards.add(second);
        service.saveEpisodeStoryboards(context(), payload);
        var oldIds = jdbc.queryForList("select id from storyboard where episode_id=? and deleted_at is null order by storyboard_no", Long.class, episodeId);
        String oldDocument = jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, oldIds.get(0));
        ObjectNode manual = (ObjectNode) json.readTree(oldDocument);
        manual.put("manuallyEdited", true);
        String retained = json.writeValueAsString(manual);
        jdbc.update("update storyboard set prompt_document_json=? where id=?", retained, oldIds.get(0));
        var old = context();
        var next = new ToolExecutionContext(tenantId, userId, projectId, episodeId, scriptId,
            500L, null, 701L, 800L, 900L, 1, old.permissions(), old.deadline(), old.runState());
        JsonNode saved = service.saveEpisodeStoryboards(next, payload);
        assertThat(saved.path("preservedStoryboardCount").asInt()).isEqualTo(1);
        assertThat(saved.path("storyboardIds").get(0).asLong()).isEqualTo(oldIds.get(0));
        assertThat(saved.path("storyboardIds").get(1).asLong()).isNotEqualTo(oldIds.get(1));
        assertThat(jdbc.queryForObject("select count(*) from storyboard where id=? and deleted_at is not null", Integer.class, oldIds.get(1))).isEqualTo(1);
        assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, 701L)).isTrue();
        assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, 700L)).isFalse();
        service.annotateRunDiagnostics(tenantId, projectId, episodeId, 701L, 2, 1);
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, oldIds.get(0))).isEqualTo(retained);
        JsonNode repeated = service.saveEpisodeStoryboards(next, payload);
        assertThat(repeated.path("storyboardIds").get(0).asLong()).isEqualTo(oldIds.get(0));
        assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, 701L)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from storyboard_run_member where tenant_id=? and run_id=701", Integer.class, tenantId)).isEqualTo(2);
        jdbc.update("update storyboard set deleted_at=now() where id=?", repeated.path("storyboardIds").get(deletedMember).asLong());
        assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, 701L)).isFalse();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void reparseWaitsForConcurrentManualCommitAndPreservesLatestDocument(boolean sourceChanged) throws Exception {
        JsonNode payload = validPayload();
        Long board = service.saveEpisodeStoryboards(context(), payload).path("storyboardIds").get(0).asLong();
        service.requireReparseAllowed(tenantId, projectId, episodeId);
        assertThat(service.protectedSourceRanges(tenantId, projectId, episodeId)).isEmpty();
        ObjectNode manual = (ObjectNode) json.readTree(jdbc.queryForObject(
            "select prompt_document_json from storyboard where id=?", String.class, board));
        manual.put("manuallyEdited", true);
        String latestDocument = json.writeValueAsString(manual);
        var old = context();
        var next = new ToolExecutionContext(tenantId, userId, projectId, episodeId, scriptId,
            500L, null, 701L, 800L, 900L, 1, old.permissions(), old.deadline(), old.runState());
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        var started = new java.util.concurrent.CountDownLatch(1);
        var pending = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<JsonNode>>();
        try {
            new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("select id from script_episode where id=? for update", Long.class, episodeId);
                jdbc.update("update storyboard set prompt_document_json=?,video_prompt='Concurrent manual edit' where id=?",
                    latestDocument, board);
                if (sourceChanged) jdbc.update("update script_episode set content_fingerprint='concurrent-change' where id=?", episodeId);
                pending.set(executor.submit(() -> {
                    started.countDown();
                    return service.saveEpisodeStoryboards(next, payload);
                }));
                try {
                    assertThat(started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                    assertThatThrownBy(() -> pending.get().get(250, java.util.concurrent.TimeUnit.MILLISECONDS))
                        .isInstanceOf(java.util.concurrent.TimeoutException.class);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(error);
                }
            });
            if (sourceChanged) {
                assertThatThrownBy(() -> pending.get().get(10, java.util.concurrent.TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class)
                    .hasCauseInstanceOf(WorkflowToolValidationException.class)
                    .hasMessageContaining("当前剧集内容已变化");
            } else {
                JsonNode saved = pending.get().get(10, java.util.concurrent.TimeUnit.SECONDS);
                assertThat(saved.path("storyboardIds").get(0).asLong()).isEqualTo(board);
                assertThat(saved.path("preservedStoryboardCount").asInt()).isEqualTo(1);
            }
            assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, board))
                .isEqualTo(latestDocument);
            assertThat(jdbc.queryForObject("select video_prompt from storyboard where id=?", String.class, board))
                .isEqualTo("Concurrent manual edit");
            assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, 701L)).isEqualTo(!sourceChanged);
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void failedMixedReparseRollsBackRetirementAndPreservedMembership() throws Exception {
        JsonNode payload = validPayload();
        ArrayNode boards = (ArrayNode) payload.path("storyboards");
        ObjectNode first = (ObjectNode) boards.get(0);
        ObjectNode second = first.deepCopy();
        first.put("sourceTo", "S0002");
        second.put("storyboardNo", 2);
        boards.add(second);
        service.saveEpisodeStoryboards(context(), payload);
        var oldIds = jdbc.queryForList("select id from storyboard where episode_id=? and deleted_at is null order by storyboard_no", Long.class, episodeId);
        ObjectNode manual = (ObjectNode) json.readTree(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, oldIds.get(0)));
        manual.put("manuallyEdited", true);
        String retained = json.writeValueAsString(manual);
        jdbc.update("update storyboard set prompt_document_json=? where id=?", retained, oldIds.get(0));
        var old = context();
        var next = new ToolExecutionContext(tenantId, userId, projectId, episodeId, scriptId,
            500L, null, 701L, 800L, 900L, 1, old.permissions(), old.deadline(), old.runState());
        String constraint = "reject_reparse_" + tenantId;
        jdbc.execute("alter table storyboard add constraint " + constraint
            + " check (tenant_id <> " + tenantId + " or generated_by_run_id <> 701)");
        try {
            assertThatThrownBy(() -> service.saveEpisodeStoryboards(next, payload))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(jdbc.queryForList("select id from storyboard where episode_id=? and deleted_at is null order by storyboard_no", Long.class, episodeId))
                .containsExactlyElementsOf(oldIds);
            assertThat(jdbc.queryForObject("select count(*) from storyboard_run_member where tenant_id=? and run_id=701", Integer.class, tenantId)).isZero();
            assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where id=?", String.class, oldIds.get(0))).isEqualTo(retained);
            assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, 701L)).isFalse();
        } finally {
            jdbc.execute("alter table storyboard drop constraint " + constraint);
        }
        JsonNode saved = service.saveEpisodeStoryboards(next, payload);
        assertThat(saved.path("storyboardIds").get(0).asLong()).isEqualTo(oldIds.get(0));
        assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, 701L)).isTrue();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"false,false", "true,false", "false,true"})
    void savesCrossEpisodeFrameAsStableMention(boolean retiredSource, boolean sameEpisode) throws Exception {
        long sourceId = tenantId + 10_000_000;
        long frameId = sourceId + 1;
        jdbc.update("""
            insert into storyboard(id,tenant_id,project_id,episode_no,shot_no,visual_description,status,created_by,created_at,updated_at)
            values(?,?,?,7,9,'source','DRAFT',?,now(),now())
            """, sourceId, tenantId, projectId, userId);
        if (sameEpisode) jdbc.update("update storyboard set episode_id=?,script_id=?,episode_no=1 where id=?",
            episodeId, scriptId, sourceId);
        jdbc.update("""
            insert into ai_image_result(id,tenant_id,project_id,target_type,target_id,image_url,storage_path,mime_type,width,height,file_size,is_selected,status,created_at,updated_at)
            values(?,?,?,'VIDEO_FRAME',?,'/frame','frames/original.png','image/png',720,1280,1000,false,'ACTIVE',now(),now())
            """, frameId, tenantId, projectId, sourceId);
        jdbc.update("""
            insert into video_frame_capture(image_result_id,tenant_id,project_id,source_video_result_id,storyboard_id,frame_time_seconds,session_token,created_by,created_at)
            values(?,?,?,90,?,2.5,?,?,now())
            """, frameId, tenantId, projectId, sourceId, UUID.randomUUID().toString(), userId);
        JsonNode payload = validPayload();
        ((ObjectNode) payload.path("storyboards").get(0)).putArray("videoFrameIds").add(frameId);
        if (retiredSource) jdbc.update("update storyboard set deleted_at=now() where id=?", sourceId);
        service.saveEpisodeStoryboards(context(), payload);
        JsonNode document = json.readTree(jdbc.queryForObject(
            "select prompt_document_json from storyboard where episode_id=? and deleted_at is null", String.class, episodeId));
        assertThat(document.path("nodes").findValuesAsText("sourceType")).contains("VIDEO_FRAME");
        JsonNode frame = java.util.stream.StreamSupport.stream(document.path("nodes").spliterator(), false)
            .filter(node -> "VIDEO_FRAME".equals(node.path("sourceType").asText())).findFirst().orElseThrow();
        assertThat(frame.path("sourceId").asLong()).isEqualTo(frameId);
        assertThat(frame.path("displayName").asText()).contains(sameEpisode ? "EP1" : "EP7", "9", "2.5");
        var compiled = promptCompiler.compile(document, List.of());
        assertThat(compiled.references()).anySatisfy(reference -> {
            assertThat(reference.sourceType()).isEqualTo("VIDEO_FRAME");
            assertThat(reference.sourceId()).isEqualTo(frameId);
        });
        if (sameEpisode) {
            assertThat(jdbc.queryForObject("select deleted_at from storyboard where id=?", java.sql.Timestamp.class, sourceId)).isNotNull();
            assertThat(jdbc.queryForObject("select status from ai_image_result where id=?", String.class, frameId)).isEqualTo("ACTIVE");
            service.saveEpisodeStoryboards(context(), payload);
            JsonNode reparsed = json.readTree(jdbc.queryForObject(
                "select prompt_document_json from storyboard where episode_id=? and deleted_at is null", String.class, episodeId));
            assertThat(promptCompiler.compile(reparsed, List.of()).references()).anySatisfy(reference -> {
                assertThat(reference.sourceType()).isEqualTo("VIDEO_FRAME");
                assertThat(reference.sourceId()).isEqualTo(frameId);
            });
        }
    }

    @Test
    void rejectsMismatchedFrameWithoutRetiringSavedStoryboards() throws Exception {
        savesCrossEpisodeFrameAsStableMention(false, false);
        long frameId = tenantId + 10_000_001;
        var before = jdbc.queryForList("select id,prompt_document_json from storyboard where episode_id=? and deleted_at is null", episodeId);
        jdbc.update("update ai_image_result set target_id=target_id+100 where id=?", frameId);
        JsonNode payload = validPayload();
        ((ObjectNode) payload.path("storyboards").get(0)).putArray("videoFrameIds").add(frameId);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload))
            .hasMessageContaining("视频帧");
        assertThat(jdbc.queryForList("select id,prompt_document_json from storyboard where episode_id=? and deleted_at is null", episodeId))
            .isEqualTo(before);
    }

    @Test
    void v2SavesShortSingleShotWithoutPaddingButLegacyRejectsIt() throws Exception {
        JsonNode payload = validPayload();
        ArrayNode shots = (ArrayNode) payload.path("storyboards").get(0).path("shots");
        while (shots.size() > 1) shots.remove(shots.size() - 1);
        ((ObjectNode) shots.get(0)).put("durationSeconds", 5.5);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        jdbc.update("update project set storyboard_skill_version='V2' where id=?", projectId);
        assertThat(service.saveEpisodeStoryboards(context(), payload).path("saved").asBoolean()).isTrue();
        String plan = jdbc.queryForObject("select shot_plan_json from storyboard where episode_id=? and deleted_at is null",
            String.class, episodeId);
        JsonNode saved = json.readTree(plan);
        assertThat(saved.path("shots").size()).isEqualTo(1);
        assertThat(saved.path("shots").get(0).path("durationSeconds").decimalValue()).isEqualByComparingTo("5.5");
        assertThat(saved.path("shots").get(0).path("dialogue").asText()).contains("Serena: No...");
    }

    @Test
    void manualLimitAppliesToWholeBoardWithoutPaddingOrTruncating() throws Exception {
        var payload=validPayload();
        ArrayNode shots=(ArrayNode)payload.path("storyboards").get(0).path("shots");
        int[] seconds={3,6,5,6,4,4};
        for(int i=0;i<seconds.length;i++){
            if(i>=shots.size())shots.add(shots.get(0).deepCopy());
            ((ObjectNode)shots.get(i)).put("shotNo",i+1).put("durationSeconds",seconds[i]);
        }
        var run=context();
        run.runState().put("storyboardSkillV2",true);
        run.runState().put("boardMaxSeconds",20);
        assertThatThrownBy(()->service.saveEpisodeStoryboards(run,payload)).hasMessageContaining("未确认覆盖");
        run.runState().put("overwritePrompts",true);
        assertThatThrownBy(()->service.saveEpisodeStoryboards(run,payload)).hasMessageContaining("4 至 20");
        run.runState().put("boardMaxSeconds",30);
        ((ObjectNode)shots.get(0)).put("durationSeconds",3.5);
        assertThatThrownBy(()->service.saveEpisodeStoryboards(run,payload)).hasMessageContaining("整数秒");
        ((ObjectNode)shots.get(0)).put("durationSeconds",3);
        assertThat(service.saveEpisodeStoryboards(run,payload).path("saved").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("select duration_seconds from storyboard where episode_id=? and deleted_at is null",
            Integer.class,episodeId)).isEqualTo(28);
    }

    @Test
    void v2StillRejectsClipsBelowFourSecondsAndAboveFifteenSeconds() throws Exception {
        jdbc.update("update project set storyboard_skill_version='V2' where id=?", projectId);
        JsonNode payload = validPayload();
        ArrayNode shots = (ArrayNode) payload.path("storyboards").get(0).path("shots");
        for (JsonNode shot : shots) ((ObjectNode) shot).put("durationSeconds", 4.5);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload)).hasMessageContaining("4 至 15");
        while (shots.size() > 1) shots.remove(shots.size() - 1);
        ((ObjectNode) shots.get(0)).put("durationSeconds", 3);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload)).hasMessageContaining("4 至 15");
    }

    @Test
    void bindsSourceSpeechToUniqueCharacterWithoutRewritingItsOriginalText() throws Exception {
        Long character = insertCharacter("Serena", "serena");
        service.saveEpisodeStoryboards(context(), validPayload());
        JsonNode document = json.readTree(jdbc.queryForObject(
            "select prompt_document_json from storyboard where episode_id=? and deleted_at is null", String.class, episodeId));
        var sounds = new java.util.ArrayList<JsonNode>();
        document.path("nodes").forEach(node -> { if ("dialogue".equals(node.path("type").asText())) sounds.add(node); });
        assertThat(sounds).singleElement().satisfies(node -> {
            assertThat(node.path("speakerId").asLong()).isEqualTo(character);
            assertThat(node.path("speakerName").asText()).isEqualTo("Serena");
            assertThat(node.path("text").asText()).isEqualTo("Serena: No...");
            assertThat(node.path("voiceMode").asText()).isEqualTo("INHERIT");
        });
        Long other = insertCharacter("Other", "other");
        jdbc.update("update character_asset set content_json=? where id=?", "{\"aliases\":[\"Serena\"]}", other);
        service.saveEpisodeStoryboards(context(), validPayload());
        JsonNode ambiguous = json.readTree(jdbc.queryForObject(
            "select prompt_document_json from storyboard where episode_id=? and deleted_at is null", String.class, episodeId));
        ambiguous.path("nodes").forEach(node -> {
            if ("dialogue".equals(node.path("type").asText())) {
                assertThat(node.has("speakerId")).isFalse();
                assertThat(node.path("speakerResolution").asText()).isEqualTo("AMBIGUOUS");
            }
        });
    }

    @Test
    void bindsParenthesizedSourceSpeechWithoutChangingTheLine() throws Exception {
        Long lu = insertCharacter("陆曼青", "陆曼青");
        Long fang = insertCharacter("方素兰", "方素兰");
        String first = "陆曼青（笑）：快坐！";
        String second = "方素兰 (走进客厅里): 是谁送来的？";
        String episodeSource = first + "\n" + second + "\n结束";
        jdbc.update("update script_episode set content=? where id=?", episodeSource, episodeId);
        ToolExecutionContext execution = context();
        execution.runState().put("currentEpisodeContent", episodeSource);
        execution.runState().put("currentEpisodeSourceSegments", segmenter.segment(episodeSource));
        service.saveEpisodeStoryboards(execution, validPayload());
        JsonNode document = json.readTree(jdbc.queryForObject(
            "select prompt_document_json from storyboard where episode_id=? and deleted_at is null", String.class, episodeId));
        var sounds = java.util.stream.StreamSupport.stream(document.path("nodes").spliterator(), false)
            .filter(node -> "dialogue".equals(node.path("type").asText())).toList();
        assertThat(sounds).extracting(node -> node.path("speakerId").asLong()).containsExactly(lu, fang);
        assertThat(sounds).extracting(node -> node.path("text").asText()).containsExactly(first, second);
        assertThat(sounds).allSatisfy(node -> {
            assertThat(node.path("speakerResolution").asText()).isEqualTo("RESOLVED");
            assertThat(node.path("voiceMode").asText()).isEqualTo("INHERIT");
        });

        Long other = insertCharacter("其他角色", "其他角色");
        jdbc.update("update character_asset set content_json=? where id=?", "{\"aliases\":[{\"name\":\"陆曼青\"}]}", other);
        service.saveEpisodeStoryboards(execution, validPayload());
        JsonNode ambiguous = json.readTree(jdbc.queryForObject(
            "select prompt_document_json from storyboard where episode_id=? and deleted_at is null", String.class, episodeId));
        assertThat(java.util.stream.StreamSupport.stream(ambiguous.path("nodes").spliterator(), false)
            .filter(node -> first.equals(node.path("text").asText())).toList()).singleElement().satisfies(node -> {
                assertThat(node.hasNonNull("speakerId")).isFalse();
                assertThat(node.path("speakerResolution").asText()).isEqualTo("AMBIGUOUS");
            });
    }

    @Test
    void ignoresMergedCharactersWhenBindingSpeech() throws Exception {
        Long active = insertCharacter("Serena", "serena");
        Long merged = insertCharacter("Old Serena", "old serena");
        jdbc.update("update character_asset set content_json=?,merge_target_id=? where id=?",
            "{\"aliases\":[\"Serena\"]}", active, merged);
        service.saveEpisodeStoryboards(context(), validPayload());
        JsonNode document = json.readTree(jdbc.queryForObject(
            "select prompt_document_json from storyboard where episode_id=? and deleted_at is null", String.class, episodeId));
        var sounds = java.util.stream.StreamSupport.stream(document.path("nodes").spliterator(), false)
            .filter(node -> "dialogue".equals(node.path("type").asText())).toList();
        assertThat(sounds).singleElement().satisfies(node -> {
            assertThat(node.path("speakerId").asLong()).isEqualTo(active);
            assertThat(node.path("voiceMode").asText()).isEqualTo("INHERIT");
        });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void bindsExplicitVoiceBySourceSegmentAndRejectsRetiredResource(boolean preserveManual) throws Exception {
        Long speaker = insertCharacter("Serena", "serena");
        String hash = UUID.randomUUID().toString().replace("-", "").repeat(2);
        jdbc.update("""
            insert into system_audio_asset(name,source_path,content_sha256,storage_path,mime_type,
              file_size,duration_seconds,status,created_at,updated_at)
            values ('Agent voice','test',?,?,'audio/wav',100,2,'ACTIVE',now(),now())
            """, hash, "materials/0/system_audio/202612/" + hash + "/v1/original.wav");
        Long audio = jdbc.queryForObject("select id from system_audio_asset where content_sha256=?", Long.class, hash);
        JsonNode payload = validPayload();
        ((ObjectNode) payload.path("storyboards").get(0)).putArray("voiceReferences").addObject()
            .put("sourceSegmentId", "S0002").put("resourceType", "SYSTEM_AUDIO_ASSET").put("resourceId", audio);
        Long preservedId = null;
        String preservedDocument = null;
        if (preserveManual) {
            JsonNode initial = service.saveEpisodeStoryboards(context(), payload);
            preservedId = initial.path("storyboardIds").get(0).asLong();
            ObjectNode document = (ObjectNode) json.readTree(jdbc.queryForObject(
                "select prompt_document_json from storyboard where id=?", String.class, preservedId));
            document.put("manuallyEdited", true);
            preservedDocument = json.writeValueAsString(document);
            jdbc.update("update storyboard set prompt_document_json=? where id=?", preservedDocument, preservedId);
        }
        var invocation = org.mockito.Mockito.mock(com.antshorttv.ai.AiInvocationService.class);
        var runner = new com.antshorttv.workflowagent.run.WorkflowAgentRunner(agents, skills, tools,
            new WorkflowToolSchemaValidator(), invocation, runs,
            org.mockito.Mockito.mock(com.antshorttv.workflowagent.run.WorkflowAgentScopeGuard.class),
            new com.antshorttv.workflowagent.WorkflowAgentProperties(), json);
        var now = java.time.LocalDateTime.now();
        Long agentId = jdbc.queryForObject("select id from ai_workflow_agent where code='short-drama-storyboard'", Long.class);
        Long modelId = jdbc.queryForObject("select id from ai_model where code='gpt-6-astra'", Long.class);
        var agent = new com.antshorttv.workflowagent.agent.WorkflowAgentRecord(agentId, "short-drama-storyboard",
            "Reference test", "", "Plan the episode", modelId, new java.math.BigDecimal("0.2"), 8192, 14,
            "ENABLED", 0L, userId, userId, now, now, List.of(), List.of("read_current_episode",
                "read_adjacent_episodes", "read_script_analysis", "read_project_context", "read_script_assets",
                "search_voice_references", "save_episode_storyboards"));
        var lookup = new com.antshorttv.ai.AiToolCall("lookup", "search_voice_references",
            "{\"resourceType\":\"SYSTEM_AUDIO_ASSET\",\"resourceId\":" + audio + "}");
        var save = new com.antshorttv.ai.AiToolCall("save", "save_episode_storyboards", json.writeValueAsString(payload));
        org.mockito.Mockito.when(invocation.invokeText(org.mockito.ArgumentMatchers.any())).thenReturn(
            com.antshorttv.ai.AiInvocationResult.text("reference-test", new com.antshorttv.ai.AiTextResponse(
                null, "lookup-test", 1, 1, 2, 1L, java.util.Map.of(), "tool_calls", false, List.of(lookup)), null, null),
            com.antshorttv.ai.AiInvocationResult.text("reference-test", new com.antshorttv.ai.AiTextResponse(
                null, "save-test", 1, 1, 2, 1L, java.util.Map.of(), "tool_calls", false, List.of(save)), null, null));
        var result = runner.runFormal(new com.antshorttv.workflowagent.run.WorkflowAgentExecutionPlan(agent, List.of(), tenantId),
            new com.antshorttv.workflowagent.run.WorkflowAgentRunInput("short-drama-storyboard", "Plan the episode",
                tenantId, projectId, episodeId, scriptId, 500L, null, userId, 800L, 900L, 1, null)
                .withTrustedToolState(java.util.Map.of("protectedSourceRanges", service.protectedSourceRanges(tenantId, projectId, episodeId))));
        assertThat(jdbc.queryForObject("select status from ai_workflow_agent_run where id=?", String.class, result.runId()))
            .isEqualTo("SUCCESS");
        assertThat(json.readTree(result.output()).path("preservedStoryboardCount").asInt(-1)).isEqualTo(preserveManual ? 1 : 0);
        assertThat(service.hasCompleteRunSet(tenantId, projectId, episodeId, result.runId())).isTrue();
        assertThat(jdbc.queryForList("select tool_code from ai_workflow_agent_run_step where run_id=? and step_type='TOOL' and status='SUCCESS' order by step_no",
            String.class, result.runId())).containsExactlyElementsOf(agent.toolCodes());
        String stored = jdbc.queryForObject("select prompt_document_json from storyboard where episode_id=? and deleted_at is null",
            String.class, episodeId);
        if (preserveManual) {
            assertThat(stored).isEqualTo(preservedDocument);
            assertThat(json.readTree(result.output()).path("storyboardIds").get(0).asLong()).isEqualTo(preservedId);
        }
        var sounds = java.util.stream.StreamSupport.stream(json.readTree(stored).path("nodes").spliterator(), false)
            .filter(node -> "dialogue".equals(node.path("type").asText())).toList();
        assertThat(sounds).singleElement().satisfies(node -> {
            assertThat(node.path("speakerId").asLong()).isEqualTo(speaker);
            assertThat(node.path("text").asText()).isEqualTo("Serena: No...");
            assertThat(node.path("voiceMode").asText()).isEqualTo("EXPLICIT");
            assertThat(node.path("voice").path("resourceId").asLong()).isEqualTo(audio);
            assertThat(node.path("voice").path("sourceProjectId").asLong()).isEqualTo(projectId);
        });
        org.mockito.Mockito.doReturn(new com.antshorttv.security.TenantContext(userId, tenantId, 1L, "OWNER"))
            .when(projectPermissions).require(tenantId, projectId, "AI_VOICE_TASK:VIEW");
        org.mockito.Mockito.doReturn(new com.antshorttv.security.TenantContext(userId, tenantId, 1L, "OWNER"))
            .when(projectPermissions).require(tenantId, projectId, "STORYBOARD:VIEW");
        org.mockito.Mockito.doReturn(new com.antshorttv.security.TenantContext(userId, tenantId, 1L, "OWNER"))
            .when(projectPermissions).require(tenantId, projectId, "AI_VIDEO_TASK:VIEW");
        String storageKey = "materials/0/system_audio/202612/" + hash + "/v1/original.wav";
        org.mockito.Mockito.doReturn("https://media.example/agent-voice.wav").when(objectStorage)
            .modelAccessUrl(org.mockito.ArgumentMatchers.eq(storageKey), org.mockito.ArgumentMatchers.any(java.time.Duration.class));
        Long boardId = jdbc.queryForObject("select id from storyboard where episode_id=? and deleted_at is null", Long.class, episodeId);
        var savedDocument = json.readTree(stored);
        var compiled = promptCompiler.compile(savedDocument);
        var augmentation = voiceReferences.append(tenantId, projectId, boardId, List.of(), savedDocument);
        assertThat(augmentation.references()).singleElement().satisfies(reference -> {
            assertThat(reference.reference().mediaType()).isEqualTo("AUDIO");
            assertThat(reference.reference().sourceType()).isEqualTo("SYSTEM_AUDIO_ASSET");
            assertThat(reference.reference().sourceId()).isEqualTo(audio);
            assertThat(reference.objectStoragePath()).isEqualTo(storageKey);
        });
        assertThat(augmentation.assignments()).singleElement().satisfies(assignment -> {
            assertThat(assignment.characterId()).isEqualTo(speaker);
            assertThat(assignment.resourceId()).isEqualTo(audio);
        });
        assertThat(augmentation.prompt(compiled.text(), augmentation.references()))
            .contains("Serena: No...", "音频1", "3.8s");
        var model = new com.antshorttv.ai.AiModelEntity();
        model.setId(99L);
        model.setModelCode("ep-agent-voice");
        model.setConfigJson(jdbc.queryForObject("select config_json from ai_model where code='SEEDANCE_2_0_MINI'", String.class));
        var project = new com.antshorttv.project.ProjectEntity();
        project.aspectRatio = "9:16";
        project.videoResolution = "720p";
        var storyboard = new com.antshorttv.script.StoryboardEntity();
        storyboard.id = boardId; storyboard.tenantId = tenantId; storyboard.projectId = projectId;
        storyboard.promptDocumentJson = stored;
        Object prepared = com.antshorttv.video.AgentVoiceRequestTestSupport.prepare(videoTasks, project, storyboard, model, compiled.text());
        var task = new com.antshorttv.video.AiVideoTaskEntity();
        task.prompt = compiled.text(); task.generateAudio = true; task.durationSeconds = 13;
        task.aspectRatio = "9:16"; task.resolution = "720p";
        task.compiledPrompt = org.springframework.test.util.ReflectionTestUtils.invokeMethod(prepared, "compiledPrompt");
        task.requestSnapshotJson = org.springframework.test.util.ReflectionTestUtils.invokeMethod(prepared, "snapshotJson");
        assertThat(task.requestSnapshotJson).contains("EXPLICIT", "S0002", "SYSTEM_AUDIO_ASSET", storageKey);
        var received = new java.util.concurrent.atomic.AtomicReference<JsonNode>();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/contents/generations/tasks", exchange -> {
            received.set(json.readTree(exchange.getRequestBody().readAllBytes()));
            byte[] response = "{\"id\":\"agent-voice-test\",\"status\":\"queued\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) { output.write(response); }
        });
        server.start();
        try {
            var codec = new com.antshorttv.ai.AiSecretCodec("agent-voice-test-key");
            var config = new com.antshorttv.ai.AiProviderConfigEntity();
            config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v3");
            config.setApiKeyCipher(codec.encrypt("test-key"));
            new com.antshorttv.video.SeedanceArkVideoProviderAdapter(codec, json).submit(config, model, task, "agent-voice-test");
            var content = received.get().path("content");
            assertThat(content.get(0).path("text").asText()).isEqualTo(task.compiledPrompt)
                .contains("Serena: No...", "3.8s", "音频1");
            var audioEntries = java.util.stream.StreamSupport.stream(content.spliterator(), false)
                .filter(entry -> "audio_url".equals(entry.path("type").asText())).toList();
            assertThat(audioEntries).singleElement().satisfies(entry -> {
                assertThat(entry.path("role").asText()).isEqualTo("reference_audio");
                assertThat(entry.path("audio_url").path("url").asText()).isEqualTo("https://media.example/agent-voice.wav");
            });
        } finally { server.stop(0); }
        JsonNode externalScope = payload.deepCopy();
        ((ObjectNode) externalScope.path("storyboards").get(0).path("voiceReferences").get(0))
            .put("sourceProjectId", projectId + 1);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), externalScope))
            .hasMessageContaining("音色引用包含不支持的字段");
        JsonNode duplicate = payload.deepCopy();
        ArrayNode duplicatedReferences = (ArrayNode) duplicate.path("storyboards").get(0).path("voiceReferences");
        duplicatedReferences.add(duplicatedReferences.get(0).deepCopy());
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), duplicate)).hasMessageContaining("音色");
        JsonNode wrongSegment = payload.deepCopy();
        ((ObjectNode) wrongSegment.path("storyboards").get(0).path("voiceReferences").get(0))
            .put("sourceSegmentId", "S0001");
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), wrongSegment)).hasMessageContaining("音色");
        Long ambiguous = insertCharacter("Other speaker", "other speaker");
        jdbc.update("update character_asset set content_json=? where id=?", "{\"aliases\":[\"Serena\"]}", ambiguous);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload)).hasMessageContaining("音色");
        jdbc.update("update character_asset set content_json='{}' where id=?", ambiguous);
        jdbc.update("update system_audio_asset set status='DELETED' where id=?", audio);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload)).hasMessageContaining("音色");
        assertThat(jdbc.queryForObject("select prompt_document_json from storyboard where episode_id=? and deleted_at is null",
            String.class, episodeId)).isEqualTo(stored);
    }

    @Test
    void preservesIndividualSoundSegmentsAndTheirOrderInPromptNodes() throws Exception {
        String script = "Serena: First\n旁白: Between\nRowan: Last";
        ToolExecutionContext execution = context();
        execution.runState().put("currentEpisodeContent", script);
        execution.runState().put("currentEpisodeSourceSegments", segmenter.segment(script));
        JsonNode payload = validPayload();
        ((ObjectNode) payload.path("storyboards").get(0).path("shots").get(0))
            .putArray("soundSegmentIds").add("S0001").add("S0002").add("S0003");
        service.saveEpisodeStoryboards(execution, payload);
        JsonNode document = json.readTree(jdbc.queryForObject(
            "select prompt_document_json from storyboard where episode_id=? and deleted_at is null",
            String.class, episodeId));
        var sounds = new java.util.ArrayList<JsonNode>();
        document.path("nodes").forEach(node -> {
            if ("dialogue".equals(node.path("type").asText())) sounds.add(node);
        });
        assertThat(sounds).extracting(node -> node.path("text").asText())
            .containsExactly("Serena: First", "旁白: Between", "Rowan: Last");
        assertThat(sounds).extracting(node -> node.path("sourceSegmentId").asText())
            .containsExactly("S0001", "S0002", "S0003");
        assertThat(sounds).extracting(node -> node.path("kind").asText())
            .containsExactly("DIALOGUE", "NARRATION", "DIALOGUE");
    }

    @Test
    void atomicallyReplacesEpisodeAndRendersConfirmedPromptWithRoundedCompatibilityDuration() throws Exception {
        JsonNode saved = service.saveEpisodeStoryboards(context(), validPayload());

        assertThat(saved.path("saved").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("""
            select count(*) from storyboard where episode_id = ? and deleted_at is null
            """, Integer.class, episodeId)).isEqualTo(1);
        var row = jdbc.queryForMap("""
            select duration_seconds, video_prompt, prompt_document_json, shot_plan_json,
                   material_binding_status, generated_by_run_id
              from storyboard where episode_id = ? and deleted_at is null
            """, episodeId);
        assertThat(row.get("duration_seconds")).isEqualTo(13);
        assertThat(row.get("video_prompt").toString())
            .startsWith("画风: 现代都市通用")
            .contains(StoryboardToolDataService.FIXED_MEDIA_CONSTRAINT)
            .contains("镜头4 3.8s", "[声音] 对白：Serena: No...", StoryboardToolDataService.FIXED_CONSISTENCY_CONSTRAINT);
        JsonNode prompt = new com.fasterxml.jackson.databind.ObjectMapper().readTree(row.get("prompt_document_json").toString());
        assertThat(prompt.path("version").asInt()).isEqualTo(3);
        var toolNodes = new java.util.ArrayList<JsonNode>();
        prompt.path("nodes").forEach(toolNodes::add);
        assertThat(toolNodes.stream().filter(node -> "duration".equals(node.path("type").asText())).toList())
            .hasSize(4).allSatisfy(node -> assertThat(node.path("shotId").asText()).isNotBlank());
        assertThat(toolNodes).anySatisfy(node -> {
            assertThat(node.path("type").asText()).isEqualTo("dialogue");
            assertThat(node.path("text").asText()).isEqualTo("Serena: No...");
            assertThat(node.path("kind").asText()).isEqualTo("DIALOGUE");
        });
        assertThat(row.get("shot_plan_json").toString()).contains("\"durationSeconds\":3.8");
        assertThat(row.get("shot_plan_json").toString())
            .contains("\"dialogue\":\"Serena: No...\"")
            .contains("\"soundSegmentIds\":[\"S0002\"]");
        assertThat(row.get("material_binding_status")).isEqualTo("BOUND");
        assertThat(row.get("generated_by_run_id")).isEqualTo(700L);
        assertThat(jdbc.queryForObject("""
            select count(*) from storyboard
             where episode_id = ? and deleted_at is not null and visual_description = 'old storyboard'
            """, Integer.class, episodeId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
            select count(*) from storyboard
             where episode_id = ? and deleted_at is null and first_frame_url is null
            """, Integer.class, episodeId)).isEqualTo(1);
    }

    @Test
    void rendersSelectedTeamSkillLayoutWithoutLosingStructuredReferences() throws Exception {
        String skill = """
            ## 镜头提示词模板

            ```text
            素材绑定：
            @图片1 为角色

            ### 画面描写
            分镜场景设定在：[平台场景绑定]

            镜头X（X秒）
            [站位] 起幅方位
            [动作] 固定镜头
            [对白] 原文

            贯穿约束词：
            禁止字幕、文字叠加、水印及背景音乐。
            保留原文对白。
            ```
            """;
        assertThat(StoryboardPromptLayout.resolve(java.util.List.of(
            new WorkflowAgentSkillSnapshot("system", "system", "1", skill)))).isNull();
        var layout = StoryboardPromptLayout.resolve(java.util.List.of(
            new WorkflowAgentSkillSnapshot("branch", "branch", "1", skill, "TENANT", tenantId)));
        assertThat(layout).isNotNull();
        ToolExecutionContext execution = context();
        execution.runState().put(StoryboardPromptLayout.RUN_STATE_KEY, layout);
        JsonNode payload = validPayload();
        Long assetId = insertCharacter("Serena", "serena");
        Long variantId = insertVariant("CHARACTER", assetId);
        ((ArrayNode) payload.path("storyboards").get(0).path("usedAssetKeys").path("characters"))
            .add("c_" + assetId);
        ((ObjectNode) payload.path("storyboards").get(0).path("shots").get(0))
            .put("performance", "下颌收紧。").put("emotion", "目光迟疑。").put("camera", "保持固定。");

        assertThatThrownBy(() -> service.saveEpisodeStoryboards(execution, payload))
            .isInstanceOf(WorkflowToolValidationException.class).hasMessageContaining("整数秒");
        ((ObjectNode) payload.at("/storyboards/0/shots/2")).put("durationSeconds", 3.2);
        service.saveEpisodeStoryboards(execution, payload);
        var row = jdbc.queryForMap("""
            select video_prompt,prompt_document_json from storyboard
             where episode_id=? and deleted_at is null
            """, episodeId);
        assertThat(row.get("video_prompt").toString())
            .startsWith("素材绑定：")
            .contains("### 画面描写", "镜头4（3.8s）", "[站位]", "[动作]",
                "下颌收紧。 目光迟疑。 保持固定。", "[对白] Serena: No...")
            .doesNotContain("[表演]", "[情绪]", "[运镜]", "[声音]")
            .endsWith("贯穿约束词：\n禁止字幕、文字叠加、水印及背景音乐。\n保留原文对白。");
        var nodes = json.readTree(row.get("prompt_document_json").toString()).path("nodes");
        assertThat(nodes).anySatisfy(node -> {
            assertThat(node.path("type").asText()).isEqualTo("dialogue");
            assertThat(node.path("sourceSegmentId").asText()).isEqualTo("S0002");
            assertThat(node.path("text").asText()).isEqualTo("Serena: No...");
        }).anySatisfy(node -> assertThat(node.path("type").asText()).isEqualTo("duration"))
          .anySatisfy(node -> {
              assertThat(node.path("type").asText()).isEqualTo("mention");
              assertThat(node.path("variantId").asLong()).isEqualTo(variantId);
          });
    }

    @Test
    void usesEpisodeBoundVariantAndRendersMaterialMentions() throws Exception {
        jdbc.update("""
            insert into character_asset
              (tenant_id, project_id, script_id, name, normalized_name, role_type, status, source,
               content_json, created_by, created_at, updated_at)
            values (?, ?, ?, 'Serena', 'serena', 'LEAD', 'CONFIRMED', 'MANUAL',
                    '{"aliases":["Serena Aldwych"]}', ?, now(), now())
            """, tenantId, projectId, scriptId, userId);
        Long assetId = jdbc.queryForObject(
            "select id from character_asset where tenant_id = ? and project_id = ?", Long.class,
            tenantId, projectId);
        jdbc.update("""
            insert into asset_visual_variant
              (tenant_id, project_id, asset_type, asset_id, name, source_type, generation_status,
               is_primary, created_by, created_at, updated_at)
            values
              (?, ?, 'CHARACTER', ?, '项目主造型', 'MANUAL', 'COMPLETED', true, ?, now(), now()),
              (?, ?, 'CHARACTER', ?, '本集造型', 'MANUAL', 'COMPLETED', false, ?, now(), now())
            """, tenantId, projectId, assetId, userId,
            tenantId, projectId, assetId, userId);
        Long episodeVariantId = jdbc.queryForObject(
            "select id from asset_visual_variant where asset_id = ? and name = '本集造型'", Long.class,
            assetId);
        jdbc.update("""
            insert into asset_visual_variant_episode
              (tenant_id, project_id, script_id, episode_id, asset_type, asset_id, variant_id,
               is_preferred, binding_status, created_by, created_at, updated_at)
            values (?, ?, ?, ?, 'CHARACTER', ?, ?, true, 'ACTIVE', ?, now(), now())
            """, tenantId, projectId, scriptId, episodeId, assetId, episodeVariantId, userId);

        JsonNode payload = validPayload();
        ((ArrayNode) payload.path("storyboards").get(0).path("usedAssetKeys").path("characters"))
            .add("c_" + assetId);
        service.saveEpisodeStoryboards(context(), payload);

        String prompt = jdbc.queryForObject(
            "select video_prompt from storyboard where episode_id = ? and deleted_at is null",
            String.class, episodeId);
        String document = jdbc.queryForObject(
            "select prompt_document_json from storyboard where episode_id = ? and deleted_at is null",
            String.class, episodeId);
        assertThat(prompt).contains("【人物】", "<Serena>对应Serena");
        assertThat(document)
            .contains("\"type\":\"mention\"")
            .contains("\"mediaType\":\"IMAGE\"")
            .contains("\"sourceType\":\"ASSET_VISUAL_VARIANT\"")
            .contains("\"sourceId\":" + episodeVariantId)
            .contains("\"assetType\":\"CHARACTER\"")
            .contains("\"assetId\":" + assetId)
            .contains("\"variantId\":" + episodeVariantId)
            .contains("\"displayName\":\"Serena\"");
        assertThat(jdbc.queryForObject("""
            select count(*) from storyboard_asset_reference reference
              join storyboard board on board.id=reference.storyboard_id
             where board.episode_id=? and board.deleted_at is null and reference.retired_at is null
               and reference.asset_type='CHARACTER' and reference.asset_id=?
               and reference.variant_id=? and reference.source_type='AI'
            """, Integer.class, episodeId, assetId, episodeVariantId)).isEqualTo(1);
    }

    @Test
    void regenerationCarriesLockedReferencesAcrossTheSameTrustedSourceRange() throws Exception {
        Long lockedAssetId = insertCharacter("Serena locked", "serena locked");
        Long aiAssetId = insertCharacter("Rowan", "rowan");
        Long oldStoryboardId = currentStoryboardId();
        jdbc.update("update storyboard set shot_plan_json=? where id=?",
            "{\"sourceFrom\":\"S0001\",\"sourceTo\":\"S0003\"}", oldStoryboardId);
        insertLockedReference(oldStoryboardId, lockedAssetId, 0);
        JsonNode payload = validPayload();
        ((ArrayNode) payload.path("storyboards").get(0).path("usedAssetKeys").path("characters"))
            .addObject().put("assetKey", "c_" + aiAssetId).put("role", "VISIBLE");

        service.saveEpisodeStoryboards(context(false), payload);

        var active = jdbc.queryForList("""
            select reference.asset_id,reference.source_type,reference.locked_by_user
              from storyboard_asset_reference reference
              join storyboard board on board.id=reference.storyboard_id
             where board.episode_id=? and board.deleted_at is null and reference.retired_at is null
             order by reference.sort_order
            """, episodeId);
        assertThat(active).anySatisfy(row -> {
            assertThat(((Number) row.get("asset_id")).longValue()).isEqualTo(lockedAssetId);
            assertThat(row.get("source_type")).isEqualTo("MANUAL");
            assertThat(row.get("locked_by_user")).isEqualTo(true);
        });
        assertThat(jdbc.queryForObject(
            "select count(*) from storyboard_asset_reference where storyboard_id=? and retired_at is null",
            Integer.class, oldStoryboardId)).isZero();
    }

    @Test
    void explicitMaterialOverwriteReplacesLockedReferences() throws Exception {
        Long lockedAssetId = insertCharacter("Serena locked", "serena locked");
        Long aiAssetId = insertCharacter("Rowan", "rowan");
        Long oldStoryboardId = currentStoryboardId();
        jdbc.update("update storyboard set shot_plan_json=? where id=?",
            "{\"sourceFrom\":\"S0001\",\"sourceTo\":\"S0003\"}", oldStoryboardId);
        insertLockedReference(oldStoryboardId, lockedAssetId, 0);
        JsonNode payload = validPayload();
        ((ArrayNode) payload.path("storyboards").get(0).path("usedAssetKeys").path("characters"))
            .addObject().put("assetKey", "c_" + aiAssetId).put("role", "VISIBLE");

        service.saveEpisodeStoryboards(context(true), payload);

        assertThat(jdbc.queryForList("""
            select reference.asset_id from storyboard_asset_reference reference
              join storyboard board on board.id=reference.storyboard_id
             where board.episode_id=? and board.deleted_at is null and reference.retired_at is null
            """, Long.class, episodeId)).containsExactly(aiAssetId);
    }

    @Test
    void unmatchedLockedReferenceProducesWarningWithoutUnsafeAttachment() throws Exception {
        Long lockedAssetId = insertCharacter("Serena locked", "serena locked");
        Long oldStoryboardId = currentStoryboardId();
        jdbc.update("update storyboard set shot_plan_json=? where id=?",
            "{\"sourceFrom\":\"S0098\",\"sourceTo\":\"S0099\"}", oldStoryboardId);
        insertLockedReference(oldStoryboardId, lockedAssetId, 0);

        service.saveEpisodeStoryboards(context(false), validPayload());

        JsonNode plan = json.readTree(jdbc.queryForObject(
            "select shot_plan_json from storyboard where episode_id=? and deleted_at is null",
            String.class, episodeId));
        assertThat(plan.path("diagnostics").path("lockCarryWarnings").toString())
            .contains("MANUAL_LOCK_NOT_CARRIED");
        assertThat(jdbc.queryForObject("""
            select count(*) from storyboard_asset_reference reference
              join storyboard board on board.id=reference.storyboard_id
             where board.episode_id=? and board.deleted_at is null and reference.retired_at is null
            """, Integer.class, episodeId)).isZero();
    }

    @Test
    void stalePayloadPreservesPriorStoryboardSet() throws Exception {
        Long lockedAssetId = insertCharacter("Stale lock", "stale lock");
        Long storyboardId = currentStoryboardId();
        insertLockedReference(storyboardId, lockedAssetId, 0);
        jdbc.update("update script_episode set content_fingerprint = 'changed' where id = ?", episodeId);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), validPayload()))
            .isInstanceOf(com.antshorttv.common.BusinessException.class)
            .hasMessageContaining("已变化");
        assertPriorStoryboardUnchanged();
        assertThat(jdbc.queryForObject(
            "select count(*) from storyboard_asset_reference where storyboard_id=? and retired_at is null",
            Integer.class, storyboardId)).isEqualTo(1);
    }

    @Test
    void stableAssetKeySelectsOneOfDuplicateDisplayNamesWithoutAmbiguity() throws Exception {
        jdbc.update("""
            insert into character_asset
              (tenant_id, project_id, script_id, name, normalized_name, role_type, status, source,
               content_json, created_by, created_at, updated_at)
            values
              (?, ?, ?, 'Serena Aldwych', 'serena aldwych', 'LEAD', 'CONFIRMED', 'MANUAL',
               '{"aliases":["Serena"]}', ?, now(), now()),
              (?, ?, ?, 'Serena Vale', 'serena vale', 'SUPPORTING', 'CONFIRMED', 'MANUAL',
               '{"aliases":["Serena"]}', ?, now(), now())
            """, tenantId, projectId, scriptId, userId,
            tenantId, projectId, scriptId, userId);
        Long selectedId = jdbc.queryForObject(
            "select min(id) from character_asset where tenant_id = ? and project_id = ?",
            Long.class, tenantId, projectId);
        JsonNode payload = validPayload();
        ObjectNode reference = ((ArrayNode) payload.path("storyboards").get(0)
            .path("usedAssetKeys").path("characters")).addObject();
        reference.put("assetKey", "c_" + selectedId)
            .put("role", "VISIBLE")
            .put("sourceName", "Serena");

        JsonNode saved = service.saveEpisodeStoryboards(context(), payload);

        assertThat(saved.path("saved").asBoolean()).isTrue();
        JsonNode plan = json.readTree(jdbc.queryForObject(
            "select shot_plan_json from storyboard where episode_id = ? and deleted_at is null",
            String.class, episodeId));
        assertThat(plan.path("usedAssetKeys").path("characters").get(0).path("assetKey").asText())
            .isEqualTo("c_" + selectedId);
        assertThat(plan.path("usedAssetKeys").path("characters").get(0).path("role").asText())
            .isEqualTo("VISIBLE");
    }

    @Test
    void project41AmbiguousSerenaAliasIsPreservedAsUnresolvedInsteadOfFailingTheEpisode() throws Exception {
        jdbc.update("""
            insert into character_asset
              (tenant_id, project_id, script_id, name, normalized_name, role_type, status, source,
               content_json, created_by, created_at, updated_at)
            values
              (?, ?, ?, 'Serena Aldwych', 'serena aldwych', 'LEAD', 'CONFIRMED', 'MANUAL',
               '{"aliases":["Serena"]}', ?, now(), now()),
              (?, ?, ?, 'Serena Vale', 'serena vale', 'SUPPORTING', 'CONFIRMED', 'MANUAL',
               '{"aliases":["Serena"]}', ?, now(), now())
            """, tenantId, projectId, scriptId, userId,
            tenantId, projectId, scriptId, userId);
        JsonNode payload = validPayload();
        ((ArrayNode) payload.path("storyboards").get(0)
            .path("unmatchedMaterials").path("characters")).add("Serena");

        JsonNode saved = service.saveEpisodeStoryboards(context(), payload);

        assertThat(saved.path("saved").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject(
            "select material_binding_status from storyboard where episode_id = ? and deleted_at is null",
            String.class, episodeId)).isEqualTo("ASSET_PENDING");
    }

    @Test
    void invalidStructuredVariantReportsItsExactJsonPath() throws Exception {
        jdbc.update("""
            insert into character_asset
              (tenant_id, project_id, script_id, name, normalized_name, role_type, status, source,
               content_json, created_by, created_at, updated_at)
            values
              (?, ?, ?, 'Serena', 'serena', 'LEAD', 'CONFIRMED', 'MANUAL', '{}', ?, now(), now()),
              (?, ?, ?, 'Rowan', 'rowan', 'SUPPORTING', 'CONFIRMED', 'MANUAL', '{}', ?, now(), now())
            """, tenantId, projectId, scriptId, userId,
            tenantId, projectId, scriptId, userId);
        var ids = jdbc.queryForList(
            "select id from character_asset where tenant_id = ? and project_id = ? order by id",
            Long.class, tenantId, projectId);
        jdbc.update("""
            insert into asset_visual_variant
              (tenant_id, project_id, asset_type, asset_id, name, source_type, generation_status,
               is_primary, created_by, created_at, updated_at)
            values (?, ?, 'CHARACTER', ?, 'Rowan look', 'MANUAL', 'COMPLETED', true, ?, now(), now())
            """, tenantId, projectId, ids.get(1), userId);
        Long wrongVariantId = jdbc.queryForObject(
            "select id from asset_visual_variant where asset_id = ?", Long.class, ids.get(1));
        JsonNode payload = validPayload();
        ObjectNode reference = ((ArrayNode) payload.path("storyboards").get(0)
            .path("usedAssetKeys").path("characters")).addObject();
        reference.put("assetKey", "c_" + ids.get(0))
            .put("variantKey", "v_" + wrongVariantId)
            .put("role", "VISIBLE");

        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload))
            .isInstanceOfSatisfying(WorkflowToolValidationException.class, failure -> {
                assertThat(failure.details().get("validationCode")).isEqualTo("VARIANT_OWNERSHIP_INVALID");
                assertThat(failure.details().get("jsonPath"))
                    .isEqualTo("$.storyboards[0].usedAssetKeys.characters[0].variantKey");
            });
        assertPriorStoryboardUnchanged();
    }

    @Test
    void rejectsLegacyV2WithoutReplacingExistingStoryboards() throws Exception {
        ObjectNode legacy = (ObjectNode) validPayload();
        legacy.put("schemaVersion", 2);
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), legacy))
            .isInstanceOf(com.antshorttv.common.BusinessException.class)
            .hasMessageContaining("Schema");
        assertPriorStoryboardUnchanged();
    }

    @Test
    void reportsStoryboardNumberForCorrectableDurationFailure() throws Exception {
        JsonNode payload = validPayload();
        for (JsonNode shot : payload.path("storyboards").get(0).path("shots")) {
            ((ObjectNode) shot).put("durationSeconds", 2);
        }

        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload))
            .isInstanceOfSatisfying(WorkflowToolValidationException.class, failure -> {
                assertThat(failure.details().get("validationCode"))
                    .isEqualTo("STORYBOARD_DURATION_OUT_OF_RANGE");
                assertThat(failure.details().get("storyboardNo")).isEqualTo(1);
            });
        assertPriorStoryboardUnchanged();
    }

    @Test
    void reportsBlankShotContentAsCorrectableValidation() throws Exception {
        JsonNode payload = validPayload();
        ((ObjectNode) payload.path("storyboards").get(0).path("shots").get(0))
            .put("positioning", "   ");

        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload))
            .isInstanceOf(WorkflowToolValidationException.class)
            .hasMessageContaining("positioning");
        assertPriorStoryboardUnchanged();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void automaticRunCannotOverwriteManualWorkCreatedAfterDispatch(boolean unlinkedManual) throws Exception {
        if (unlinkedManual) jdbc.update("update storyboard set episode_id=null where episode_id=?", episodeId);
        jdbc.update("""
            insert into ai_execution_task
              (id, tenant_id, user_id, project_id, scene, capability, business_type,
               status, phase, client_idempotency_key, trace_id, created_at, updated_at)
            values (?, ?, ?, ?, 'storyboard_breakdown', 'TEXT', 'SCRIPT_AI_OPERATION',
                    'RUNNING', 'SUBMIT', 'auto-race', 'auto-storyboard-event-race', now(), now())
            """, projectId, tenantId, userId, projectId);
        jdbc.update("""
            insert into storyboard_generation_admission
              (tenant_id, project_id, episode_id, source_fingerprint, origin, execution_id, created_at, updated_at)
            values (?, ?, ?, 'fp-1', 'AUTO', ?, now(), now())
            """, tenantId, projectId, episodeId, projectId);
        ToolExecutionContext original = context();
        ToolExecutionContext automatic = new ToolExecutionContext(tenantId,userId,projectId,episodeId,
            scriptId,500L,null,700L,projectId,900L,1,original.permissions(),original.deadline(),original.runState());
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(automatic, validPayload()))
            .isInstanceOf(com.antshorttv.common.BusinessException.class).hasMessageContaining("已有分镜");
        assertThat(jdbc.queryForObject("select count(*) from storyboard where project_id=? and visual_description='old storyboard' and deleted_at is null",Integer.class,projectId)).isEqualTo(1);
    }

    @Test
    void normalizesAdjacentRangesAndRejectsUnknownOrReversedEnds() throws Exception {
        JsonNode twoBoards = twoBoardPayload();
        assertThat(service.saveEpisodeStoryboards(context(), twoBoards).path("storyboardCount").asInt())
            .isEqualTo(2);

        jdbc.update("update storyboard set deleted_at = now() where episode_id = ? and generated_by_run_id = 700", episodeId);
        jdbc.update("update storyboard set deleted_at = null where episode_id = ? and generated_by_run_id is null", episodeId);
        JsonNode unknown = twoBoardPayload();
        ((ObjectNode) unknown.path("storyboards").get(0)).put("sourceTo", "S9999");
        assertValidation(unknown, 0, "SOURCE_SEGMENT_UNKNOWN");
        JsonNode reversed = twoBoardPayload();
        ((ObjectNode) reversed.path("storyboards").get(1)).put("sourceTo", "S0001");
        assertValidation(reversed, 1, "SOURCE_SEGMENT_REVERSED");
    }

    @Test
    void derivesSoundsInsteadOfUsingModelSuppliedSoundSegments() throws Exception {
        JsonNode payload = validPayload();
        ((ObjectNode) payload.path("storyboards").get(0).path("shots").get(2))
            .putArray("soundSegmentIds").add("S9999");

        assertThat(service.saveEpisodeStoryboards(context(), payload).path("derivedSoundCount").asInt())
            .isEqualTo(1);
    }

    @Test
    void savesV3WithCanonicalNumbersRangesAndBackendDerivedSounds() throws Exception {
        ObjectNode payload = (ObjectNode) validPayload();
        ObjectNode board = (ObjectNode) payload.path("storyboards").get(0);
        board.put("storyboardNo", 12);
        for (int index = 0; index < board.path("shots").size(); index++) {
            ObjectNode shot = (ObjectNode) board.path("shots").get(index);
            shot.put("shotNo", 20 + index);
        }
        ((ObjectNode) board.path("shots").get(0)).put("sourceAnchor", "S0001");
        ((ObjectNode) board.path("shots").get(1)).put("sourceAnchor", "S0002")
            .put("performance", "肩膀微微收紧")
            .put("emotion", "克制的恐惧")
            .put("camera", "缓慢推近至特写");

        JsonNode result = service.saveEpisodeStoryboards(context(), payload);
        JsonNode plan = json.readTree(jdbc.queryForObject(
            "select shot_plan_json from storyboard where episode_id = ? and deleted_at is null",
            String.class, episodeId));

        assertThat(result.path("normalizationCount").asInt()).isGreaterThan(0);
        assertThat(result.path("derivedSoundCount").asInt()).isEqualTo(1);
        assertThat(plan.path("diagnostics").path("normalizationCount").asInt()).isGreaterThan(0);
        assertThat(plan.path("diagnostics").path("derivedSoundCount").asInt()).isEqualTo(1);
        assertThat(plan.path("diagnostics").path("normalizationFindings").isArray()).isTrue();
        assertThat(plan.path("diagnostics").path("normalizationFindings").toString())
            .contains("SHOT_NUMBER_NORMALIZED", "REPAIRABLE", "$.storyboards[0].shots[0].shotNo");
        assertThat(plan.path("diagnostics").path("classificationWarnings").isArray()).isTrue();
        assertThat(plan.path("storyboardNo").asInt()).isEqualTo(1);
        assertThat(plan.path("sourceFrom").asText()).isEqualTo("S0001");
        assertThat(plan.path("shots").get(0).path("shotNo").asInt()).isEqualTo(1);
        assertThat(plan.path("shots").get(1).path("soundSegmentIds").toString())
            .isEqualTo("[\"S0002\"]");
        assertThat(plan.path("shots").get(1).path("dialogue").asText())
            .isEqualTo("Serena: No...");
        assertThat(jdbc.queryForObject(
            "select video_prompt from storyboard where episode_id = ? and deleted_at is null",
            String.class, episodeId)).contains(
                "[表演] 肩膀微微收紧", "[情绪] 克制的恐惧", "[运镜] 缓慢推近至特写");

        service.annotateRunDiagnostics(tenantId, projectId, episodeId, 700L, 1, 2);
        JsonNode annotated = json.readTree(jdbc.queryForObject(
            "select shot_plan_json from storyboard where episode_id = ? and deleted_at is null",
            String.class, episodeId));
        assertThat(annotated.path("diagnostics").path("businessCallCount").asInt()).isEqualTo(1);
        assertThat(annotated.path("diagnostics").path("technicalRetryCount").asInt()).isEqualTo(2);
    }

    @Test
    void exposesFallbackCorrectionAndMaterialResolutionDiagnostics() throws Exception {
        ObjectNode payload = (ObjectNode) validPayload();
        payload.put("_serverFallback", true);
        payload.put("_fallbackItemCount", 1);
        payload.put("_correctedItemCount", 1);
        ((ArrayNode) payload.path("storyboards").get(0)
            .path("unmatchedMaterials").path("characters")).add("Serena");

        JsonNode result = service.saveEpisodeStoryboards(context(), payload);
        JsonNode plan = json.readTree(jdbc.queryForObject(
            "select shot_plan_json from storyboard where episode_id = ? and deleted_at is null",
            String.class, episodeId));

        assertThat(result.path("fallbackItemCount").asInt()).isEqualTo(1);
        assertThat(result.path("correctedItemCount").asInt()).isEqualTo(1);
        assertThat(result.path("unresolvedAssetCount").asInt()).isEqualTo(1);
        assertThat(result.path("assetPendingCount").asInt()).isZero();
        assertThat(plan.path("diagnostics").path("fallbackItemCount").asInt()).isEqualTo(1);
        assertThat(plan.path("diagnostics").path("unresolvedAssetCount").asInt()).isEqualTo(1);
    }

    @Test
    void publishesMultipleIndependentBindingsAndCompilesDeduplicatedVideoReferences() throws Exception {
        List<Long> characterIds = List.of(
            insertCharacter("Serena", "serena"), insertCharacter("Rowan", "rowan"));
        List<Long> sceneIds = List.of(insertScene("走廊", "走廊"), insertScene("卧室", "卧室"));
        List<Long> propIds = List.of(insertProp("手机", "手机"), insertProp("钥匙", "钥匙"));
        List<Long> variantIds = new java.util.ArrayList<>();
        characterIds.forEach(id -> variantIds.add(insertVariant("CHARACTER", id)));
        sceneIds.forEach(id -> variantIds.add(insertVariant("SCENE", id)));
        propIds.forEach(id -> variantIds.add(insertVariant("PROP", id)));
        ObjectNode payload = (ObjectNode) validPayload();
        ObjectNode used = (ObjectNode) payload.path("storyboards").get(0).path("usedAssetKeys");
        addReferences((ArrayNode) used.path("characters"), "c_", characterIds,
            variantIds.subList(0, 2), "VISIBLE");
        addReferences((ArrayNode) used.path("scenes"), "s_", sceneIds,
            variantIds.subList(2, 4), "MAIN");
        addReferences((ArrayNode) used.path("props"), "p_", propIds,
            variantIds.subList(4, 6), "VISIBLE");

        service.saveEpisodeStoryboards(context(), payload);

        Long storyboardId = currentStoryboardId();
        var rows = jdbc.queryForList("""
            select asset_type,asset_id,variant_id,reference_role,sort_order,source_name
              from storyboard_asset_reference
             where storyboard_id=? and retired_at is null order by asset_type,sort_order
            """, storyboardId);
        assertThat(rows).hasSize(6);
        assertThat(rows.stream().map(row -> row.get("variant_id")).distinct()).hasSize(6);
        var bindings = rows.stream().map(row -> new StoryboardPromptCompiler.BindingReference(
            String.valueOf(row.get("asset_type")), ((Number) row.get("asset_id")).longValue(),
            ((Number) row.get("variant_id")).longValue(), String.valueOf(row.get("source_name")),
            String.valueOf(row.get("reference_role")), ((Number) row.get("sort_order")).intValue()
        )).toList();
        JsonNode document = json.readTree(jdbc.queryForObject(
            "select prompt_document_json from storyboard where id=?", String.class, storyboardId));
        StoryboardPromptCompiler.CompiledPrompt compiled = promptCompiler.compile(document, bindings);
        assertThat(compiled.references()).hasSize(6);
        assertThat(compiled.references().stream().map(reference -> reference.sourceId()).distinct())
            .hasSize(6);
    }

    @Test
    void repeatedAnchorFailureFallbackStillPublishesACompleteWarnedEpisode() throws Exception {
        ObjectNode invalid = (ObjectNode) validPayload();
        ((ObjectNode) invalid.path("storyboards").get(0)).put("sourceTo", "S9999");
        var failure = new WorkflowToolValidationException("bad anchor", java.util.Map.of(
            "validationCode", "SOURCE_SEGMENT_UNKNOWN", "severity", "REPAIRABLE"));
        ObjectNode fallback = new StoryboardFallbackCompleter(json).complete(context(), invalid, failure);

        JsonNode saved = service.saveEpisodeStoryboards(context(), fallback);

        assertThat(saved.path("saved").asBoolean()).isTrue();
        assertThat(saved.path("fallbackItemCount").asInt()).isEqualTo(1);
        JsonNode plan = json.readTree(jdbc.queryForObject(
            "select shot_plan_json from storyboard where episode_id=? and deleted_at is null",
            String.class, episodeId));
        assertThat(plan.path("sourceFrom").asText()).isEqualTo("S0001");
        assertThat(plan.path("sourceTo").asText()).isEqualTo("S0003");
        assertThat(plan.path("diagnostics").path("fallbackItemCount").asInt()).isEqualTo(1);
    }

    @Test
    void savesSequenceWordsAsWarningsWithoutRejectingQuotedThen() throws Exception {
        ObjectNode payload = (ObjectNode) validPayload();
        ObjectNode board = (ObjectNode) payload.path("storyboards").get(0);
        ((ObjectNode) board.path("shots").get(0)).put("action", "她转身，然后走向门口");
        ((ObjectNode) board.path("shots").get(1)).put("action", "她说：\"Then we leave.\"");

        JsonNode result = service.saveEpisodeStoryboards(context(), payload);

        assertThat(result.path("actionWarnings")).hasSize(1);
        assertThat(result.path("actionWarnings").get(0).path("code").asText())
            .isEqualTo("ACTION_DENSITY");
        assertThat(result.path("actionWarnings").get(0).path("storyboardNo").asInt()).isEqualTo(1);
        assertThat(result.path("actionWarnings").get(0).path("shotNo").asInt()).isEqualTo(1);
    }

    @Test
    void freeformRetainsCameraAndAmbientSoundWithOneRealBindingAndOneSourceLine() throws Exception {
        var execution = context();
        execution.runState().put("storyboardSkillV2", true);
        var layout = StoryboardPromptLayout.resolve(List.of(new WorkflowAgentSkillSnapshot(
            "variant-free-test", "hl 2.5", "1", "镜头模板：[机位] [站位] [动作] [台词] [声音]",
            "TENANT", tenantId, "short-drama-storyboard-production-v2")));
        assertThat(layout).isNotNull();
        execution.runState().put(StoryboardPromptLayout.RUN_STATE_KEY, layout);
        long id = insertCharacter("Serena", "serena");
        long variant = insertVariant("CHARACTER", id);
        var payload = (ObjectNode) validPayload();
        payload.put("schemaVersion", 4);
        var board = (ObjectNode) payload.at("/storyboards/0");
        board.remove(List.of("time","lighting"));
        addReferences((ArrayNode) board.at("/usedAssetKeys/characters"), "c_", List.of(id), List.of(variant), "MAIN");
        var shots = board.putArray("shots");
        var first = shots.addObject().put("shotNo", 1).put("durationSeconds", 3.5).put("sourceAnchor","S0001").putArray("content");
        first.addObject().put("text", "[机位] 低机位全景\n[站位] ");
        first.addObject().put("assetKey", "c_" + id);
        first.addObject().put("text", "在门外\n[动作] 抬头\n[声音] 雨声");
        var second = shots.addObject().put("shotNo", 2).put("durationSeconds", 3).put("sourceAnchor","S0003").putArray("content");
        second.addObject().put("assetKey", "c_" + id);
        second.addObject().put("text","走进来。\n[台词] ");
        second.addObject().put("soundId","S0002");
        board.put("ending","不要字幕。");
        var originalSchema = new ScreenplayToolConfiguration().saveEpisodeStoryboardsTool(null, json).inputSchema();
        new WorkflowToolSchemaValidator().validate(layout.saveSchema(originalSchema), payload);
        assertThatThrownBy(() -> new WorkflowToolSchemaValidator().validate(originalSchema, payload))
            .isInstanceOf(IllegalArgumentException.class);
        service.saveEpisodeStoryboards(execution, payload);
        var row = jdbc.queryForMap("select video_prompt,prompt_document_json from storyboard where id=?", currentStoryboardId());
        var doc = json.readTree(row.get("prompt_document_json").toString());
        assertThat(row.get("video_prompt").toString()).containsSubsequence("[机位]", "[站位]", "[动作]", "[声音]", "[台词] Serena: No...");
        var compiled = promptCompiler.compile(doc, List.of(new StoryboardPromptCompiler.BindingReference(
            "CHARACTER", id, variant, "Serena", "MAIN", 0)));
        assertThat(compiled.references()).hasSize(1);
        assertThat(compiled.text()).containsOnlyOnce("Serena: No...").contains("[台词] Serena: No...")
            .doesNotContain("[对白]", "[运镜]", "素材参考：").endsWith("不要字幕。");
        assertThat(doc.path("nodes").findValuesAsText("type")).containsOnlyOnce("dialogue");
        assertThat(doc.path("nodes").findValuesAsText("variantId")).containsExactlyElementsOf(
            java.util.Collections.nCopies(3, String.valueOf(variant)));
        long saved = currentStoryboardId();
        second.addObject().put("soundId","S0002");
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(execution,payload)).hasMessageContaining("人声");
        second.remove(3);
        ((ObjectNode) first.get(1)).put("assetKey","c_9999999");
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(execution,payload)).hasMessageContaining("素材");
        assertThat(currentStoryboardId()).isEqualTo(saved);
    }

    @Test
    void freeformProseDoesNotAcquireLegacyHeadings() throws Exception {
        var execution = context();
        execution.runState().put("storyboardSkillV2", true);
        execution.runState().put(StoryboardPromptLayout.RUN_STATE_KEY, new StoryboardPromptLayout("", true));
        var payload = (ObjectNode) validPayload();
        payload.put("schemaVersion", 4);
        var board = (ObjectNode) payload.at("/storyboards/0");
        board.remove(List.of("time", "lighting"));
        var parts = board.putArray("shots").addObject().put("shotNo", 1).put("durationSeconds", 6)
            .put("sourceAnchor", "S0003").putArray("content");
        parts.addObject().put("text", "雨声渐弱，门被推开。\n");
        parts.addObject().put("soundId", "S0002");
        parts.addObject().put("text", "\n镜头停在门外。");
        service.saveEpisodeStoryboards(execution, payload);
        assertThat(jdbc.queryForObject("select video_prompt from storyboard where id=?", String.class, currentStoryboardId()))
            .contains("雨声渐弱，门被推开。\nSerena: No...\n镜头停在门外。").doesNotContain("[动作]", "[运镜]", "贯穿约束词");
    }

    private ToolExecutionContext context() {
        return context(false);
    }

    private ToolExecutionContext context(boolean materialOverwrite) {
        WorkflowToolRunState state = new WorkflowToolRunState();
        state.put("currentEpisodeId", episodeId);
        state.put("currentEpisodeScriptId", scriptId);
        state.put("currentEpisodeFingerprint", "fp-1");
        state.put("currentEpisodeContent", source);
        state.put("currentEpisodeSourceSegments", segmenter.segment(source));
        state.put("materialOverwrite", materialOverwrite);
        return new ToolExecutionContext(tenantId, userId, projectId, episodeId, scriptId,
            500L, null, 700L, 800L, 900L, 1, Set.of("MENU:SHORT_DRAMA_CREATION"),
            Instant.now().plusSeconds(30), state);
    }

    private JsonNode validPayload() throws Exception {
        return json.readTree("""
            {
              "schemaVersion":3,
              "episodeFingerprint":"fp-1",
              "storyboards":[{
                "storyboardNo":1,
                "sourceTo":"S0003",
                "time":"夜",
                "lighting":"暖黄色侧光",
                "usedAssetKeys":{"characters":[],"scenes":[],"props":[]},
                "unmatchedMaterials":{"characters":[],"scenes":[],"props":[]},
                "shots":[
                  {"shotNo":1,"durationSeconds":3,"positioning":"空镜","action":"固定镜头拍摄开场"},
                  {"shotNo":2,"durationSeconds":3,"positioning":"Serena站立","action":"镜头缓缓拉近"},
                  {"shotNo":3,"durationSeconds":3,"positioning":"Serena站立","action":"Serena神情转为坚定"},
                  {"shotNo":4,"durationSeconds":3.8,"positioning":"走廊尽头","action":"镜头拉远至结束"}
                ]
              }]
            }
            """);
    }

    private Long insertCharacter(String name, String normalizedName) {
        jdbc.update("""
            insert into character_asset
              (tenant_id, project_id, script_id, name, normalized_name, role_type, status, source,
               content_json, created_by, created_at, updated_at)
            values (?, ?, ?, ?, ?, 'SUPPORTING', 'CONFIRMED', 'MANUAL', '{}', ?, now(), now())
            """, tenantId, projectId, scriptId, name, normalizedName, userId);
        return jdbc.queryForObject(
            "select id from character_asset where tenant_id=? and project_id=? and normalized_name=?",
            Long.class, tenantId, projectId, normalizedName);
    }

    private Long insertScene(String name, String normalizedName) {
        jdbc.update("""
            insert into scene_asset
              (tenant_id,project_id,script_id,name,normalized_name,scene_type,status,source,
               created_by,created_at,updated_at)
            values (?,?,?,?,?,'INTERIOR','CONFIRMED','MANUAL',?,now(),now())
            """, tenantId, projectId, scriptId, name, normalizedName, userId);
        return jdbc.queryForObject(
            "select id from scene_asset where tenant_id=? and project_id=? and normalized_name=?",
            Long.class, tenantId, projectId, normalizedName);
    }

    private Long insertProp(String name, String normalizedName) {
        jdbc.update("""
            insert into prop_asset
              (tenant_id,project_id,script_id,name,normalized_name,prop_type,status,source,
               created_by,created_at,updated_at)
            values (?,?,?,?,?,'KEY_PROP','CONFIRMED','MANUAL',?,now(),now())
            """, tenantId, projectId, scriptId, name, normalizedName, userId);
        return jdbc.queryForObject(
            "select id from prop_asset where tenant_id=? and project_id=? and normalized_name=?",
            Long.class, tenantId, projectId, normalizedName);
    }

    private Long insertVariant(String assetType, Long assetId) {
        jdbc.update("""
            insert into asset_visual_variant
              (tenant_id,project_id,asset_type,asset_id,name,source_type,generation_status,
               current_image_url,is_primary,created_by,created_at,updated_at)
            values (?,?,?,?,?,'MANUAL','COMPLETED',?,true,?,now(),now())
            """, tenantId, projectId, assetType, assetId,
            assetType + "-" + assetId, "/variant-" + assetType + "-" + assetId + ".png", userId);
        return jdbc.queryForObject(
            "select id from asset_visual_variant where tenant_id=? and project_id=? and asset_type=? and asset_id=?",
            Long.class, tenantId, projectId, assetType, assetId);
    }

    private void addReferences(
        ArrayNode target,
        String prefix,
        List<Long> assetIds,
        List<Long> variantIds,
        String role
    ) {
        for (int index = 0; index < assetIds.size(); index++) {
            target.addObject().put("assetKey", prefix + assetIds.get(index))
                .put("variantKey", "v_" + variantIds.get(index))
                .put("role", role);
        }
    }

    private Long currentStoryboardId() {
        return jdbc.queryForObject(
            "select id from storyboard where episode_id=? and deleted_at is null",
            Long.class, episodeId);
    }

    private void insertLockedReference(Long storyboardId, Long assetId, int sortOrder) {
        jdbc.update("""
            insert into storyboard_asset_reference
              (tenant_id,project_id,storyboard_id,asset_type,asset_id,variant_id,reference_role,
               sort_order,resolution_status,source_type,source_name,locked_by_user,created_by,
               created_at,updated_at)
            values (?,?,?,'CHARACTER',?,null,'VISIBLE',?,'ASSET_PENDING','MANUAL','locked',true,?,now(),now())
            """, tenantId, projectId, storyboardId, assetId, sortOrder, userId);
    }

    private JsonNode twoBoardPayload() throws Exception {
        ObjectNode payload = (ObjectNode) validPayload();
        ArrayNode boards = (ArrayNode) payload.path("storyboards");
        ObjectNode first = (ObjectNode) boards.get(0);
        first.put("sourceTo", "S0002");
        ObjectNode second = first.deepCopy();
        second.put("storyboardNo", 2).put("sourceTo", "S0003");
        boards.add(second);
        return payload;
    }

    private void assertValidation(JsonNode payload, int boardIndex, String expectedCode) {
        assertThatThrownBy(() -> service.saveEpisodeStoryboards(context(), payload))
            .isInstanceOfSatisfying(WorkflowToolValidationException.class, failure -> {
                assertThat(failure.details().get("validationCode")).isEqualTo(expectedCode);
                assertThat(failure.details().get("storyboardNo")).isEqualTo(boardIndex + 1);
            });
        assertPriorStoryboardUnchanged();
    }

    private void assertPriorStoryboardUnchanged() {
        assertThat(jdbc.queryForObject("""
            select count(*) from storyboard
             where episode_id = ? and deleted_at is null and visual_description = 'old storyboard'
            """, Integer.class, episodeId)).isEqualTo(1);
    }
}
