package com.antshorttv.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

/** Opt-in local UI fixture; the production application contains none of this bootstrap. */
@EnabledIfSystemProperty(named = "continuation.preview", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
    "server.port=8081", "server.address=127.0.0.1",
    "spring.datasource.url=jdbc:h2:mem:continuation-preview;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=0",
    "object-storage.bucket=offline-preview", "object-storage.cdn-domain=http://127.0.0.1:8081",
    "ai.video-continuation.enabled=true", "ark.avatar.worker-enabled=false",
    "ai.video-continuation.run-initial-delay-ms=3600000"
})
@AutoConfigureMockMvc
class ContinuationWorkbenchPreviewTest extends RegistrationTestSupport {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.context.ApplicationContext applicationContext;
    @MockBean AiExecutionPools executionPools;
    @MockBean com.antshorttv.avatar.ArkAssetPool avatarAssets;
    @MockBean com.antshorttv.storage.MediaUrlSigner mediaSigner;
    private com.sun.net.httpserver.HttpServer mediaServer;

    @org.junit.jupiter.api.AfterEach
    void stopMediaServer() {
        if (mediaServer != null) mediaServer.stop(0);
    }

    private void startMediaServer() throws Exception {
        String accessToken = java.util.UUID.randomUUID().toString();
        mediaServer = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        mediaServer.createContext("/materials/", exchange -> {
            try (exchange) {
                if (!java.util.Objects.equals(exchange.getRequestURI().getRawQuery(), "token=" + accessToken)) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                byte[] bytes;
                try { bytes = storedObjectBytes(exchange.getRequestURI().getPath()); }
                catch (RuntimeException missing) {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "video/mp4");
                exchange.getResponseHeaders().set("Cache-Control", "private, no-store");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        mediaServer.start();
        String origin = "http://127.0.0.1:" + mediaServer.getAddress().getPort();
        org.mockito.Mockito.when(mediaSigner.sign(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.any())).thenAnswer(call -> new com.antshorttv.storage.DeliveryGrant(
                origin + "/" + call.getArgument(0) + "?token=" + accessToken, call.getArgument(1)));
    }

    @Test
    void serveIsolatedWorkbenchUntilStopped() throws Exception {
        startMediaServer();
        String mobile = "13800000998";
        var registered = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
            {"mobile":"%s","verificationCode":"%s","nickname":"Local Preview","password":"PreviewOnly123"}
            """.formatted(mobile, registrationVerificationCode(mvc, mobile))))
            .andExpect(status().isOk()).andReturn();
        String token = SessionTestSupport.sessionCredential(registered);
        long owner = jdbc.queryForObject("select id from app_user where mobile=?", Long.class, mobile);
        var tenantResult = mvc.perform(post("/api/tenants").with(SessionTestSupport.authenticated(token))
            .contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Local continuation preview","type":"STUDIO","description":"Offline only"}
                """)).andExpect(status().isOk()).andReturn();
        long tenant = ((Number) JsonPath.read(tenantResult.getResponse().getContentAsString(), "$.data.id")).longValue();
        var projectResult = mvc.perform(post("/api/projects").with(SessionTestSupport.authenticated(token))
            .header("X-Tenant-Id", tenant).contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Tail 2s preview","code":"TAIL_PREVIEW","ownerId":%d}
                """.formatted(owner))).andExpect(status().isOk()).andReturn();
        long project = ((Number) JsonPath.read(projectResult.getResponse().getContentAsString(), "$.data.id")).longValue();
        jdbc.update("""
            insert into script (tenant_id,project_id,title,source_type,content,status,created_by,created_at,updated_at)
            values (?,?,'Local preview','MANUAL_EDIT','Local preview','DRAFT',?,now(),now())
            """, tenant, project, owner);
        long script = jdbc.queryForObject("select id from script where project_id=?", Long.class, project);
        jdbc.update("""
            insert into script_version (tenant_id,project_id,script_id,version_no,source_type,content,status,created_by,created_at)
            values (?,?,?,1,'MANUAL_EDIT','Local preview','CURRENT',?,now())
            """, tenant, project, script, owner);
        long version = jdbc.queryForObject("select id from script_version where script_id=?", Long.class, script);
        jdbc.update("update script set current_version_id=? where id=?", version, script);
        jdbc.update("""
            insert into script_episode (tenant_id,project_id,script_id,script_version_id,stable_key,episode_no,title,
                content,content_fingerprint,reconciliation_status,status,created_at,updated_at)
            values (?,?,?,?,'preview-one',1,'Local preview','Local preview','preview','MATCHED','ACTIVE',now(),now())
            """, tenant, project, script, version);
        long episode = jdbc.queryForObject("select id from script_episode where project_id=?", Long.class, project);
        for (int shot = 1; shot <= 2; shot++) jdbc.update("""
            insert into storyboard (tenant_id,project_id,episode_no,shot_no,shot_type,visual_description,
                duration_seconds,video_prompt,status,created_by,created_at,updated_at)
            values (?,?,1,?,'MEDIUM','Local continuity preview',5,'Camera moves forward','DRAFT',?,now(),now())
            """, tenant, project, shot, owner);
        jdbc.update("update storyboard set episode_id=?,script_id=? where project_id=?", episode, script, project);
        Path mediaDirectory = Files.createTempDirectory("continuation-preview-");
        Path source = mediaDirectory.resolve("source.mp4");
        Path log = mediaDirectory.resolve("ffmpeg.log");
        try {
            Process process = new ProcessBuilder(System.getProperty("test.ffmpeg", "ffmpeg"),
                "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=24:duration=4",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", source.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try {
                org.assertj.core.api.Assertions.assertThat(process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                org.assertj.core.api.Assertions.assertThat(process.exitValue()).withFailMessage(Files.readString(log)).isZero();
            } finally {
                process.destroyForcibly();
            }
            String key = "materials/" + tenant + "/" + project + "/videos/preview-source.mp4";
            putStoredObject(key, Files.readAllBytes(source), "video/mp4");
            long first = jdbc.queryForObject("select id from storyboard where project_id=? and shot_no=1", Long.class, project);
            long second = jdbc.queryForObject("select id from storyboard where project_id=? and shot_no=2", Long.class, project);
            jdbc.update("""
                insert into ai_video_task (tenant_id,project_id,storyboard_id,provider_code,model,
                    prompt,duration_seconds,aspect_ratio,status,created_by,created_at,updated_at)
                values (?,?,?,'mock','mock','Local preview',4,'16:9','SUCCEEDED',?,now(),now())
                """, tenant, project, first, owner);
            long task = jdbc.queryForObject("select id from ai_video_task where project_id=?", Long.class, project);
            jdbc.update("""
                insert into ai_video_result (tenant_id,project_id,task_id,storyboard_id,video_url,
                    storage_path,duration_seconds,is_selected,status,created_at,updated_at)
                values (?,?,?,?,?,?,4,true,'ACTIVE',now(),now())
                """, tenant, project, task, first, "/" + key, key);
            long result = jdbc.queryForObject("select id from ai_video_result where task_id=?", Long.class, task);
            jdbc.update("update storyboard set current_video_result_id=? where id=?", result, first);
            var delivered = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .get("/" + key).with(SessionTestSupport.authenticated(token)))
                .andExpect(status().isFound()).andReturn().getResponse().getHeader("Location");
            var client = java.net.http.HttpClient.newHttpClient();
            var mediaResponse = client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(delivered)).GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofByteArray());
            org.assertj.core.api.Assertions.assertThat(mediaResponse.statusCode()).isEqualTo(200);
            org.assertj.core.api.Assertions.assertThat(mediaResponse.body()).isEqualTo(Files.readAllBytes(source));
            var unsigned = java.net.URI.create(delivered.split("\\?", 2)[0]);
            org.assertj.core.api.Assertions.assertThat(client.send(java.net.http.HttpRequest.newBuilder(unsigned).GET().build(),
                java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .get("/api/projects/{project}/storyboards/{shot}/video-continuation/sources", project, second)
                    .with(SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data[0].resultId").value(result))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data[0].selected").value(true));
            String base = "/api/projects/" + project + "/storyboards/" + second + "/video-continuation";
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(base)
                    .with(SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"enabled\":true,\"sourceResultId\":" + result + ",\"keepAudio\":false}"))
                .andExpect(status().isOk());
            var prepared = mvc.perform(post(base + "/preparations")
                    .with(SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"sourceResultId\":" + result + ",\"keepAudio\":false}"))
                .andExpect(status().isOk()).andReturn();
            long preparation = ((Number) JsonPath.read(prepared.getResponse().getContentAsString(), "$.data.id")).longValue();
            // The test suite disables automatic schedules; execute only this real scheduler.
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                applicationContext.getBean("tailClipScheduler"), "tick");
            Long clip = jdbc.queryForObject("""
                select c.id from video_tail_preparation p join video_tail_clip c on c.id=p.clip_id
                where p.id=? and p.status='PREPARED' and c.status='READY'
                """, Long.class, preparation);
            var preview = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .get(base + "/clips/" + clip + "/preview")
                    .with(SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant))
                .andExpect(status().isOk()).andReturn();
            String tailPath = JsonPath.read(preview.getResponse().getContentAsString(), "$.data.url");
            String tailUrl = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .get(tailPath).with(SessionTestSupport.authenticated(token)))
                .andExpect(status().isFound()).andReturn().getResponse().getHeader("Location");
            var tailResponse = client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(tailUrl)).GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofByteArray());
            org.assertj.core.api.Assertions.assertThat(tailResponse.statusCode()).isEqualTo(200);
            org.assertj.core.api.Assertions.assertThat(tailResponse.body()).isEqualTo(storedObjectBytes(tailPath));
            org.assertj.core.api.Assertions.assertThat(storedObjectBytes(key)).isEqualTo(Files.readAllBytes(source));
        } finally {
            Files.deleteIfExists(source);
            Files.deleteIfExists(log);
            Files.deleteIfExists(mediaDirectory);
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/projects/{id}/storyboard-editor-page", project)
                .with(SessionTestSupport.authenticated(token)).header("X-Tenant-Id", tenant))
            .andExpect(status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                .jsonPath("$.data.storyboards.length()").value(2));
        System.out.printf("LOCAL_PREVIEW_READY project=%d tenant=%d mobile=%s%n", project, tenant, mobile);
        Path stop = Path.of("target", "stop-continuation-preview");
        if (Boolean.getBoolean("continuation.preview.check-only")) return;
        long deadline = System.nanoTime() + java.time.Duration.ofMinutes(15).toNanos();
        while (!Files.exists(stop) && System.nanoTime() < deadline) Thread.sleep(1000);
    }
}
