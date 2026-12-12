package com.antshorttv.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.antshorttv.execution.AiExecutionPools;
import com.jayway.jsonpath.JsonPath;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** Local real-workbench fixture. No external generation or production database. */
@EnabledIfSystemProperty(named = "references.preview", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
    "server.port=8081", "server.address=127.0.0.1",
    "spring.datasource.url=jdbc:h2:mem:reference-preview;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=0",
    "object-storage.bucket=offline-preview", "object-storage.cdn-domain=http://127.0.0.1:8081",
    "ark.avatar.worker-enabled=false"
})
@AutoConfigureMockMvc
@org.springframework.context.annotation.Import(ReferenceWorkbenchPreviewTest.PreviewImages.class)
class ReferenceWorkbenchPreviewTest extends RegistrationTestSupport {
    private static final String AUDIO_PATH = "materials/0/system_audio/202612/"
        + "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/v1/original.wav";
    @org.springframework.web.bind.annotation.RestController
    static class PreviewImages {
        final java.util.Map<Integer, byte[]> images = new java.util.concurrent.ConcurrentHashMap<>();
        byte[] audio;

        @org.springframework.web.bind.annotation.GetMapping(value = "/" + AUDIO_PATH, produces = "audio/wav")
        byte[] audio() {
            return audio;
        }

        @org.springframework.web.bind.annotation.GetMapping(value = "/frames/preview-{version}.png", produces = "image/png")
        byte[] image(@org.springframework.web.bind.annotation.PathVariable int version) {
            byte[] bytes = images.get(version);
            if (bytes == null) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
            return bytes;
        }
    }
    @Autowired PreviewImages previewImages;
    private jakarta.servlet.http.Cookie csrfCookie;

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticated(String token) {
        return request -> {
            request.setCookies(new jakarta.servlet.http.Cookie("ANT_SHORT_SESSION", token), csrfCookie);
            request.addHeader("X-XSRF-TOKEN", csrfCookie.getValue());
            return request;
        };
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.antshorttv.ai.AiSecretCodec secretCodec;
    @Autowired com.qcloud.cos.COS previewCos;
    @MockBean AiExecutionPools executionPools;
    @MockBean com.antshorttv.avatar.ArkAssetPool avatarAssets;

    @Test
    void serveIsolatedWorkbenchUntilStopped() throws Exception {
        org.mockito.Mockito.when(previewCos.generatePresignedUrl(
            org.mockito.ArgumentMatchers.any(com.qcloud.cos.model.GeneratePresignedUrlRequest.class),
            org.mockito.ArgumentMatchers.any(Boolean.class)))
            .thenAnswer(call -> new java.net.URL("http://127.0.0.1:8081/" +
                call.getArgument(0, com.qcloud.cos.model.GeneratePresignedUrlRequest.class).getKey()));
        csrfCookie = mvc.perform(get("/actuator/health")).andReturn().getResponse().getCookie("XSRF-TOKEN");
        org.junit.jupiter.api.Assertions.assertNotNull(csrfCookie);
        String mobile = "13800000997";
        var registered = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
            {"mobile":"%s","verificationCode":"%s","nickname":"Reference Preview","password":"PreviewOnly123"}
            """.formatted(mobile, registrationVerificationCode(mvc, mobile))))
            .andExpect(status().isOk()).andReturn();
        String token = SessionTestSupport.sessionCredential(registered);
        long owner = jdbc.queryForObject("select id from app_user where mobile=?", Long.class, mobile);
        var team = mvc.perform(post("/api/tenants").with(authenticated(token))
            .contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Reference preview","type":"STUDIO","description":"Offline only"}
                """)).andExpect(status().isOk()).andReturn();
        long tenant = ((Number) JsonPath.read(team.getResponse().getContentAsString(), "$.data.id")).longValue();
        jdbc.update("update ai_provider_config set api_key_cipher='preview-only', base_url='http://127.0.0.1:1/v1', status='ENABLED' where provider_id=(select id from ai_provider where code='OpenAI')");
        long textModel = jdbc.queryForObject("select id from ai_model where code='gpt-6-astra'", Long.class);
        jdbc.update("update ai_model set is_default=false where service_type='TEXT'");
        jdbc.update("update ai_model set is_default=true where id=?", textModel);
        ModelBillingTestSupport.publish(jdbc, textModel, "CALL", java.math.BigDecimal.ONE, java.math.BigDecimal.ONE);
        long videoProvider = jdbc.queryForObject("select id from ai_provider where code='VOLCENGINE_ARK'", Long.class);
        jdbc.update("update ai_provider set status='ENABLED' where id=?", videoProvider);
        jdbc.update("update ai_provider_config set api_key_cipher=?,base_url='http://127.0.0.1:1/api/v3',status='ENABLED' where provider_id=?",
            secretCodec.encrypt("preview-only"), videoProvider);
        long videoModel = jdbc.queryForObject("select id from ai_model where code='SEEDANCE_2_0_MINI'", Long.class);
        jdbc.update("update ai_model set is_default=false where service_type='VIDEO'");
        jdbc.update("update ai_model set model_code='ep-preview-only',status='ENABLED',is_default=true where id=?", videoModel);
        jdbc.update("update ai_model_capability set status='ENABLED' where model_id=? and capability='VIDEO_GENERATION'", videoModel);
        ModelBillingTestSupport.publish(jdbc, videoModel, "OUTPUT_TOKEN", java.math.BigDecimal.valueOf(1000000), java.math.BigDecimal.ONE);
        ModelBillingTestSupport.publish(jdbc, videoModel, "CALL", java.math.BigDecimal.ONE, java.math.BigDecimal.ZERO);
        jdbc.update("insert into team_point_account (tenant_id,balance,total_granted,total_consumed,created_at,updated_at) values (?,1000000,1000000,0,now(),now())", tenant);
        var created = mvc.perform(post("/api/projects").with(authenticated(token))
            .header("X-Tenant-Id", tenant).contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Reference tools preview","code":"REFERENCE_PREVIEW","ownerId":%d}
                """.formatted(owner))).andExpect(status().isOk()).andReturn();
        long project = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.data.id")).longValue();
        jdbc.update("""
            insert into script (tenant_id,project_id,title,source_type,content,status,created_by,created_at,updated_at)
            values (?,?,'Reference preview','MANUAL_EDIT','Preview','DRAFT',?,now(),now())
            """, tenant, project, owner);
        long script = jdbc.queryForObject("select id from script where project_id=?", Long.class, project);
        jdbc.update("""
            insert into script_version (tenant_id,project_id,script_id,version_no,source_type,content,status,created_by,created_at)
            values (?,?,?,1,'MANUAL_EDIT','Preview','CURRENT',?,now())
            """, tenant, project, script, owner);
        long version = jdbc.queryForObject("select id from script_version where script_id=?", Long.class, script);
        jdbc.update("update script set current_version_id=? where id=?", version, script);
        jdbc.update("""
            insert into character_asset
                (id,tenant_id,project_id,script_id,name,normalized_name,role_type,status,source,
                 content_json,created_by,created_at,updated_at)
            values (9301,?,?,?,'Preview Speaker','preview speaker','LEAD','CONFIRMED','MANUAL','{}',?,now(),now())
            """, tenant, project, script, owner);
        // A short PCM tone exercises real browser decoding without an external audio provider.
        byte[] pcm = new byte[32000];
        var samples = java.nio.ByteBuffer.wrap(pcm).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 16000; i++) samples.putShort((short) (3000 * Math.sin(2 * Math.PI * 440 * i / 8000)));
        var wav = new java.io.ByteArrayOutputStream();
        try (var stream = new javax.sound.sampled.AudioInputStream(
            new java.io.ByteArrayInputStream(pcm), new javax.sound.sampled.AudioFormat(8000, 16, 1, true, false), 16000)) {
            javax.sound.sampled.AudioSystem.write(stream, javax.sound.sampled.AudioFileFormat.Type.WAVE, wav);
        }
        previewImages.audio = wav.toByteArray();
        String audioPath = AUDIO_PATH;
        putStoredObject(audioPath, previewImages.audio, "audio/wav");
        jdbc.update("""
            insert into system_audio_asset(id,name,source_path,content_sha256,storage_path,mime_type,
                file_size,duration_seconds,status,created_at,updated_at)
            values (9302,'Preview Voice','preview.wav',?,?,'audio/wav',?,2,'ACTIVE',now(),now())
            """, "a".repeat(64), audioPath, previewImages.audio.length);
        if (Boolean.getBoolean("references.preview.voices")) {
            jdbc.update("""
                insert into character_voice_reference(tenant_id,project_id,character_id,source_project_id,
                    resource_type,resource_id,updated_by,created_at,updated_at)
                values (?,?,9301,?,'SYSTEM_AUDIO_ASSET',9302,?,now(),now())
                """, tenant, project, project, owner);
            mvc.perform(get("/api/projects/{id}/characters/9301/voice-reference", project)
                    .with(authenticated(token)).header("X-Tenant-Id", tenant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.resourceId").value(9302));
        }
        jdbc.update("""
            insert into script_episode (tenant_id,project_id,script_id,script_version_id,stable_key,episode_no,title,
                content,content_fingerprint,reconciliation_status,status,created_at,updated_at)
            values (?,?,?,?,'reference-one',1,'Preview','Preview','preview','MATCHED','ACTIVE',now(),now())
            """, tenant, project, script, version);
        long episode = jdbc.queryForObject("select id from script_episode where project_id=?", Long.class, project);
        jdbc.update("""
            insert into storyboard (tenant_id,project_id,episode_no,shot_no,shot_type,visual_description,
                duration_seconds,video_prompt,status,created_by,created_at,updated_at)
            values (?,?,1,1,'MEDIUM','Reference preview',5,'Camera moves forward','DRAFT',?,now(),now())
            """, tenant, project, owner);
        jdbc.update("update storyboard set episode_id=?,script_id=? where project_id=?", episode, script, project);
        jdbc.update("""
            insert into storyboard (id,tenant_id,project_id,episode_no,shot_no,visual_description,
                duration_seconds,video_prompt,status,created_by,created_at,updated_at)
            values (9001,?,?,2,3,'Historical frame source',5,'Frame source','DRAFT',?,now(),now())
            """, tenant, project, owner);
        for (int versionNo = 1; versionNo <= 2; versionNo++) {
            long imageId = 9100 + versionNo;
            String objectKey = "frames/preview-" + versionNo + ".png";
            var image = new java.awt.image.BufferedImage(720, 1280, java.awt.image.BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            graphics.setColor(versionNo == 1 ? java.awt.Color.GREEN : java.awt.Color.CYAN);
            graphics.fillRect(0, 0, 720, 1280);
            graphics.setColor(java.awt.Color.BLACK);
            graphics.drawString("Episode 2 / Version " + versionNo, 10, 45);
            graphics.dispose();
            var bytes = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", bytes);
            putStoredObject(objectKey, bytes.toByteArray(), "image/png");
            previewImages.images.put(versionNo, bytes.toByteArray());
            jdbc.update("""
                insert into ai_image_result (id,tenant_id,project_id,target_type,target_id,image_url,storage_path,
                    mime_type,width,height,file_size,is_selected,status,created_at,updated_at)
                values (?,?,?,'VIDEO_FRAME',9001,?,?,'image/png',720,1280,?,false,'ACTIVE',now(),now())
                """, imageId, tenant, project, "/" + objectKey, objectKey, bytes.size());
            jdbc.update("update ai_image_result set display_path=?,thumbnail_path=? where id=?",
                objectKey, objectKey, imageId);
            jdbc.update("""
                insert into video_frame_capture (image_result_id,tenant_id,project_id,source_video_result_id,
                    storyboard_id,frame_time_seconds,session_token,created_by,created_at)
                values (?,?,?,?,9001,2.5,?,?,now())
                """, imageId, tenant, project, 9200 + versionNo, "preview-frame-" + versionNo, owner);
        }
        mvc.perform(get("/api/projects/{id}/storyboard-editor-page", project)
                .with(authenticated(token)).header("X-Tenant-Id", tenant))
            .andExpect(status().isOk());
        mvc.perform(get("/api/projects/{id}/storyboard-video-frames", project)
                .with(authenticated(token)).header("X-Tenant-Id", tenant))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.total").value(2));
        mvc.perform(get("/api/projects/{id}/storyboard-video-frames", project)
                .param("episodeNo", "2").param("shotNo", "3").param("sourceVideoResultId", "9201")
                .with(authenticated(token)).header("X-Tenant-Id", tenant))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.total").value(1))
            .andExpect(jsonPath("$.data.items.data[0].id").value(9101));
        if (Boolean.getBoolean("references.preview.pagination")) {
            for (int frame = 3; frame <= 42; frame++) {
                jdbc.update("""
                    insert into ai_image_result(id,tenant_id,project_id,target_type,target_id,image_url,storage_path,
                        mime_type,width,height,file_size,is_selected,status,created_at,updated_at,display_path,thumbnail_path)
                    select ?,tenant_id,project_id,target_type,target_id,image_url,storage_path,mime_type,width,height,
                        file_size,false,status,now(),now(),display_path,thumbnail_path from ai_image_result where id=9101
                    """, 9100 + frame);
                jdbc.update("""
                    insert into video_frame_capture(image_result_id,tenant_id,project_id,source_video_result_id,
                        storyboard_id,frame_time_seconds,session_token,created_by,created_at)
                    values (?,?,?,?,9001,2.5,?,?,now())
                    """, 9100 + frame, tenant, project, 9200 + frame, "preview-frame-" + frame, owner);
            }
            mvc.perform(get("/api/projects/{id}/storyboard-video-frames", project)
                    .param("current", "3").param("pageSize", "20")
                    .with(authenticated(token)).header("X-Tenant-Id", tenant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.total").value(42))
                .andExpect(jsonPath("$.data.items.data.length()").value(2))
                .andExpect(jsonPath("$.data.items.data[1].id").value(9101));
        }
        mvc.perform(post("/api/tenants/{id}/points/estimate", tenant).with(authenticated(token))
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"operations":[{"url":"/api/projects/%d/storyboards/ai-breakdown","data":{"episodeId":%d}}]}
                    """.formatted(project, episode)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.sufficient").value(true));
        long targetBoard = jdbc.queryForObject("select id from storyboard where project_id=? and episode_no=1", Long.class, project);
        if (Boolean.getBoolean("references.preview.voice-variants")) {
            for (int variant = 1; variant <= 2; variant++) {
                String imagePath = "frames/preview-" + variant + ".png";
                jdbc.update("""
                    insert into ai_image_result(id,tenant_id,project_id,target_type,target_id,image_url,storage_path,
                        thumbnail_path,display_path,mime_type,width,height,file_size,is_selected,status,created_at,updated_at)
                    values (?,?,?,'VISUAL_VARIANT',?,?,?,?,?,'image/png',720,1280,?,false,'ACTIVE',now(),now())
                    """, 9510 + variant, tenant, project, 9500 + variant, "/" + imagePath, imagePath,
                    imagePath, imagePath, previewImages.images.get(variant).length);
                jdbc.update("""
                    insert into asset_visual_variant(id,tenant_id,project_id,asset_type,asset_id,name,source_type,
                        generation_status,current_image_result_id,current_image_url,is_primary,created_by,created_at,updated_at)
                    values (?,?,?,'CHARACTER',9301,?,'MANUAL','COMPLETED',?,?,?, ?,now(),now())
                    """, 9500 + variant, tenant, project, variant == 1 ? "First look" : "Second look",
                    9510 + variant, "/" + imagePath, variant == 1, owner);
            }
            jdbc.update("""
                insert into storyboard_asset_reference(tenant_id,project_id,storyboard_id,asset_type,asset_id,variant_id,
                    reference_role,sort_order,resolution_status,source_type,source_name,locked_by_user,created_by,created_at,updated_at)
                values (?,?,?,'CHARACTER',9301,9501,'VISIBLE',0,'RESOLVED','MANUAL','Preview Speaker',true,?,now(),now())
                """, tenant, project, targetBoard, owner);
            jdbc.update("""
                insert into storyboard_character_voice(tenant_id,project_id,storyboard_id,character_id,variant_id,
                    source_project_id,resource_type,resource_id,updated_by,created_at,updated_at)
                values (?,?,?,9301,9501,?,'SYSTEM_AUDIO_ASSET',9302,?,now(),now())
                """, tenant, project, targetBoard, project, owner);
            jdbc.update("update storyboard set characters='Preview Speaker',prompt_document_json=? where id=?", """
                {"version":3,"nodes":[{"type":"text","text":"Camera moves forward "},
                  {"type":"voice","speakerId":9301,"speakerName":"Preview Speaker","voiceMode":"INHERIT"}]}
                """, targetBoard);
            mvc.perform(get("/api/projects/{id}/storyboards/{board}/characters/9301/voice-reference", project, targetBoard)
                    .param("variantId", "9501").with(authenticated(token)).header("X-Tenant-Id", tenant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.audio.resourceId").value(9302));
        }
        if (Boolean.getBoolean("references.preview.variants")) {
            jdbc.update("""
                insert into prop_asset(id,tenant_id,project_id,script_id,name,prop_type,status,created_by,created_at,updated_at)
                values (9400,?,?,?,'Preview prop','KEY_PROP','CONFIRMED',?,now(),now())
                """, tenant, project, script, owner);
            for (int variant = 1; variant <= 2; variant++) {
                String imagePath = "frames/preview-" + variant + ".png";
                jdbc.update("""
                    insert into ai_image_result(id,tenant_id,project_id,target_type,target_id,image_url,storage_path,
                        thumbnail_path,display_path,mime_type,width,height,file_size,is_selected,status,created_at,updated_at)
                    values (?,?,?,'VISUAL_VARIANT',?,?, ?,?,?,'image/png',720,1280,?,false,'ACTIVE',now(),now())
                    """, 9410 + variant, tenant, project, 9400 + variant, "/" + imagePath, imagePath,
                    imagePath, imagePath, previewImages.images.get(variant).length);
                jdbc.update("""
                    insert into asset_visual_variant(id,tenant_id,project_id,asset_type,asset_id,name,source_type,
                        generation_status,current_image_result_id,current_image_url,is_primary,created_by,created_at,updated_at)
                    values (?,?,?,'PROP',9400,?,'MANUAL','COMPLETED',?,?,?, ?,now(),now())
                    """, 9400 + variant, tenant, project, variant == 1 ? "Saved variant" : "Current variant",
                    9410 + variant, "/" + imagePath, variant == 2, owner);
            }
            jdbc.update("""
                insert into storyboard_asset_reference(tenant_id,project_id,storyboard_id,asset_type,asset_id,variant_id,
                    reference_role,sort_order,resolution_status,source_type,source_name,locked_by_user,created_by,created_at,updated_at)
                values (?,?,?,'PROP',9400,9402,'VISIBLE',0,'RESOLVED','MANUAL','Preview prop',true,?,now(),now())
                """, tenant, project, targetBoard, owner);
            jdbc.update("update storyboard set props='Preview prop',prompt_document_json=? where id=?", """
                {"version":3,"nodes":[
                  {"type":"text","text":"Camera moves forward "},
                  {"type":"mention","mediaType":"IMAGE","sourceType":"ASSET_VISUAL_VARIANT","sourceId":9401,
                   "variantId":9401,"assetType":"PROP","assetId":9400,"displayName":"Saved variant"},
                  {"type":"text","text":" with "},
                  {"type":"mention","mediaType":"IMAGE","sourceType":"ASSET_VISUAL_VARIANT","sourceId":9402,
                   "variantId":9402,"assetType":"PROP","assetId":9400,"displayName":"Current variant","bindingSource":"FORMAL"}
                ]}
                """, targetBoard);
        }
        mvc.perform(post("/api/tenants/{id}/points/estimate", tenant).with(authenticated(token))
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"operations":[{"url":"/api/projects/%d/ai-video-tasks","data":{
                      "storyboardId":%d,"modelId":%d,"prompt":"Preview scene","durationSeconds":5,
                      "aspectRatio":"9:16","resolution":"720p","generateAudio":true}}]}
                    """.formatted(project, targetBoard, videoModel)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.sufficient").value(true));
        org.junit.jupiter.api.Assertions.assertEquals(0, jdbc.queryForObject("select count(*) from ai_video_task", Integer.class));
        org.junit.jupiter.api.Assertions.assertEquals(0, jdbc.queryForObject("select count(*) from ai_point_reservation", Integer.class));
        jdbc.update("""
            insert into ai_execution_task(id,tenant_id,user_id,project_id,scene,capability,business_type,business_id,
                status,phase,client_idempotency_key,trace_id,created_at,updated_at)
            values (9501,?,?,?,'storyboard_breakdown','TEXT','SCRIPT_AI_OPERATION',9502,
                'SUCCEEDED','COMPLETED','preview-result','preview-result',now(),now())
            """, tenant, owner, project);
        jdbc.update("""
            insert into script_ai_operation(id,tenant_id,project_id,operation_type,redacted_input_json,idempotency_key,
                status,execution_id,result_type,result_id,created_by,created_at,updated_at)
            values (9502,?,?,'STORYBOARD_BREAKDOWN','{}','preview-result','SUCCEEDED',9501,'STORYBOARD_SET',?,?,now(),now())
            """, tenant, project, episode, owner);
        jdbc.update("""
            insert into ai_workflow_agent_run(agent_code,run_type,tenant_id,user_id,project_id,episode_id,task_id,
                status,model_id,temperature,max_tokens,max_steps,prompt_snapshot,final_output,started_at,created_at)
            values ('short-drama-storyboard','FORMAL',?,?,?,?,9502,'SUCCESS',?,0.2,1000,14,'private prompt',?,now(),now())
            """, tenant, owner, project, episode, textModel,
            "{\"saved\":true,\"episodeId\":" + episode + ",\"storyboardCount\":4,\"preservedStoryboardCount\":2}");
        mvc.perform(get("/api/projects/{id}/storyboard-generations/9501/result", project)
                .with(authenticated(token)).header("X-Tenant-Id", tenant))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.episodeId").value(episode))
            .andExpect(jsonPath("$.data.storyboardCount").value(4))
            .andExpect(jsonPath("$.data.preservedStoryboardCount").value(2))
            .andExpect(jsonPath("$.data.length()").value(3));
        mvc.perform(get("/api/projects/{id}/storyboard-generations/9501/result", project))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/projects/{id}/storyboard-generations/9501/result", project)
                .with(authenticated(token)).header("X-Tenant-Id", tenant + 999))
            .andExpect(status().isForbidden());
        System.out.printf("REFERENCE_PREVIEW_READY project=%d tenant=%d mobile=%s%n", project, tenant, mobile);
        mvc.perform(get("/api/system-audio/9302/playback").with(authenticated(token)).header("X-Tenant-Id", tenant))
            .andExpect(status().isFound()).andExpect(header().exists("Location"));
        for (String rendition : java.util.List.of("thumbnail", "display")) {
            mvc.perform(get("/api/projects/{id}/ai-image-results/9101/{rendition}", project, rendition)
                    .with(authenticated(token)).header("X-Tenant-Id", tenant))
                .andExpect(status().isFound()).andExpect(header().exists("Location"));
        }
        if (Boolean.getBoolean("references.preview.check-only")) return;
        Path stop = Path.of("target", "stop-reference-preview");
        long deadline = System.nanoTime() + java.time.Duration.ofMinutes(15).toNanos();
        while (!Files.exists(stop) && System.nanoTime() < deadline) Thread.sleep(1000);
    }
}
